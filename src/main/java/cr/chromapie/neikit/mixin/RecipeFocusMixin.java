package cr.chromapie.neikit.mixin;

import net.minecraft.client.gui.inventory.GuiContainer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import codechicken.nei.api.IRecipeOverlayRenderer;
import codechicken.nei.recipe.RecipeHandlerRef;
import cr.chromapie.neikit.CraftingHighlight;
import cr.chromapie.neikit.InputHints;

@Mixin(value = RecipeHandlerRef.class, remap = false)
abstract class RecipeFocusMixin {
    @Unique private static final IRecipeOverlayRenderer neikit$manualFocus = (manager, slot) -> {};

    @Inject(method = "getRecipeOverlayRenderer", at = @At("RETURN"), cancellable = true)
    private void neikit$manualPreview(GuiContainer gui, CallbackInfoReturnable<IRecipeOverlayRenderer> ci) {
        if (ci.getReturnValue() == null && InputHints.manualFocusAvailable(gui)
                && ((RecipeHandlerRef) (Object) this).getOverlayHandler(gui) == null) {
            ci.setReturnValue(neikit$manualFocus);
        }
    }

    @Inject(method = "useOverlayRenderer", at = @At(value = "FIELD", target =
            "Lcodechicken/nei/LayoutManager;overlayRenderer:Lcodechicken/nei/api/IRecipeOverlayRenderer;"))
    private void neikit$preview(CallbackInfo ci) {
        CraftingHighlight.select((RecipeHandlerRef) (Object) this);
    }

    @Inject(method = "fillCraftingGrid", at = @At(value = "INVOKE", target =
            "Lcodechicken/nei/recipe/RecipeHandlerRef;allowedTransferAlghoritm(Lnet/minecraft/client/gui/inventory/GuiContainer;)Z"))
    private void neikit$fill(CallbackInfo ci) {
        CraftingHighlight.select((RecipeHandlerRef) (Object) this);
    }

    @Inject(method = "craft", at = @At(value = "INVOKE", target =
            "Lcodechicken/nei/api/IOverlayHandler;craft(Lnet/minecraft/client/gui/inventory/GuiContainer;Lcodechicken/nei/recipe/IRecipeHandler;II)Z"))
    private void neikit$execute(CallbackInfoReturnable<Boolean> ci) {
        CraftingHighlight.executing((RecipeHandlerRef) (Object) this);
    }
}
