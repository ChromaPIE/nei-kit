package cr.chromapie.neikit.mixin;

import net.minecraft.client.gui.inventory.GuiContainer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import codechicken.nei.ItemStackAmount;
import codechicken.nei.recipe.RecipeItemsTooltipLineHandler;
import cr.chromapie.neikit.preparation.PreparationClient;

@Mixin(value = RecipeItemsTooltipLineHandler.class, remap = false)
abstract class PreparationRecipeTooltipMixin {
    @WrapOperation(method = "getInventoryItems", at = @At(value = "INVOKE", target =
            "Lcodechicken/nei/ItemStackAmount;of(Lnet/minecraft/client/gui/inventory/GuiContainer;)Lcodechicken/nei/ItemStackAmount;"))
    private static ItemStackAmount neikit$recipeInventory(GuiContainer gui, Operation<ItemStackAmount> original) {
        return PreparationClient.planningInventory(gui, original.call(gui));
    }
}
