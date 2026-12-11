package cr.chromapie.neikit.mixin;

import net.minecraft.client.gui.inventory.GuiContainer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import codechicken.nei.LayoutManager;
import codechicken.nei.VisiblityData;
import cr.chromapie.neikit.preparation.PreparationClient;

@Mixin(value = LayoutManager.class, remap = false)
abstract class PreparationLayoutMixin {
    @Inject(method = "updateWidgetVisiblities", at = @At("TAIL"))
    private static void neikit$addPreparationButton(GuiContainer gui, VisiblityData visibility, CallbackInfo ci) {
        if (visibility.showNEI) PreparationClient.addButton();
    }
}
