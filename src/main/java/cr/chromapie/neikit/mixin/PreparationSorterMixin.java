package cr.chromapie.neikit.mixin;

import net.minecraft.client.gui.inventory.GuiContainer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import codechicken.nei.ItemStackAmount;
import cr.chromapie.neikit.preparation.PreparationClient;
import cr.chromapie.neikit.preparation.TerminalStock;

@Mixin(targets = "codechicken.nei.recipe.RecipeSorting$CraftableSorter", remap = false)
abstract class PreparationSorterMixin {
    @Inject(method = "getAvailableItems", at = @At("HEAD"), cancellable = true)
    private static void neikit$sortByCraftingInventory(GuiContainer gui, CallbackInfoReturnable<ItemStackAmount> ci) {
        // A bookmark handler can expose the same ME stock or hide the workbench inventory.
        if (PreparationClient.isPreparationScreen(gui) || TerminalStock.supports(gui)) {
            ci.setReturnValue(ItemStackAmount.of(gui));
        }
    }
}
