package cr.chromapie.neikit.transfer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

import net.minecraft.world.ChunkPosition;

import codechicken.nei.recipe.Recipe.RecipeId;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import cr.chromapie.neikit.MeContinuation.Task;
import cr.chromapie.neikit.Plan;

@SideOnly(Side.CLIENT)
public final class CraftingProgress {
    private static final long RETENTION = TimeUnit.MINUTES.toNanos(2);
    private static final Map<Key, Entry> samples = new ConcurrentHashMap<>();

    private CraftingProgress() {}

    public static Sample get(RecipeId recipe, int dimension, ChunkPosition controller) {
        if (recipe == null || controller == null) return null;
        Key key = new Key(recipe, dimension, controller);
        Entry entry = samples.get(key);
        return entry == null ? null : sample(key, entry);
    }

    public static List<Sample> samples(int dimension) {
        List<Sample> result = new ArrayList<>();
        samples.forEach((key, entry) -> {
            if (key.dimension != dimension) return;
            Sample sample = sample(key, entry);
            if (sample != null) result.add(sample);
        });
        return result;
    }

    public static Map<RecipeId, Sample> totals(int dimension) {
        return totals(samples(dimension));
    }

    public static Map<RecipeId, Sample> totals(List<Sample> samples) {
        Map<RecipeId, Sample> latest = new HashMap<>();
        for (Sample sample : samples) {
            latest.merge(sample.recipe, sample, (first, second) -> first.request > second.request ? first : second);
        }
        Map<RecipeId, Sample> result = new HashMap<>();
        for (Sample sample : samples) {
            Sample order = latest.get(sample.recipe);
            if (!sample.task.sameOrder(order.task)) continue;
            result.merge(sample.recipe, sample, Sample::combine);
        }
        return result;
    }

    private static Sample sample(Key key, Entry entry) {
        long target = entry.task.target(key.recipe);
        if (target <= 0) return null;
        long completed = Math.min(target, entry.task.completed(key.recipe));
        double active = (double) entry.crafts * entry.progress / Math.max(1, entry.duration);
        return new Sample(key.recipe, key.controller, entry.task, entry.request, completed, active,
                target, entry.time, entry.running, entry.finished);
    }

    static void update(RecipeId recipe, int dimension, ChunkPosition controller, Task task, int request,
            int crafts, int progress, int duration, boolean running, boolean finished) {
        if (task == null) return;
        Key key = new Key(recipe, dimension, controller);
        samples.compute(key, (ignored, previous) -> previous != null && previous.request > request ? previous
                : new Entry(task, request, crafts, progress, duration, running, finished));
    }

    static void prune(long now) {
        samples.values().removeIf(entry -> entry.finished && now - entry.time >= RETENTION);
    }

    static void clear() {
        samples.clear();
    }

    public static final class Sample {
        public final RecipeId recipe;
        public final ChunkPosition controller;
        public final long completed;
        public final double inProgress;
        public final long target;
        public final double fraction;
        public final long sampledAtNanos;
        public final boolean running;
        public final boolean finished;
        private final Task task;
        private final int request;

        private Sample(RecipeId recipe, ChunkPosition controller, Task task, int request, long completed,
                double inProgress, long target, long sampledAtNanos, boolean running, boolean finished) {
            this.recipe = recipe;
            this.controller = controller;
            this.task = task;
            this.request = request;
            this.completed = completed;
            this.inProgress = Math.min(target - completed, inProgress);
            this.target = target;
            this.fraction = (completed + this.inProgress) / target;
            this.sampledAtNanos = sampledAtNanos;
            this.running = running;
            this.finished = finished;
        }

        public Plan sourcePlan() {
            return task.sourcePlan();
        }

        private Sample combine(Sample other) {
            return new Sample(recipe, null, task, Math.max(request, other.request), Math.max(completed, other.completed),
                    inProgress + other.inProgress, target, Math.max(sampledAtNanos, other.sampledAtNanos),
                    running || other.running, finished && other.finished);
        }
    }

    private static final class Entry {
        final Task task;
        final int request;
        final int crafts;
        final int progress;
        final int duration;
        final long time = System.nanoTime();
        final boolean running;
        final boolean finished;

        Entry(Task task, int request, int crafts, int progress, int duration, boolean running, boolean finished) {
            this.task = task;
            this.request = request;
            this.crafts = crafts;
            this.progress = progress;
            this.duration = duration;
            this.running = running;
            this.finished = finished;
        }
    }

    private static final class Key {
        final RecipeId recipe;
        final int dimension;
        final ChunkPosition controller;

        Key(RecipeId recipe, int dimension, ChunkPosition controller) {
            this.recipe = recipe;
            this.dimension = dimension;
            this.controller = controller;
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof Key)) return false;
            Key key = (Key) other;
            return dimension == key.dimension && recipe.equals(key.recipe) && controller.equals(key.controller);
        }

        @Override
        public int hashCode() {
            return Objects.hash(recipe, dimension, controller);
        }
    }
}
