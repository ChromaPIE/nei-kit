package cr.chromapie.neikit;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.client.resources.I18n;
import net.minecraft.item.ItemStack;
import net.minecraft.world.ChunkPosition;
import net.minecraftforge.fluids.FluidStack;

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

    static void link(BookmarkGrid grid, int group, GuiContainer terminal) {
        Job job = active;
        if (job != null && job.grid == grid && job.groupId == group) job.link(terminal);
    }

    public static void preparingTask(RecipeChainMath math) {
        if (math == null) {
            nextWorker = null;
            return;
        }
        Job linked = active;
        Job job = linked != null && linked.tracking()
                && math.recipeResults.stream().anyMatch(result -> result.groupId == linked.groupId)
                ? linked : new Job(null, -1, null, 0);
        nextWorker = new Task(job, math);
    }

    public static void beginTask() {
        Task task = nextWorker;
        if (task == null) WORKER.remove();
        else WORKER.set(task);
    }

    public static Job currentTask() {
        Task task = WORKER.get();
        if (task == null) return null;
        if (task.math != null) {
            // The NEI iterator sets the multipliers from the task's first inventory snapshot.
            task.job.target(task.math);
            task.math = null;
        }
        return task.job;
    }

    public static boolean tracking(Job job) {
        return job != null && job == active;
    }

    public static int remaining(RecipeId recipe, int requested) {
        Job job = currentTask();
        return job == null ? requested : (int) Math.min(requested, job.progress.remaining(recipe));
    }

    public static void recorded(Job job, RecipeId recipe, int request, int crafts) {
        if (job != null) job.record(recipe, request, crafts);
    }

    public static void scanningStock() {
        Task task = WORKER.get();
        if (task != null) task.scannedStock = PreparationClient.stockVersion();
    }

    public static boolean resume(GuiContainer gui) {
        Task task = WORKER.get();
        if (task == null || !TransferOverlay.active(gui) || !running(gui, task.job)) return false;
        Job job = currentTask();
        Progress progress = job.progress;
        long scanned = task.scannedStock;
        long deadline = job.refillUntil;
        if (progress.done.isEmpty() || deadline == 0 && scanned == PreparationClient.stockVersion()) return false;

        Map<RecipeId, Delivery> deliveries = new LinkedHashMap<>();
        refills(job.plan, null, progress, deliveries);
        long version = PreparationClient.stockVersion();
        List<RecipeId> pending = new ArrayList<>();
        for (Map.Entry<RecipeId, Delivery> entry : deliveries.entrySet()) {
            RecipeId recipe = entry.getKey();
            Delivery delivery = entry.getValue();
            if (TransferOverlay.canUseDelivery(gui, recipe, Collections.emptyList(), Collections.emptyList())) {
                if (PreparationClient.stockVersion() != scanned) return running(gui, job);
            } else if (now() < deadline && (!delivery.items.isEmpty() || !delivery.fluids.isEmpty())
                    && TransferOverlay.canUseDelivery(gui, recipe, delivery.items, delivery.fluids)) {
                pending.add(recipe);
            }
        }
        if (pending.isEmpty()) return false;

        // Read the stamp before testing the preview so a sync during the check is seen by the next pass.
        while (now() < deadline && running(gui, job)) {
            long latest = PreparationClient.stockVersion();
            if (latest != version) {
                for (RecipeId recipe : pending) {
                    if (TransferOverlay.canUseDelivery(gui, recipe, Collections.emptyList(), Collections.emptyList())) {
                        return running(gui, job);
                    }
                }
                version = latest;
            }
            if (job.refillUntil == 0) break;
            try {
                Thread.sleep(25);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        return false;
    }

    private static boolean running(GuiContainer gui, Job job) {
        return job == active && job.linked && gui.mc.currentScreen == gui && AutoCraftingManager.processing()
                && !Thread.currentThread().isInterrupted();
    }

    static Progress progress() {
        Job job = active;
        return job == null ? Progress.EMPTY : job.progress;
    }

    static void tick(Plan plan, Map<ChunkPosition, MachineSnapshot> machines) {
        Job job = active;
        if (job != null) job.tick(plan, machines);
    }

    public static void reply(int tree, int sequence, String status, long items, long fluids, BitSet confirmed) {
        Job job = active;
        if (job != null && job.id == tree) job.reply(sequence, status, items, fluids, confirmed);
    }

    static String message() {
        Job job = active;
        return job == null ? "" : job.message();
    }

    private static long now() {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime());
    }

    private static final class Task {
        final Job job;
        RecipeChainMath math;
        long scannedStock;

        Task(Job job, RecipeChainMath math) {
            this.job = job;
            this.math = math;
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

    public static final class Job {
        final BookmarkGrid grid;
        final BookmarkGroup group;
        final int groupId;
        final long revision;
        final int id;
        final Map<RecipeId, Long> targets = new HashMap<>();
        final Map<RecipeId, Long> done = new HashMap<>();
        private final Set<Integer> receipts = new HashSet<>();
        private final Set<RecipeId> confirmed = new HashSet<>();
        private final Map<RecipeId, Observation> observations = new LinkedHashMap<>();
        private final Map<Integer, Observation> checking = new HashMap<>();
        volatile Progress progress = Progress.EMPTY;
        private volatile Plan plan = Plan.NO_TREE;
        private volatile long refillUntil;
        private volatile boolean linked;
        private boolean linking;
        private long linkDeadline;
        private int sequence;
        private int sent;
        private long sentUntil;
        private Progress sentProgress;
        private long nextRefill;
        private long nextObservation;
        private Plan observedPlan;
        private String message = "";
        private long missingItems;
        private long missingFluids;

        Job(BookmarkGrid grid, int groupId, BookmarkGroup group, long revision) {
            this.grid = grid;
            this.groupId = groupId;
            this.group = group;
            this.revision = revision;
            id = group == null ? 0 : TREES.incrementAndGet();
        }

        synchronized boolean tracking() {
            return linked || linking || !done.isEmpty();
        }

        synchronized void link(GuiContainer terminal) {
            int request = ++sequence;
            if (!PreparationClient.linkMe(id, request, terminal)) return;
            linked = false;
            linking = true;
            linkDeadline = now() + WAIT_MS;
            sentUntil = linkDeadline;
            sent = request;
            checking.clear();
            message = "";
        }

        synchronized void cancel() {
            if (sequence > 0) PreparationClient.cancelMe(id, ++sequence);
        }

        synchronized void target(RecipeChainMath math) {
            boolean complete = !done.isEmpty() && (targets.keySet().stream().noneMatch(recipe -> progress.remaining(recipe) > 0)
                    || plan.state == Plan.State.ACTIVE && plan.blocked.isEmpty()
                            && plan.steps.stream().noneMatch(step -> step.crafts > 0 || step.status == Plan.Status.GATHER));
            if (complete) {
                targets.clear();
                done.clear();
                confirmed.clear();
                observations.clear();
                observedPlan = null;
                plan = Plan.NO_TREE;
                finishRefill("");
                if (!linking) sent = 0;
                checking.clear();
                nextObservation = 0;
            }
            boolean masterRoot = math.hasMasterRoot();
            for (BookmarkItem result : math.recipeResults) {
                if (result.recipeId != null && (!masterRoot || !math.outputRecipes.containsKey(result.recipeId))) {
                    targets.putIfAbsent(result.recipeId, result.getMultiplier());
                }
            }
            publishProgress();
        }

        synchronized void record(RecipeId recipe, int request, int crafts) {
            if (crafts <= 0 || !receipts.add(request)) return;
            done.merge(recipe, (long) crafts, Long::sum);
            publishProgress();
            if (linked) requestRefill();
        }

        private void publishProgress() {
            if (!targets.equals(progress.targets) || !done.equals(progress.done) || !confirmed.equals(progress.confirmed)) {
                progress = new Progress(done, targets, confirmed);
            }
        }

        private void requestRefill() {
            refillUntil = now() + WAIT_MS;
            nextRefill = 0;
        }

        synchronized void tick(Plan plan, Map<ChunkPosition, MachineSnapshot> machines) {
            this.plan = plan;
            long time = now();
            if (linking && time >= linkDeadline) {
                linking = false;
                sent = 0;
                finishRefill("me_terminal");
            }
            if (!linked || plan.state != Plan.State.ACTIVE) return;
            if (sent != 0 && time >= sentUntil) {
                sent = 0;
                checking.clear();
            }
            if (refillUntil != 0 && time >= refillUntil) finishRefill("me_timeout");
            if (observedPlan != plan) {
                observedPlan = plan;
                for (Observation observation : observations.values()) observation.pending = false;
                observe(plan.steps, time);
                observe(plan.blocked, time);
            }
            if ((sent == 0 || !checking.isEmpty()) && refillUntil != 0 && time >= nextRefill) {
                List<MeRefill> needs = refills(plan, machines, progress, null);
                if (!needs.isEmpty()) {
                    checking.clear();
                    sent = 0;
                    message = "me_waiting";
                    if (send(needs, refillUntil)) return;
                    finishRefill("request_too_large");
                } else finishRefill("");
            }
            if (sent == 0 && time >= nextObservation && !observations.isEmpty()) checkOutputs(time);
        }

        private void observe(List<Plan.Step> steps, long time) {
            for (Plan.Step step : steps) {
                if (step.status != Plan.Status.OUTPUT_UNCONFIRMED || step.outputShortfall <= 0) continue;
                int amount = (int) Math.min(Integer.MAX_VALUE, step.outputShortfall);
                Observation observation = observations.get(step.recipe);
                if (observation == null || observation.amount != amount) {
                    Plan.Product target = step.items.get(0);
                    FluidStack fluid = target.fluid ? StackInfo.getFluid(target.icon) : null;
                    long until = observation == null ? time + WAIT_MS : observation.until;
                    observation = new Observation(step.recipe, until, amount, MeRefill.observe(target.icon, fluid, amount));
                    observations.put(step.recipe, observation);
                    nextObservation = time;
                }
                observation.pending = true;
            }
        }

        private void checkOutputs(long time) {
            List<Observation> pending = new ArrayList<>();
            long until = time;
            for (Observation observation : observations.values()) {
                if (!observation.pending || time >= observation.until || confirmed.contains(observation.recipe)) continue;
                pending.add(observation);
                until = Math.max(until, observation.until);
            }
            if (pending.isEmpty()) {
                nextObservation = Long.MAX_VALUE;
                return;
            }
            List<MeRefill> needs = new ArrayList<>();
            // Confirmed recipes already account for part of the same network stock.
            for (RecipeId recipe : confirmed) {
                MeRefill previous = observations.get(recipe).need;
                if (pending.stream().anyMatch(observation -> previous.sameOutput(observation.need))) needs.add(previous);
            }
            for (Observation observation : pending) {
                checking.put(needs.size(), observation);
                needs.add(observation.need);
            }
            nextObservation = time + RETRY_MS;
            if (!send(needs, until)) {
                checking.clear();
                nextObservation = Long.MAX_VALUE;
                message = "request_too_large";
            }
        }

        private boolean send(List<MeRefill> needs, long until) {
            if (!PreparationClient.refillMe(id, ++sequence, needs)) return false;
            sent = sequence;
            sentUntil = until;
            sentProgress = progress;
            return true;
        }

        synchronized void reply(int received, String status, long items, long fluids, BitSet observed) {
            if (received != sent || sent == 0 || now() >= sentUntil) return;
            sent = 0;
            if (linking) {
                linking = false;
                linked = status.isEmpty() && now() < linkDeadline;
                if (!linked) finishRefill(status.isEmpty() ? "me_terminal" : status);
                else if (!done.isEmpty()) requestRefill();
                return;
            }
            if (!status.isEmpty() && !status.equals("me_full")) {
                linked = false;
                checking.clear();
                finishRefill(status);
            } else if (!checking.isEmpty()) {
                boolean changed = false;
                long time = now();
                for (Map.Entry<Integer, Observation> entry : checking.entrySet()) {
                    Observation target = entry.getValue();
                    if (target.pending && time < target.until && observed.get(entry.getKey())) {
                        changed |= confirmed.add(target.recipe);
                    }
                }
                if (changed) publishProgress();
                checking.clear();
            } else if (progress == sentProgress) {
                missingItems = items;
                missingFluids = fluids;
                if (!status.isEmpty() || items == 0 && fluids == 0) finishRefill(status);
                else nextRefill = now() + RETRY_MS;
            }
        }

        private void finishRefill(String status) {
            refillUntil = 0;
            message = status;
            if (status.isEmpty()) {
                missingItems = 0;
                missingFluids = 0;
            }
        }

        synchronized String message() {
            if (message.isEmpty()) return "";
            String text = I18n.format("neikit.preparation." + message);
            return missingItems == 0 && missingFluids == 0 ? text : text + " · "
                    + I18n.format("neikit.preparation.me_shortfall", missingItems, missingFluids);
        }
    }

    private static final class Observation {
        final RecipeId recipe;
        final long until;
        final int amount;
        final MeRefill need;
        boolean pending;

        Observation(RecipeId recipe, long until, int amount, MeRefill need) {
            this.recipe = recipe;
            this.until = until;
            this.amount = amount;
            this.need = need;
        }
    }

    static List<MeRefill> refills(Plan plan, Map<ChunkPosition, MachineSnapshot> machines, Progress progress,
            Map<RecipeId, Delivery> deliveries) {
        if (progress.done.isEmpty() || plan.state != Plan.State.ACTIVE) return Collections.emptyList();
        List<Plan.Step> steps = new ArrayList<>(plan.steps);
        steps.addAll(plan.blocked);
        List<Production> outputs = new ArrayList<>();
        for (Plan.Step step : steps) {
            if (step.recipe == null) continue;
            for (Plan.Product product : step.items) outputs.add(new Production(step, product, progress));
        }
        List<MeRefill> needs = new ArrayList<>();
        Delivery local = new Delivery();
        TransferOverlay machine = TransferOverlay.reusableOutputs(local.items, local.fluids);
        Set<ChunkPosition> installed = new HashSet<>();
        boolean waitingForIntermediate = false;
        for (Plan.Step step : steps) {
            if (step.recipe == null || step.crafts == 0 || progress.remaining(step.recipe) == 0) continue;
            long[] loaded = null;
            Boolean reuse = null;
            for (int i = 0; i < step.machineDemands.size(); i++) {
                MachineReadiness.Demand demand = step.machineDemands.get(i);
                if (demand.requested <= 0) continue;
                List<Production> sources = new ArrayList<>();
                boolean processed = false;
                for (Production output : outputs) {
                    if (!output.supplies(step, demand)) continue;
                    sources.add(output);
                    processed |= output.processed;
                }
                if (!processed) continue;
                Delivery delivery = deliveries == null ? null : deliveries.computeIfAbsent(step.recipe, key -> new Delivery());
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
                // Allocate planned output across consumers before requesting deliveries from completed crafts.
                for (Production source : sources) {
                    long deferred = Math.min(unfilled, source.planned);
                    source.planned -= deferred;
                    unfilled -= deferred;
                }
                long refill = 0;
                for (Production source : sources) {
                    long completed = Math.min(unfilled - refill, source.completed);
                    source.completed -= completed;
                    refill += completed;
                    if (delivery != null && completed > 0) delivery.add(source, (int) Math.min(Integer.MAX_VALUE, completed));
                }
                waitingForIntermediate |= refill > 0;
                long amount = requested - missing + refill;
                if (deliveries == null && amount > 0) {
                    needs.add(new MeRefill(demand.items, demand.fluids, (int) Math.min(Integer.MAX_VALUE, amount)));
                }
            }
        }
        return waitingForIntermediate ? needs : Collections.emptyList();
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
        long planned;
        long completed;

        Production(Plan.Step step, Plan.Product product, Progress progress) {
            this.step = step;
            this.product = product;
            fluid = product.fluid ? StackInfo.getFluid(product.icon) : null;
            planned = Math.min(product.amount, product.perCraft * Math.min(step.crafts, progress.remaining(step.recipe)));
            completed = product.perCraft * progress.done.getOrDefault(step.recipe, 0L);
            processed = completed > 0;
        }

        boolean supplies(Plan.Step consumer, MachineReadiness.Demand demand) {
            return !consumer.recipe.equals(step.recipe)
                    && (product.fluid ? demand.matches(fluid) : demand.matches(product.icon));
        }
    }
}
