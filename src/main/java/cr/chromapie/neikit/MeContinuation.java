package cr.chromapie.neikit;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.client.resources.I18n;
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

public final class MeContinuation {
    private static final long RETRY_MS = 500;
    private static final long WAIT_MS = 12_000;
    private static final AtomicInteger TREES = new AtomicInteger();
    private static final ThreadLocal<Task> WORKER = new ThreadLocal<>();
    private static volatile Job active;
    private static Task nextWorker;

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
        if (nextWorker == null) WORKER.remove();
        else WORKER.set(nextWorker);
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

    public static void awaitDelivery(GuiContainer gui) throws InterruptedException {
        Job job = currentTask();
        while (job != null && job == active && job.waiting && gui.mc.currentScreen == gui
                && AutoCraftingManager.processing() && now() < job.deadline) Thread.sleep(50);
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
        private final Map<Integer, RecipeId> checking = new HashMap<>();
        volatile Progress progress = Progress.EMPTY;
        volatile boolean waiting;
        volatile long deadline;
        private boolean complete;
        private boolean linked;
        private boolean linking;
        private long linkDeadline;
        private int sequence;
        private int sent;
        private long nextRequest;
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
            sent = request;
            checking.clear();
            message = "";
        }

        synchronized void cancel() {
            if (sequence > 0) PreparationClient.cancelMe(id, ++sequence);
        }

        synchronized void target(RecipeChainMath math) {
            if (complete) {
                targets.clear();
                done.clear();
                confirmed.clear();
                complete = false;
            }
            for (BookmarkItem result : math.recipeResults) {
                if (result.recipeId != null) {
                    targets.putIfAbsent(result.recipeId, result.getMultiplier());
                }
            }
            progress = new Progress(done, targets, confirmed);
        }

        synchronized void record(RecipeId recipe, int request, int crafts) {
            if (crafts <= 0 || !receipts.add(request)) return;
            done.merge(recipe, (long) crafts, Long::sum);
            progress = new Progress(done, targets, confirmed);
            if (this == active && (linked || linking)) waitForStock();
        }

        private void waitForStock() {
            deadline = now() + WAIT_MS;
            nextRequest = now() + 150;
            message = "me_waiting";
            waiting = true;
        }

        synchronized void tick(Plan plan, Map<ChunkPosition, MachineSnapshot> machines) {
            long now = now();
            if (linking) {
                if (now >= linkDeadline) {
                    linking = false;
                    finish("me_terminal");
                }
                return;
            }
            if (!waiting) {
                complete = !done.isEmpty() && plan.state == Plan.State.ACTIVE && plan.blocked.isEmpty()
                        && plan.steps.stream().noneMatch(step -> step.crafts > 0 || step.status == Plan.Status.GATHER
                                || step.status == Plan.Status.OUTPUT_UNCONFIRMED || step.status == Plan.Status.ME_PENDING);
                return;
            }
            if (now >= deadline) {
                finish("me_timeout");
                return;
            }
            if (sent != 0 || now < nextRequest || plan.state != Plan.State.ACTIVE) return;
            if (!linked) {
                finish(message.equals("me_waiting") ? "me_terminal" : message);
                return;
            }
            List<MeRefill> needs = needs(plan, machines, checking);
            if (needs.isEmpty()) finish("");
            else if (PreparationClient.refillMe(id, ++sequence, needs)) sent = sequence;
            else finish("request_too_large");
        }

        synchronized void reply(int received, String status, long items, long fluids, BitSet observed) {
            if (received != sent || sent == 0) return;
            sent = 0;
            if (linking) {
                linking = false;
                linked = status.isEmpty();
                if (!linked) finish(status);
                else if (!done.isEmpty()) waitForStock();
                return;
            }
            if (!waiting) return;
            boolean allConfirmed = true;
            for (Map.Entry<Integer, RecipeId> entry : checking.entrySet()) {
                if (observed.get(entry.getKey())) confirmed.add(entry.getValue());
                else allConfirmed = false;
            }
            if (!checking.isEmpty()) progress = new Progress(done, targets, confirmed);
            checking.clear();
            if (status.isEmpty() || status.equals("me_full")) {
                missingItems = items;
                missingFluids = fluids;
            }
            if (!status.isEmpty()) {
                if (!status.equals("me_full")) linked = false;
                finish(status);
            } else if (items == 0 && fluids == 0 && allConfirmed) finish("");
            else nextRequest = now() + RETRY_MS;
        }

        private void finish(String status) {
            sent = 0;
            checking.clear();
            message = status;
            if (status.isEmpty()) {
                missingItems = 0;
                missingFluids = 0;
            }
            waiting = false;
        }

        synchronized String message() {
            if (message.isEmpty()) return "";
            String text = I18n.format("neikit.preparation." + message);
            return missingItems == 0 && missingFluids == 0 ? text : text + " · "
                    + I18n.format("neikit.preparation.me_shortfall", missingItems, missingFluids);
        }
    }

    static List<MeRefill> needs(Plan plan, Map<ChunkPosition, MachineSnapshot> machines,
            Map<Integer, RecipeId> checking) {
        List<Plan.Step> steps = new ArrayList<>(plan.steps);
        steps.addAll(plan.blocked);
        List<Production> outputs = new ArrayList<>();
        for (Plan.Step step : steps) {
            if (step.recipe == null) continue;
            for (Plan.Product product : step.items) outputs.add(new Production(step, product));
        }
        List<MeRefill> needs = new ArrayList<>();
        Set<ChunkPosition> installed = new HashSet<>();
        boolean waitingForIntermediate = false;
        for (Plan.Step step : steps) {
            if (step.recipe == null || step.crafts == 0) continue;
            long[] loaded = null;
            for (int i = 0; i < step.machineDemands.size(); i++) {
                MachineReadiness.Demand demand = step.machineDemands.get(i);
                if (demand.requested <= 0) continue;
                List<Production> sources = outputs.stream().filter(output -> output.supplies(step, demand))
                        .collect(Collectors.toList());
                if (sources.stream().noneMatch(output -> output.product.maxProcessedOutput > 0)) continue;
                if (loaded == null) loaded = InputHints.INSTANCE.loadedForRefill(step, machines, installed);
                long requested = demand.requested - loaded[i];
                if (requested <= 0) continue;
                long missing = Math.max(0, Math.min(requested, demand.shortfall - loaded[i]));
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
                }
                waitingForIntermediate |= refill > 0;
                long amount = requested - missing + refill;
                if (amount > 0) needs.add(new MeRefill(demand.items, demand.fluids, (int) Math.min(Integer.MAX_VALUE, amount)));
            }
        }
        if (!waitingForIntermediate) needs.clear();
        for (Plan.Step step : steps) {
            if (step.status != Plan.Status.OUTPUT_UNCONFIRMED || step.outputShortfall <= 0) continue;
            Plan.Product target = step.items.get(0);
            FluidStack fluid = target.fluid ? StackInfo.getFluid(target.icon) : null;
            checking.put(needs.size(), step.recipe);
            needs.add(MeRefill.observe(target.icon, fluid, (int) Math.min(Integer.MAX_VALUE, step.outputShortfall)));
        }
        return needs;
    }

    private static final class Production {
        final Plan.Step step;
        final Plan.Product product;
        final FluidStack fluid;
        long planned;
        long completed;

        Production(Plan.Step step, Plan.Product product) {
            this.step = step;
            this.product = product;
            fluid = product.fluid ? StackInfo.getFluid(product.icon) : null;
            planned = step.crafts > 0 ? product.amount : 0;
            completed = product.maxProcessedOutput;
        }

        boolean supplies(Plan.Step consumer, MachineReadiness.Demand demand) {
            return !consumer.recipe.equals(step.recipe)
                    && (product.fluid ? demand.matches(fluid) : demand.matches(product.icon));
        }
    }
}
