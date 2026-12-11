package cr.chromapie.neikit.mixin;

import net.minecraft.client.gui.GuiScreen;
import net.minecraft.inventory.Slot;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import cr.chromapie.neikit.preparation.PreparationClient;

@Pseudo
@Mixin(targets = "yalter.mousetweaks.handlers.ContainerContext", remap = false)
abstract class MouseTweaksSlotMixin {
    @Inject(method = "getSelectedSlot", at = @At("HEAD"), cancellable = true)
    private void neikit$useModularSlot(GuiScreen gui, int slots, CallbackInfoReturnable<Slot> ci) {
        if (PreparationClient.isPreparationScreen(gui)) ci.setReturnValue(PreparationClient.hoveredSlot(gui));
    }

    @Inject(method = "clickSlot", at = @At("HEAD"), cancellable = true)
    private void neikit$takeDisplayedMaterial(GuiScreen gui, Slot slot, int button, boolean shift, CallbackInfo ci) {
        if (PreparationClient.clickStock(gui, slot, button, shift)) ci.cancel();
    }
}
