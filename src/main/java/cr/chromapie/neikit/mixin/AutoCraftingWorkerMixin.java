package cr.chromapie.neikit.mixin;

import net.minecraft.client.gui.inventory.GuiContainer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;

import codechicken.nei.recipe.Recipe.RecipeId;
import codechicken.nei.recipe.RecipeHandlerRef;
import cr.chromapie.neikit.MeContinuation;
import cr.chromapie.neikit.transfer.TransferOverlay;

@Mixin(targets = "codechicken.nei.recipe.AutoCraftingManager$1", remap = false)
abstract class AutoCraftingWorkerMixin {
    @Inject(method = "execute", at = @At("HEAD"))
    private void neikit$beginTask(CallbackInfo ci) {
        MeContinuation.beginTask();
    }

    @Inject(method = "execute", at = @At("RETURN"))
    private void neikit$endTask(CallbackInfo ci) {
        MeContinuation.endTask();
    }

    @WrapOperation(method = "execute", at = @At(value = "INVOKE", target =
            "Lcodechicken/nei/recipe/RecipeHandlerRef;of(Lcodechicken/nei/recipe/Recipe$RecipeId;)Lcodechicken/nei/recipe/RecipeHandlerRef;"))
    private RecipeHandlerRef neikit$dispatch(RecipeId recipe, Operation<RecipeHandlerRef> original) {
        RecipeHandlerRef ready = original.call(recipe);
        MeContinuation.dispatch(recipe, ready);
        return ready;
    }

    @Inject(method = "execute", at = @At(value = "INVOKE", target =
            "Lcodechicken/nei/ItemStackAmount;of(Lnet/minecraft/client/gui/inventory/GuiContainer;)Lcodechicken/nei/ItemStackAmount;"))
    private void neikit$scanStock(CallbackInfo ci) {
        MeContinuation.scanningStock();
    }

    @Inject(method = "execute", at = @At(value = "INVOKE", target =
            "Lcodechicken/nei/recipe/chain/RecipeChainIterator;next()Ljava/util/Map;", shift = At.Shift.AFTER))
    private void neikit$setOrder(CallbackInfo ci, @Local GuiContainer gui) {
        if (TransferOverlay.active(gui)) MeContinuation.processingTask();
    }

    // NEI reads changed here to decide whether to rebuild the iterator.
    @ModifyVariable(method = "execute", at = @At(value = "LOAD", ordinal = 0), index = 5)
    private boolean neikit$resumeAfterRefill(boolean changed, @Local GuiContainer gui) {
        return changed || MeContinuation.resume(gui);
    }
}
