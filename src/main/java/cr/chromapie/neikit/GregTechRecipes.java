package cr.chromapie.neikit;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import net.minecraft.item.ItemStack;
import net.minecraftforge.fluids.FluidStack;

import codechicken.nei.recipe.Recipe.RecipeId;
import codechicken.nei.recipe.RecipeHandlerRef;
import gregtech.api.util.GTRecipe;
import gregtech.nei.GTNEIDefaultHandler;

final class GregTechRecipes {
    static final String ASSEMBLY_LINE = "gt.recipe.fakeAssemblylineProcess";

    private GregTechRecipes() {}

    static List<MachineReadiness.OrderedInput> orderedInputs(RecipeId id) {
        RecipeHandlerRef reference = RecipeHandlerRef.of(id);
        if (reference == null || !(reference.handler instanceof GTNEIDefaultHandler)) {
            return Collections.emptyList();
        }
        GTNEIDefaultHandler handler = (GTNEIDefaultHandler) reference.handler;
        GTRecipe recipe = ((GTNEIDefaultHandler.CachedDefaultRecipe) handler.arecipes.get(reference.recipeIndex)).mRecipe;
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
