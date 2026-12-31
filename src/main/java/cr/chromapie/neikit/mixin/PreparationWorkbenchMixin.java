package cr.chromapie.neikit.mixin;

import net.minecraft.client.gui.inventory.GuiContainer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;

import codechicken.nei.api.IOverlayHandler;
import codechicken.nei.recipe.RecipeHandlerRef;
import cr.chromapie.neikit.preparation.PreparationClient;

@Mixin(value = RecipeHandlerRef.class, remap = false)
abstract class PreparationWorkbenchMixin {
    @ModifyReturnValue(method = "getOverlayHandler", at = @At("RETURN"))
    private IOverlayHandler neikit$usePreparationStock(IOverlayHandler original, GuiContainer gui) {
        return PreparationClient.workbenchOverlay(gui, ((RecipeHandlerRef) (Object) this).handler, original);
    }
}
