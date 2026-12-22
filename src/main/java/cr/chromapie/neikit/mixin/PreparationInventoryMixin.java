package cr.chromapie.neikit.mixin;

import net.minecraft.client.gui.inventory.GuiContainer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import codechicken.nei.ItemStackAmount;
import cr.chromapie.neikit.preparation.PreparationClient;

@Mixin(value = ItemStackAmount.class, remap = false)
abstract class PreparationInventoryMixin {
    @Inject(method = "of(Lnet/minecraft/client/gui/inventory/GuiContainer;)Lcodechicken/nei/ItemStackAmount;",
            at = @At("RETURN"), cancellable = true)
    private static void neikit$includePreparationInventory(GuiContainer gui, CallbackInfoReturnable<ItemStackAmount> ci) {
        if (PreparationClient.isPreparationScreen(gui)) {
            ci.setReturnValue(PreparationClient.inventoryFor(gui, ci.getReturnValue()));
        }
    }
}
