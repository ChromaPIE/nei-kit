package cr.chromapie.neikit;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.ChunkPosition;

import codechicken.nei.recipe.Recipe.RecipeId;
import cr.chromapie.neikit.transfer.CraftingProgress;
import cr.chromapie.neikit.transfer.CraftingProgress.Sample;

final class MachineProcessing {
    private final Map<ChunkPosition, Map<RecipeId, Sample>> automatic = new HashMap<>();
    private final Map<ChunkPosition, Map<RecipeId, Plan.Step>> retained = new LinkedHashMap<>();
    private final Map<ChunkPosition, ManualRun> manual = new HashMap<>();
    private final Map<ChunkPosition, Map<RecipeId, RecipeProgress>> machineRows = new HashMap<>();
    private final Map<RecipeId, RecipeProgress> hudRows = new HashMap<>();
    private WorldClient world;
    private Plan sourcePlan;
    private Map<RecipeId, Plan.Step> steps = Collections.emptyMap();
    private Map<RecipeId, Plan.Step> previousSteps = Collections.emptyMap();
    private List<Sample> samples = Collections.emptyList();
    private List<Plan.Step> extraHudRows = Collections.emptyList();

    void begin(WorldClient current, Plan plan) {
        if (!Settings.processingProgress) current = null;
        if (world != current) {
            world = current;
            sourcePlan = null;
            steps = Collections.emptyMap();
            previousSteps = Collections.emptyMap();
            retained.clear();
            manual.clear();
            machineRows.clear();
            hudRows.clear();
        }
        automatic.clear();
        Map<ChunkPosition, Map<RecipeId, Plan.Step>> previous = new HashMap<>(retained);
        retained.clear();
        if (current == null) {
            samples = Collections.emptyList();
            extraHudRows = Collections.emptyList();
            return;
        }
        if (sourcePlan != plan) {
            if (!steps.isEmpty()) previousSteps = steps;
            steps = indexSteps(plan);
            sourcePlan = plan;
        }
        samples = CraftingProgress.samples(current.provider.dimensionId);
        for (Sample sample : samples) {
            automatic.computeIfAbsent(sample.controller, pos -> new HashMap<>()).put(sample.recipe, sample);
            if (sample.finished && (sample.fraction <= 0 || sample.fraction >= 1)) continue;
            Plan.Step step = steps.get(sample.recipe);
            if (step == null) step = findStep(sample.sourcePlan(), sample.recipe);
            if (step == null) step = previous.getOrDefault(sample.controller, Collections.emptyMap()).get(sample.recipe);
            if (step == null) step = previousSteps.get(sample.recipe);
            if (step != null) retain(sample.controller, step);
        }
        manual.forEach((pos, run) -> {
            if (run.step != null) retain(pos, steps.getOrDefault(run.step.recipe, run.step));
        });
    }

    private static Map<RecipeId, Plan.Step> indexSteps(Plan plan) {
        Map<RecipeId, Plan.Step> result = new HashMap<>();
        for (Plan.Step step : plan.steps) if (step.recipe != null) result.put(step.recipe, step);
        for (Plan.Step step : plan.blocked) if (step.recipe != null) result.put(step.recipe, step);
        for (Plan.Step step : plan.displaySteps) if (step.recipe != null) result.put(step.recipe, step);
        return result;
    }

    private static Plan.Step findStep(Plan plan, RecipeId recipe) {
        for (Plan.Step step : plan.steps) if (recipe.equals(step.recipe)) return step;
        for (Plan.Step step : plan.blocked) if (recipe.equals(step.recipe)) return step;
        return null;
    }

    private void retain(ChunkPosition controller, Plan.Step step) {
        if (!step.items.isEmpty()) {
            retained.computeIfAbsent(controller, pos -> new LinkedHashMap<>()).putIfAbsent(step.recipe, step);
        }
    }

    boolean hasSamples() {
        return !samples.isEmpty();
    }

    Map<ChunkPosition, Map<RecipeId, Plan.Step>> retained() {
        return retained;
    }

    Set<RecipeId> observe(ChunkPosition pos, TileEntity tile, List<Plan.Step> candidates, MachineSnapshot snapshot) {
        if (world == null) return Collections.emptySet();
        Map<RecipeId, Sample> provided = automatic.getOrDefault(pos, Collections.emptyMap());
        boolean automaticRunning = provided.values().stream().anyMatch(sample -> !sample.finished);
        ManualRun run = null;
        if (!automaticRunning && snapshot != null && snapshot.process != null) {
            ManualRun previous = manual.get(pos);
            MachineSnapshot.Process process = snapshot.process;
            boolean sameRecipe = previous != null && previous.tile == tile && previous.recipeMap.equals(snapshot.recipeMap)
                    && previous.process.sameOutputs(process) && previous.candidates.equals(candidates);
            if (sameRecipe && previous.process == process) {
                run = previous;
            } else {
                Plan.Step match = sameRecipe ? previous.step : GregTechRecipes.processingStep(snapshot.recipeMap, process, candidates);
                run = new ManualRun(tile, snapshot.recipeMap, process, candidates, match);
                manual.put(pos, run);
            }
        } else {
            manual.remove(pos);
        }
        if (run == null && provided.isEmpty()) {
            machineRows.remove(pos);
            return Collections.emptySet();
        }
        long now = System.nanoTime();
        Map<RecipeId, RecipeProgress> rows = machineRows.computeIfAbsent(pos, ignored -> new HashMap<>());
        Set<RecipeId> live = new HashSet<>();
        for (Plan.Step step : candidates) {
            RecipeId recipe = step.recipe;
            Sample sample = provided.get(recipe);
            if (run != null && run.step == step) {
                rows.computeIfAbsent(recipe, id -> new RecipeProgress()).update(run.process.fraction(), run.process.running, now);
                live.add(recipe);
            } else if (sample != null && (!sample.finished || sample.fraction > 0
                    && (sample.fraction < 1 || step.crafts == 0))) {
                rows.computeIfAbsent(recipe, id -> new RecipeProgress()).update(sample.fraction, sample.running, sample.sampledAtNanos);
                live.add(recipe);
            }
        }
        rows.keySet().retainAll(live);
        return live;
    }

    void end(Set<ChunkPosition> seen) {
        manual.keySet().retainAll(seen);
        machineRows.keySet().retainAll(seen);
        Map<RecipeId, Sample> totals = CraftingProgress.totals(samples);
        Set<RecipeId> visible = new HashSet<>();
        Set<RecipeId> repeated = new HashSet<>();
        Map<RecipeId, ManualRun> byRecipe = new HashMap<>();
        for (ManualRun run : manual.values()) {
            if (run.step == null) continue;
            RecipeId recipe = run.step.recipe;
            if (byRecipe.putIfAbsent(recipe, run) != null) repeated.add(recipe);
        }
        long now = System.nanoTime();
        byRecipe.keySet().removeAll(repeated);
        totals.forEach((recipe, sample) -> {
            if (sample.finished && byRecipe.containsKey(recipe)) return;
            Plan.Step step = steps.get(recipe);
            if (sample.finished && (sample.fraction <= 0 || sample.fraction >= 1 && step != null && step.crafts > 0)) return;
            hudRows.computeIfAbsent(recipe, id -> new RecipeProgress()).update(sample.fraction, sample.running, sample.sampledAtNanos);
            visible.add(recipe);
        });
        byRecipe.forEach((recipe, run) -> {
            Sample sample = totals.get(recipe);
            if (sample != null && !sample.finished) return;
            hudRows.computeIfAbsent(recipe, id -> new RecipeProgress()).update(run.process.fraction(), run.process.running, now);
            visible.add(recipe);
        });
        hudRows.keySet().retainAll(visible);
        Map<RecipeId, Plan.Step> extras = new LinkedHashMap<>();
        if (sourcePlan != null) {
            for (Plan.Step step : sourcePlan.displaySteps) visible.remove(step.recipe);
        }
        for (Map<RecipeId, Plan.Step> atController : retained.values()) {
            for (Plan.Step step : atController.values()) {
                if (visible.contains(step.recipe)) extras.putIfAbsent(step.recipe, step);
            }
        }
        for (ManualRun run : byRecipe.values()) {
            if (visible.contains(run.step.recipe)) extras.putIfAbsent(run.step.recipe, run.step);
        }
        extraHudRows = new ArrayList<>(extras.values());
    }

    RecipeProgress machineRow(ChunkPosition controller, RecipeId recipe) {
        return machineRows.getOrDefault(controller, Collections.emptyMap()).get(recipe);
    }

    RecipeProgress hudRow(RecipeId recipe) {
        return hudRows.get(recipe);
    }

    List<Plan.Step> extraHudRows() {
        return extraHudRows;
    }

    private static final class ManualRun {
        final TileEntity tile;
        final String recipeMap;
        final MachineSnapshot.Process process;
        final List<Plan.Step> candidates;
        final Plan.Step step;

        ManualRun(TileEntity tile, String recipeMap, MachineSnapshot.Process process, List<Plan.Step> candidates,
                Plan.Step step) {
            this.tile = tile;
            this.recipeMap = recipeMap;
            this.process = process;
            this.candidates = candidates;
            this.step = step;
        }
    }
}
