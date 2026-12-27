package cr.chromapie.neikit.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import codechicken.nei.recipe.RecipeHandlerRef;
import cr.chromapie.neikit.CraftingHighlight;

@Mixin(value = RecipeHandlerRef.class, remap = false)
abstract class RecipeFocusMixin {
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
