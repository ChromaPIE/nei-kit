package cr.chromapie.neikit.mixin;

import net.minecraft.client.gui.inventory.GuiContainer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import codechicken.nei.ItemStackAmount;
import cr.chromapie.neikit.preparation.PreparationClient;
import cr.chromapie.neikit.transfer.TransferOverlay;

@Mixin(value = ItemStackAmount.class, remap = false)
abstract class PreparationInventoryMixin {
    @Inject(method = "of(Lnet/minecraft/client/gui/inventory/GuiContainer;)Lcodechicken/nei/ItemStackAmount;",
            at = @At("RETURN"))
    private static void neikit$machineInventory(GuiContainer gui, CallbackInfoReturnable<ItemStackAmount> ci) {
        if (PreparationClient.isMachine(gui)) TransferOverlay.addInventory(gui, ci.getReturnValue());
    }

    @Inject(method = "of(Lnet/minecraft/client/gui/inventory/GuiContainer;)Lcodechicken/nei/ItemStackAmount;",
            at = @At("HEAD"), cancellable = true)
    private static void neikit$includePreparationInventory(GuiContainer gui, CallbackInfoReturnable<ItemStackAmount> ci) {
        if (PreparationClient.isPreparationScreen(gui) || PreparationClient.hasWorkbenchStock(gui)) {
            ci.setReturnValue(PreparationClient.workbenchInventory(gui));
        }
    }
}
