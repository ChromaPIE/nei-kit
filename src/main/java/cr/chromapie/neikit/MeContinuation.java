package cr.chromapie.neikit;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.client.resources.I18n;
import net.minecraft.item.ItemStack;
import net.minecraft.world.ChunkPosition;
import net.minecraftforge.fluids.FluidStack;

import codechicken.nei.ItemPanels;
import codechicken.nei.bookmark.BookmarkGrid;
import codechicken.nei.bookmark.BookmarkGroup;
import codechicken.nei.bookmark.BookmarkItem;
import codechicken.nei.recipe.AutoCraftingManager;
import codechicken.nei.recipe.Recipe.RecipeId;
import codechicken.nei.recipe.StackInfo;
import codechicken.nei.recipe.chain.RecipeChainMath;
import cr.chromapie.neikit.preparation.MeRefill;
import cr.chromapie.neikit.preparation.Preparation;
import cr.chromapie.neikit.preparation.PreparationClient;
import cr.chromapie.neikit.preparation.StockMoves;
import cr.chromapie.neikit.transfer.TransferOverlay;

public final class MeContinuation {
    private static final long RETRY_MS = 500;
    private static final long WAIT_MS = 12_000;
    private static final long REPLY_MS = 20_000;
    private static final long MAX_RETRY_MS = 30_000;
    private static final AtomicInteger TREES = new AtomicInteger();
    private static final ThreadLocal<Task> WORKER = new ThreadLocal<>();
    private static volatile Job active;
    private static volatile Task nextWorker;

    private MeContinuation() {}

    static void tree(BookmarkGrid grid, int groupId, BookmarkGroup group, long revision) {
        Job previous = active;
        if (previous != null && previous.grid == grid && previous.group == group
                && previous.groupId == groupId && previous.revision == revision && Settings.autoRefill) return;
        if (previous != null) {
            active = null;
            previous.cancel();
        }
        if (Preparation.enabled && Settings.autoRefill && group != null) active = new Job(grid, groupId, group, revision);
    }

    public static void disconnected() {
        active = null;
        nextWorker = null;
    }

    public static boolean autoRefillEnabled() {
        return Preparation.enabled && Settings.autoRefill;
    }

    public static void link(BookmarkGrid grid, int group, GuiContainer terminal) {
        Job job = active;
        if (job != null && autoRefillEnabled() && job.grid == grid && job.groupId == group
                && grid.getGroup(group) == job.group) PreparationClient.linkMe(terminal);
    }

    public static void connectionChanged() {
        Job job = active;
        if (job == null) return;
        String network = PreparationClient.meNetwork();
        if (!network.isEmpty() && !job.network.isEmpty() && !job.network.equals(network)) {
            active = new Job(job.grid, job.groupId, job.group, job.revision);
            job.cancel();
            job = active;
        }
        job.connectionChanged(network);
    }

    public static void stockChanged() {
        Job job = active;
        if (job != null) job.stockChanged();
    }

    static void machineStockChanged() {
        Job job = active;
        if (job != null) job.machineStockChanged();
    }

    public static void preparingTask(RecipeChainMath math) {
        if (math == null) {
            nextWorker = null;
            return;
        }
        Job job = active;
        if (job == null || !job.matches(math)) job = new Job(null, -1, null, 0);
        nextWorker = new Task(job, math);
    }

    public static void beginTask() {
        Task task = nextWorker;
        if (task == null) WORKER.remove();
        else WORKER.set(task);
    }

    public static Task processingTask() {
        Task task = WORKER.get();
        if (task != null && task.math != null) task.start();
        return task;
    }

    public static boolean tracking(Task task) {
        return task != null && task.job == active && task.order == task.job.order;
    }

    public static int remaining(RecipeId recipe, int requested) {
        Task task = processingTask();
        if (task == null) return requested;
        if (task.job.id != 0 && !tracking(task)) return 0;
        return (int) Math.min(requested, task.remaining(recipe));
    }

    public static int reserve(Task task, RecipeId recipe, int request, int crafts) {
        return task == null ? crafts : task.job.reserve(task, recipe, request, crafts);
    }

    public static void release(Task task, int request) {
        if (task != null) task.job.release(task, request);
    }

    public static void recorded(Task task, RecipeId recipe, int request, int crafts) {
        if (task != null) task.job.record(task, recipe, request, crafts);
    }

    public static void scanningStock() {
        Task task = WORKER.get();
        if (task != null) task.scannedStock = PreparationClient.stockVersion();
    }

    public static boolean resume(GuiContainer gui) {
        Task task = WORKER.get();
        if (task == null || !TransferOverlay.active(gui) || !running(gui, task)) return false;
        Job job = task.job;
        Progress progress = job.progress;
        long scanned = task.scannedStock;
        long deadline = job.fastUntil;
        if (progress.done.isEmpty() || now() >= deadline && scanned == PreparationClient.stockVersion()) return false;

        Map<RecipeId, Delivery> deliveries = new LinkedHashMap<>();
        refillNeeds(job.plan, null, progress, deliveries, job.delivered());
        long version = PreparationClient.stockVersion();
        List<RecipeId> pending = new ArrayList<>();
        for (Map.Entry<RecipeId, Delivery> entry : deliveries.entrySet()) {
            RecipeId recipe = entry.getKey();
            if (task.remaining(recipe) == 0) continue;
            Delivery delivery = entry.getValue();
            if (TransferOverlay.canUseDelivery(gui, recipe, Collections.emptyList(), Collections.emptyList())) {
                if (PreparationClient.stockVersion() != scanned) return running(gui, task);
            } else if (now() < deadline && (!delivery.items.isEmpty() || !delivery.fluids.isEmpty())
                    && TransferOverlay.canUseDelivery(gui, recipe, delivery.items, delivery.fluids)) {
                pending.add(recipe);
            }
        }
        if (pending.isEmpty()) return false;

        while (now() < deadline && running(gui, task)) {
            long latest = PreparationClient.stockVersion();
            if (latest != version) {
                for (RecipeId recipe : pending) {
                    if (TransferOverlay.canUseDelivery(gui, recipe, Collections.emptyList(), Collections.emptyList())) {
                        return running(gui, task);
                    }
                }
                version = latest;
            }
            if (!job.awaitStock(version, deadline)) break;
        }
        return false;
    }

    private static boolean running(GuiContainer gui, Task task) {
        return tracking(task) && task.job.connected() && gui.mc.currentScreen == gui && AutoCraftingManager.processing()
                && !Thread.currentThread().isInterrupted();
    }

    static Progress progress() {
        Job job = active;
        return job == null ? Progress.EMPTY : job.progress;
    }

    static void tick(Plan plan, Map<ChunkPosition, MachineSnapshot> machines) {
        Job job = active;
        if (job != null) job.tick(plan, machines, Minecraft.getMinecraft().currentScreen,
                PreparationClient.stockVersion(), now());
    }

    public static void reply(int tree, int sequence, String status, boolean pending, BitSet confirmed, int[] moved) {
        Job job = active;
        if (job != null && job.id == tree) job.reply(sequence, status, pending, confirmed, moved, now());
    }

    public static String status() {
        Job job = active;
        return job == null ? "" : job.status();
    }

    public static List<String> pendingMaterials() {
        Job job = active;
        return job == null ? Collections.emptyList() : job.pendingMaterials();
    }

    static String message() {
        Job job = active;
        return job == null ? "" : job.message();
    }

    private static long now() {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime());
    }

    public static final class Task {
        final Job job;
        RecipeChainMath math;
        Map<RecipeId, Long> limits;
        final Map<RecipeId, Long> done = new HashMap<>();
        volatile long order;
        long scannedStock;

        Task(Job job, RecipeChainMath math) {
            this.job = job;
            this.math = math;
        }

        void start() {
            // The first NEI iterator pass accounts for the inventory used for this execution.
            limits = craftLimits(math);
            order = job.start(limits);
            math = null;
        }

        long remaining(RecipeId recipe) {
            synchronized (job) {
                long limit = limits.getOrDefault(recipe, 0L);
                long remaining = Math.max(0, limit - done.getOrDefault(recipe, 0L));
                return Math.max(0, Math.min(remaining, job.progress.remaining(recipe) - job.reserved(recipe)));
            }
        }
    }

    private static Map<RecipeId, Long> craftLimits(RecipeChainMath math) {
        Map<RecipeId, Long> limits = new HashMap<>();
        boolean masterRoot = math.hasMasterRoot();
        for (BookmarkItem result : math.recipeResults) {
            if (result.recipeId != null && (!masterRoot || !math.outputRecipes.containsKey(result.recipeId))) {
                limits.putIfAbsent(result.recipeId, result.getMultiplier());
            }
        }
        return limits;
    }

    private static final class Processing {
        final RecipeId recipe;
        final int crafts;

        Processing(RecipeId recipe, int crafts) {
            this.recipe = recipe;
            this.crafts = crafts;
        }
    }

    static final class Progress {
        static final Progress EMPTY = new Progress(Collections.emptyMap(), Collections.emptyMap());
        final Map<RecipeId, Long> done;
        final Set<RecipeId> confirmed;
        private final Map<RecipeId, Long> targets;

        Progress(Map<RecipeId, Long> done, Map<RecipeId, Long> targets) {
            this(done, targets, Collections.emptySet());
        }

        Progress(Map<RecipeId, Long> done, Map<RecipeId, Long> targets, Set<RecipeId> confirmed) {
            this.done = new HashMap<>(done);
            this.targets = new HashMap<>(targets);
            this.confirmed = new HashSet<>(confirmed);
        }

        long remaining(RecipeId recipe) {
            long goal = targets.getOrDefault(recipe, Long.MAX_VALUE);
            return Math.max(0, goal - done.getOrDefault(recipe, 0L));
        }
    }

    static final class Job {
        final BookmarkGrid grid;
        final BookmarkGroup group;
        final int groupId;
        final long revision;
        final int id;
        final Map<RecipeId, Long> targets = new HashMap<>();
        final Map<RecipeId, Long> done = new HashMap<>();
        private final Set<Integer> receipts = new HashSet<>();
        private final Map<Integer, Processing> processing = new HashMap<>();
        private final Set<RecipeId> confirmed = new HashSet<>();
        private final Map<RecipeId, Observation> observations = new LinkedHashMap<>();
        private final Map<RecipeId, Observation> confirmedOutputs = new LinkedHashMap<>();
        private final Map<SupplyKey, Long> delivered = new HashMap<>();
        private final Poll refill = new Poll();
        private final Poll observe = new Poll();
        volatile Progress progress = Progress.EMPTY;
        private volatile Plan plan = Plan.NO_TREE;
        private volatile long fastUntil;
        private volatile String network = "";
        private volatile long order;
        private int sequence;
        private GuiScreen screen;
        private long stockVersion;
        private List<Need> needs = Collections.emptyList();
        private List<Need> sentNeeds = Collections.emptyList();
        private List<String> pending = Collections.emptyList();
        private long missingItems;
        private long missingFluids;
        private Map<Integer, Observation> checking = Collections.emptyMap();

        Job(BookmarkGrid grid, int groupId, BookmarkGroup group, long revision) {
            this.grid = grid;
            this.groupId = groupId;
            this.group = group;
            this.revision = revision;
            id = group == null ? 0 : TREES.incrementAndGet();
            if (group != null) network = PreparationClient.meNetwork();
        }

        boolean matches(RecipeChainMath math) {
            return autoRefillEnabled() && PreparationClient.supportsMe()
                    && (grid == null || ItemPanels.bookmarkPanel != null && ItemPanels.bookmarkPanel.getGrid() == grid)
                    && math.recipeResults.stream().anyMatch(result -> result.groupId == groupId);
        }

        boolean connected() {
            return !network.isEmpty() && network.equals(PreparationClient.meNetwork())
                    && PreparationClient.meStatus().isEmpty() && !PreparationClient.meLinking();
        }

        synchronized void connectionChanged(String selected) {
            if (network.isEmpty()) network = selected;
            if (selected.isEmpty()) {
                resetRequests();
                fastUntil = 0;
                return;
            }
            refill.retryNow();
            observe.retryNow();
            notifyAll();
        }

        synchronized void stockChanged() {
            refill.wake();
            observe.wake();
        }

        synchronized void machineStockChanged() {
            refill.wake();
        }

        synchronized void cancel() {
            if (sequence > 0) PreparationClient.cancelMe(id, ++sequence);
            resetRequests();
        }

        private void resetRequests() {
            refill.clear();
            observe.clear();
            sentNeeds = Collections.emptyList();
            checking = Collections.emptyMap();
            notifyAll();
        }

        synchronized void target(RecipeChainMath math) {
            start(craftLimits(math));
        }

        synchronized long start(Map<RecipeId, Long> limits) {
            if (id != 0 && this != active) return order;
            if (!done.isEmpty() && processing.isEmpty() && orderComplete()) {
                // Starting a new order also retires receipts from the previous execution.
                order++;
                cancel();
                targets.clear();
                done.clear();
                receipts.clear();
                confirmed.clear();
                confirmedOutputs.clear();
                observations.clear();
                delivered.clear();
                fastUntil = 0;
                updateNeeds(Collections.emptyList());
                plan = Plan.NO_TREE;
            }
            if (targets.isEmpty()) {
                if (plan.state == Plan.State.ACTIVE) {
                    for (Plan.Step step : plan.steps) if (step.recipe != null) targets.put(step.recipe, step.crafts);
                    for (Plan.Step step : plan.blocked) targets.put(step.recipe, step.crafts);
                } else if (grid != null) {
                    RecipeChainMath treeMath = grid.createRecipeChainMath(groupId);
                    if (treeMath != null) targets.putAll(craftLimits(treeMath.refresh()));
                }
                limits.forEach((recipe, count) -> targets.merge(recipe, count, Math::max));
            }
            publishProgress();
            return order;
        }

        private boolean orderComplete() {
            return targets.keySet().stream().noneMatch(recipe -> progress.remaining(recipe) > 0)
                    || plan == Plan.COMPLETE || plan.state == Plan.State.ACTIVE && plan.blocked.isEmpty()
                            && plan.steps.stream().noneMatch(step -> step.crafts > 0 || step.status == Plan.Status.GATHER);
        }

        synchronized int reserve(Task task, RecipeId recipe, int request, int crafts) {
            if (task.order != order || id != 0 && this != active) return 0;
            int allowed = (int) Math.min(crafts, task.remaining(recipe));
            if (allowed > 0) processing.put(request, new Processing(recipe, allowed));
            return allowed;
        }

        private long reserved(RecipeId recipe) {
            long total = 0;
            for (Processing request : processing.values()) if (recipe.equals(request.recipe)) total += request.crafts;
            return total;
        }

        synchronized void release(Task task, int request) {
            if (task.order == order) processing.remove(request);
        }

        synchronized void record(Task task, RecipeId recipe, int request, int crafts) {
            release(task, request);
            if (task.order != order || id != 0 && this != active || crafts <= 0 || !receipts.add(request)) return;
            task.done.merge(recipe, (long) crafts, Long::sum);
            record(recipe, crafts);
        }

        synchronized void record(RecipeId recipe, int request, int crafts) {
            if (crafts > 0 && receipts.add(request)) record(recipe, crafts);
        }

        private void record(RecipeId recipe, int crafts) {
            done.merge(recipe, (long) crafts, Long::sum);
            publishProgress();
            fastUntil = now() + WAIT_MS;
            refill.wake();
        }

        private void publishProgress() {
            if (!targets.equals(progress.targets) || !done.equals(progress.done) || !confirmed.equals(progress.confirmed)) {
                progress = new Progress(done, targets, confirmed);
            }
        }

        private synchronized Map<SupplyKey, Long> delivered() {
            return new HashMap<>(delivered);
        }

        synchronized boolean awaitStock(long version, long deadline) {
            if (PreparationClient.stockVersion() != version) return true;
            try {
                // The window and NEI worker can be canceled without changing stock.
                wait(Math.max(1, Math.min(100, deadline - now())));
                return true;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }

        synchronized void tick(Plan next, Map<ChunkPosition, MachineSnapshot> machines, GuiScreen current,
                long version, long time) {
            if (version != stockVersion) {
                stockVersion = version;
                notifyAll();
                refill.wake();
            }
            if (current != screen) {
                screen = current;
                refill.wake();
            }
            if (plan != next) {
                plan = next;
                updateObservations(next);
                refill.wake();
            }
            if (done.isEmpty()) return;
            if (refill.due(time)) {
                updateNeeds(refillNeeds(plan, machines, progress, null, delivered));
                if (connected() && !needs.isEmpty()) {
                    List<MeRefill> requests = new ArrayList<>();
                    for (Need need : needs) requests.add(need.request);
                    if (send(refill, requests, time)) sentNeeds = needs;
                } else refill.defer(time, 0, true);
            }
            if (connected() && observe.due(time) && !observations.isEmpty()) checkOutputs(time);
            if (connected() && refill.sent == 0 && observe.sent == 0
                    && (needs.isEmpty() && refill.watching || observations.isEmpty() && observe.watching)) {
                cancel();
            }
        }

        private void updateObservations(Plan next) {
            Map<RecipeId, Observation> pending = new LinkedHashMap<>();
            addObservations(next.steps, pending);
            addObservations(next.blocked, pending);
            if (!observations.equals(pending)) {
                observations.clear();
                observations.putAll(pending);
                observe.wake();
            }
        }

        private void addObservations(List<Plan.Step> steps, Map<RecipeId, Observation> pending) {
            for (Plan.Step step : steps) {
                if (step.status != Plan.Status.OUTPUT_UNCONFIRMED || step.outputShortfall <= 0
                        || confirmed.contains(step.recipe)) continue;
                Plan.Product product = step.items.get(0);
                FluidStack fluid = product.fluid ? StackInfo.getFluid(product.icon) : null;
                int amount = (int) Math.min(Integer.MAX_VALUE, step.outputShortfall);
                MeRefill need = MeRefill.observe(product.icon, fluid, amount);
                Observation target = observations.get(step.recipe);
                if (target == null || target.amount != amount || !target.need.sameOutput(need)) {
                    target = new Observation(step.recipe, amount, need);
                }
                pending.put(step.recipe, target);
            }
        }

        private void checkOutputs(long time) {
            List<MeRefill> requests = new ArrayList<>();
            // Final products with the same identity share the observed stock.
            for (Observation previous : confirmedOutputs.values()) {
                if (observations.values().stream().anyMatch(pending -> previous.need.sameOutput(pending.need))) {
                    requests.add(previous.need);
                }
            }
            Map<Integer, Observation> targets = new HashMap<>();
            for (Observation pending : observations.values()) {
                targets.put(requests.size(), pending);
                requests.add(pending.need);
            }
            if (send(observe, requests, time)) checking = targets;
        }

        private boolean send(Poll poll, List<MeRefill> requests, long time) {
            if (!PreparationClient.refillMe(id, ++sequence, requests)) {
                poll.error = "request_too_large";
                poll.defer(time, 0, true);
                return false;
            }
            poll.sent = sequence;
            poll.timeout = time + REPLY_MS;
            poll.dirty = false;
            return true;
        }

        synchronized void reply(int received, String status, boolean watching, BitSet observed,
                int[] moved, long time) {
            if (received == 0 || network.isEmpty() || !network.equals(PreparationClient.meNetwork())) return;
            if (received == refill.sent) {
                boolean deliveredStock = false;
                for (int i = 0; i < Math.min(moved.length, sentNeeds.size()); i++) {
                    if (moved[i] <= 0) continue;
                    sentNeeds.get(i).settle(moved[i], delivered);
                    deliveredStock = true;
                }
                sentNeeds = Collections.emptyList();
                stockVersion = PreparationClient.stockVersion();
                notifyAll();
                refill.watching = watching || !status.isEmpty();
                refill.finish(status, time, fastUntil);
                if (deliveredStock) refill.wake();
            } else if (received == observe.sent) {
                boolean changed = false;
                for (Map.Entry<Integer, Observation> entry : checking.entrySet()) {
                    Observation target = entry.getValue();
                    if (observations.get(target.recipe) == target && observed.get(entry.getKey())) {
                        confirmedOutputs.put(target.recipe, target);
                        observations.remove(target.recipe);
                        changed |= confirmed.add(target.recipe);
                    }
                }
                if (changed) publishProgress();
                observe.watching = watching || !status.isEmpty();
                observe.finish(status, time, 0);
                checking = Collections.emptyMap();
            }
        }

        synchronized String status() {
            if (needs.isEmpty() && observations.isEmpty()) return "";
            String state = PreparationClient.meStatus();
            if (!state.isEmpty()) return state;
            if (PreparationClient.meNetwork().isEmpty()) return "me.unbound";
            if (!needs.isEmpty() && !refill.error.isEmpty()) return refill.error;
            if (!observations.isEmpty() && !observe.error.isEmpty()) return observe.error;
            return needs.isEmpty() ? "me_confirming" : "me_waiting";
        }

        private void updateNeeds(List<Need> next) {
            needs = next;
            missingItems = 0;
            missingFluids = 0;
            Map<String, Long> items = new LinkedHashMap<>();
            Map<String, Long> fluids = new LinkedHashMap<>();
            for (Need need : needs) {
                if (need.amount == 0) continue;
                if (need.fluid) {
                    missingFluids += need.amount;
                    fluids.merge(need.name(), (long) need.amount, Long::sum);
                } else {
                    missingItems += need.amount;
                    items.merge(need.name(), (long) need.amount, Long::sum);
                }
            }
            List<String> labels = new ArrayList<>();
            items.forEach((name, amount) -> labels.add(name + " \u00d7 " + amount));
            fluids.forEach((name, amount) -> labels.add(name + " \u00b7 " + amount + " mB"));
            pending = Collections.unmodifiableList(labels);
        }

        synchronized List<String> pendingMaterials() {
            return pending;
        }

        synchronized String message() {
            String state = status();
            if (state.isEmpty()) return "";
            String text = I18n.format("neikit.preparation." + state);
            return missingItems == 0 && missingFluids == 0 ? text : text + " \u00b7 "
                    + I18n.format("neikit.preparation.me_shortfall", missingItems, missingFluids);
        }
    }

    private static final class Poll {
        int sent;
        long timeout;
        long next;
        long delay = RETRY_MS;
        boolean watching;
        boolean dirty = true;
        String error = "";

        boolean due(long time) {
            if (sent != 0) {
                if (time < timeout) return false;
                sent = 0;
                dirty = true;
            }
            return dirty || time >= next;
        }

        void wake() {
            dirty = true;
        }

        void retryNow() {
            error = "";
            delay = RETRY_MS;
            wake();
        }

        void defer(long time, long fastUntil, boolean slow) {
            long interval = time < fastUntil && !slow ? RETRY_MS : Math.max(2_000, delay);
            next = time + interval;
            delay = Math.min(MAX_RETRY_MS, interval * 2);
            dirty = false;
        }

        void finish(String status, long time, long fastUntil) {
            sent = 0;
            error = status;
            boolean triggered = dirty;
            defer(time, fastUntil, !status.isEmpty());
            dirty = triggered;
        }

        void clear() {
            sent = 0;
            watching = false;
            retryNow();
        }
    }

    private static final class Observation {
        final RecipeId recipe;
        final int amount;
        final MeRefill need;

        Observation(RecipeId recipe, int amount, MeRefill need) {
            this.recipe = recipe;
            this.amount = amount;
            this.need = need;
        }
    }

    static List<MeRefill> refills(Plan plan, Map<ChunkPosition, MachineSnapshot> machines, Progress progress,
            Map<RecipeId, Delivery> deliveries) {
        List<MeRefill> requests = new ArrayList<>();
        for (Need need : refillNeeds(plan, machines, progress, deliveries, Collections.emptyMap())) {
            requests.add(need.request);
        }
        return requests;
    }

    private static List<Need> refillNeeds(Plan plan, Map<ChunkPosition, MachineSnapshot> machines, Progress progress,
            Map<RecipeId, Delivery> deliveries, Map<SupplyKey, Long> delivered) {
        if (progress.done.isEmpty() || plan.state != Plan.State.ACTIVE) return Collections.emptyList();
        List<Plan.Step> steps = new ArrayList<>(plan.steps);
        steps.addAll(plan.blocked);
        List<Production> outputs = new ArrayList<>();
        for (Plan.Step step : steps) {
            if (step.recipe == null) continue;
            for (Plan.Product product : step.items) outputs.add(new Production(step, product, progress, delivered));
        }
        List<Need> needs = new ArrayList<>();
        Delivery local = new Delivery();
        TransferOverlay machine = TransferOverlay.reusableOutputs(local.items, local.fluids);
        Set<ChunkPosition> installed = new HashSet<>();
        boolean hasShortfall = false;
        for (Plan.Step step : steps) {
            if (step.recipe == null || step.crafts == 0 || progress.remaining(step.recipe) == 0) continue;
            long[] loaded = null;
            Boolean reuse = null;
            for (int i = 0; i < step.machineDemands.size(); i++) {
                MachineReadiness.Demand demand = step.machineDemands.get(i);
                if (demand.requested <= 0 || demand.items.isEmpty() && demand.fluids.isEmpty()) continue;
                List<Production> sources = new ArrayList<>();
                boolean processed = false;
                for (Production output : outputs) {
                    if (!output.supplies(step, demand)) continue;
                    sources.add(output);
                    processed |= output.processed;
                }
                if (sources.isEmpty()) continue;
                Delivery delivery = deliveries == null || !processed ? null
                        : deliveries.computeIfAbsent(step.recipe, key -> new Delivery());
                if (loaded == null && machines != null) loaded = InputHints.INSTANCE.loadedForRefill(step, machines, installed);
                long inserted = loaded == null ? 0 : loaded[i];
                long requested = demand.requested - inserted;
                if (requested <= 0) continue;
                long missing = Math.max(0, Math.min(requested, demand.shortfall - inserted));
                if (missing > 0 && machine != null) {
                    if (reuse == null) reuse = machine.handles(step.recipe);
                    if (reuse) {
                        long supplied = local.claim(demand, missing);
                        missing -= supplied;
                        requested -= supplied;
                    }
                }
                long unfilled = missing;
                for (Production source : sources) {
                    long deferred = Math.min(unfilled, source.planned);
                    source.planned -= deferred;
                    unfilled -= deferred;
                }
                int capacity = (int) Math.min(Integer.MAX_VALUE, unfilled);
                List<Credit> credits = new ArrayList<>();
                int refill = 0;
                for (Production source : sources) {
                    int completed = (int) Math.min(capacity - refill, source.completed);
                    if (completed == 0) continue;
                    source.completed -= completed;
                    refill += completed;
                    credits.add(new Credit(source.key, completed));
                    if (delivery != null) delivery.add(source, completed);
                }
                // Include held-only rows so the server reserves shared player stock once before extracting.
                long amount = requested - missing + refill;
                if (deliveries == null && amount > 0) {
                    needs.add(new Need(demand, (int) Math.min(Integer.MAX_VALUE, amount), refill, credits));
                    hasShortfall |= refill > 0;
                }
            }
        }
        return hasShortfall ? needs : Collections.emptyList();
    }

    private static final class Need {
        final MeRefill request;
        final int amount;
        final boolean fluid;
        final MachineReadiness.Demand demand;
        final List<Credit> credits;

        Need(MachineReadiness.Demand demand, int target, int amount, List<Credit> credits) {
            this.demand = demand;
            this.amount = amount;
            this.credits = credits;
            fluid = demand.items.isEmpty();
            request = new MeRefill(demand.items, demand.fluids, target, amount);
        }

        String name() {
            if (fluid) {
                FluidStack display = demand.originalFluid == null ? demand.fluids.get(0) : demand.originalFluid;
                return display.getLocalizedName();
            }
            ItemStack display = demand.originalItem == null ? demand.items.get(0) : demand.originalItem;
            return display.getDisplayName();
        }

        void settle(int count, Map<SupplyKey, Long> delivered) {
            int remaining = Math.min(count, amount);
            for (Credit credit : credits) {
                if (remaining <= 0) break;
                int moved = Math.min(remaining, credit.amount);
                delivered.merge(credit.key, (long) moved, Long::sum);
                remaining -= moved;
            }
        }
    }

    private static final class Credit {
        final SupplyKey key;
        final int amount;

        Credit(SupplyKey key, int amount) {
            this.key = key;
            this.amount = amount;
        }
    }

    private static final class SupplyKey {
        final RecipeId recipe;
        final Object stock;

        SupplyKey(RecipeId recipe, ItemStack item, FluidStack fluid) {
            this.recipe = recipe;
            stock = fluid == null ? StackInfo.itemStackToNBT(item, false) : new FluidStack(fluid, 1);
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof SupplyKey)) return false;
            SupplyKey that = (SupplyKey) other;
            return recipe.equals(that.recipe) && Objects.equals(stock, that.stock);
        }

        @Override
        public int hashCode() {
            return Objects.hash(recipe, stock);
        }
    }

    private static final class Delivery {
        final List<ItemStack> items = new ArrayList<>();
        final List<FluidStack> fluids = new ArrayList<>();

        long claim(MachineReadiness.Demand demand, long requested) {
            long left = requested;
            if (demand.items.isEmpty()) {
                for (FluidStack stack : fluids) {
                    if (stack.amount <= 0 || !demand.matches(stack)) continue;
                    int amount = (int) Math.min(left, stack.amount);
                    stack.amount -= amount;
                    left -= amount;
                    if (left == 0) break;
                }
            } else {
                for (ItemStack stack : items) {
                    if (stack.stackSize <= 0 || !demand.matches(stack)) continue;
                    int amount = (int) Math.min(left, stack.stackSize);
                    stack.stackSize -= amount;
                    left -= amount;
                    if (left == 0) break;
                }
            }
            return requested - left;
        }

        void add(Production source, int amount) {
            if (source.fluid == null) items.add(StockMoves.copyWithCount(source.product.icon, amount));
            else fluids.add(new FluidStack(source.fluid, amount));
        }
    }

    private static final class Production {
        final Plan.Step step;
        final Plan.Product product;
        final FluidStack fluid;
        final boolean processed;
        final SupplyKey key;
        long planned;
        long completed;

        Production(Plan.Step step, Plan.Product product, Progress progress, Map<SupplyKey, Long> delivered) {
            this.step = step;
            this.product = product;
            fluid = product.fluid ? StackInfo.getFluid(product.icon) : null;
            planned = Math.min(product.amount, product.perCraft * Math.min(step.crafts, progress.remaining(step.recipe)));
            key = new SupplyKey(step.recipe, product.icon, fluid);
            long produced = product.perCraft * progress.done.getOrDefault(step.recipe, 0L);
            completed = Math.max(0, produced - delivered.getOrDefault(key, 0L));
            processed = produced > 0;
        }

        boolean supplies(Plan.Step consumer, MachineReadiness.Demand demand) {
            return !consumer.recipe.equals(step.recipe)
                    && (product.fluid ? demand.matches(fluid) : demand.matches(product.icon));
        }
    }
}
