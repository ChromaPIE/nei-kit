package cr.chromapie.neikit;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import net.minecraft.item.ItemStack;
import net.minecraftforge.fluids.FluidStack;

import codechicken.nei.recipe.FurnaceRecipeHandler;
import codechicken.nei.recipe.IRecipeHandler;
import codechicken.nei.recipe.Recipe.RecipeId;
import codechicken.nei.recipe.RecipeHandlerRef;
import cr.chromapie.neikit.preparation.StockMoves;
import gregtech.api.recipe.RecipeMap;
import gregtech.api.recipe.RecipeMaps;
import gregtech.api.util.GTOreDictUnificator;
import gregtech.api.util.GTRecipe;
import gregtech.nei.GTNEIDefaultHandler;

final class GregTechRecipes {
    static final String ASSEMBLY_LINE = "gt.recipe.fakeAssemblylineProcess";

    private GregTechRecipes() {}

    private static GTRecipe recipe(RecipeId id, RecipeMap<?> map) {
        RecipeHandlerRef reference = RecipeHandlerRef.of(id);
        if (reference == null || !(reference.handler instanceof GTNEIDefaultHandler)) return null;
        GTNEIDefaultHandler handler = (GTNEIDefaultHandler) reference.handler;
        if (map != null && handler.getRecipeMap() != map) return null;
        Object cached = handler.arecipes.get(reference.recipeIndex);
        return cached instanceof GTNEIDefaultHandler.CachedDefaultRecipe
                ? ((GTNEIDefaultHandler.CachedDefaultRecipe) cached).mRecipe : null;
    }

    static boolean matchesMap(IRecipeHandler handler, String mapName) {
        RecipeMap<?> map = RecipeMap.ALL_RECIPE_MAPS.get(mapName);
        if (map == null) return false;
        if (handler.getClass() == FurnaceRecipeHandler.class) return map == RecipeMaps.furnaceRecipes;
        if (!(handler instanceof GTNEIDefaultHandler)) return false;
        return map == ((GTNEIDefaultHandler) handler).getRecipeMap()
                || handler.getOverlayIdentifier() != null
                        && handler.getOverlayIdentifier().equals(map.getFrontend().getUIProperties().neiTransferRectId);
    }

    static Plan.Step processingStep(String mapName, MachineSnapshot.Process process, List<Plan.Step> candidates) {
        RecipeMap<?> map = RecipeMap.ALL_RECIPE_MAPS.get(mapName);
        if (map == null || candidates.isEmpty()) return null;
        GTRecipe matched = processingRecipe(map.getAllRecipes(), ASSEMBLY_LINE.equals(mapName), process);
        if (matched == null) return null;
        Plan.Step result = null;
        for (Plan.Step step : candidates) {
            if (step.recipe == null || recipe(step.recipe, map) != matched) continue;
            if (result != null && !result.recipe.equals(step.recipe)) return null;
            result = step;
        }
        return result;
    }

    static GTRecipe processingRecipe(Iterable<GTRecipe> recipes, boolean assemblyLine, MachineSnapshot.Process process) {
        GTRecipe matched = null;
        for (GTRecipe recipe : recipes) {
            if (!recipe.mEnabled || (recipe.mFakeRecipe && !assemblyLine) || !pendingOutputsMatch(recipe, process)) continue;
            if (matched != null && matched != recipe) return null;
            matched = recipe;
        }
        return matched;
    }

    private static boolean pendingOutputsMatch(GTRecipe recipe, MachineSnapshot.Process process) {
        for (ItemStack actual : process.items) {
            if (recipe.mOutputs == null || Arrays.stream(recipe.mOutputs).noneMatch(expected -> expected != null
                    && (StockMoves.sameItem(expected, actual) || StockMoves.sameItem(GTOreDictUnificator.get(expected), actual)))) {
                return false;
            }
        }
        for (FluidStack actual : process.fluids) {
            if (recipe.mFluidOutputs == null || Arrays.stream(recipe.mFluidOutputs).noneMatch(actual::isFluidEqual)) return false;
        }
        return !process.items.isEmpty() || !process.fluids.isEmpty();
    }

    static List<MachineReadiness.OrderedInput> orderedInputs(RecipeId id) {
        GTRecipe recipe = recipe(id, null);
        if (recipe == null) return Collections.emptyList();
        ItemStack[][] alternatives = recipe instanceof GTRecipe.GTRecipe_WithAlt ? ((GTRecipe.GTRecipe_WithAlt) recipe).mOreDictAlt : null;
        List<MachineReadiness.OrderedInput> slots = new ArrayList<>();
        // NEI normalizes the bookmark ID. Only the native recipe arrays preserve the assembly line's port order.
        for (int i = 0; i < recipe.mInputs.length; i++) {
            ItemStack stack = recipe.mInputs[i];
            if (stack != null) {
                ItemStack[] variants = alternatives == null || i >= alternatives.length ? null : alternatives[i];
                slots.add(new MachineReadiness.OrderedInput(i, stack, variants == null || variants.length == 0
                        ? Collections.singletonList(stack) : Arrays.asList(variants)));
            }
        }
        for (int i = 0; i < recipe.mFluidInputs.length; i++) {
            FluidStack fluid = recipe.mFluidInputs[i];
            if (fluid != null) {
                slots.add(new MachineReadiness.OrderedInput(i, fluid));
            }
        }
        return slots;
    }
}
