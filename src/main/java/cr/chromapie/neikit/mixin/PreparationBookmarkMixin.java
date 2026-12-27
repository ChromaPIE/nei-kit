package cr.chromapie.neikit.mixin;

import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.item.ItemStack;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.callback.LocalCapture;

import codechicken.lib.vec.Rectangle4i;
import codechicken.nei.BookmarkPanel;
import codechicken.nei.ItemStackAmount;
import codechicken.nei.api.IBookmarkContainerHandler;
import codechicken.nei.recipe.chain.RecipeChainMath;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import cr.chromapie.neikit.MachineRecipePanel;
import cr.chromapie.neikit.preparation.PreparationClient;

@Mixin(value = BookmarkPanel.class, remap = false)
abstract class PreparationBookmarkMixin {
    @Shadow public abstract void clearTooltips();

    @Inject(method = "calculateBounds", at = @At("RETURN"), cancellable = true)
    private void neikit$reservePreview(GuiContainer gui, CallbackInfoReturnable<Rectangle4i> ci) {
        ci.setReturnValue(MachineRecipePanel.reserveInventorySpace(gui, ci.getReturnValue()));
    }

    @WrapOperation(method = "pullBookmarkItems(Lcodechicken/nei/recipe/chain/RecipeChainMath;Z)Z", at = @At(
            value = "INVOKE", target = "Lcodechicken/nei/NEIClientUtils;getGuiContainer()Lnet/minecraft/client/gui/inventory/GuiContainer;"))
    private GuiContainer neikit$useStorageScreen(Operation<GuiContainer> original) {
        return PreparationClient.sourceGui(original.call());
    }

    @WrapOperation(method = "pullBookmarkItems(Lcodechicken/nei/recipe/chain/RecipeChainMath;Z)Z", at = @At(
            value = "INVOKE", target = "Lcodechicken/nei/ItemStackAmount;of(Ljava/lang/Iterable;)Lcodechicken/nei/ItemStackAmount;",
            ordinal = 0))
    private ItemStackAmount neikit$includePreparationStock(Iterable<ItemStack> slots, Operation<ItemStackAmount> original) {
        ItemStackAmount available = original.call(slots);
        PreparationClient.addStock(available);
        return available;
    }

    @Inject(method = "pullBookmarkItems(Lcodechicken/nei/recipe/chain/RecipeChainMath;Z)Z", at = @At(value = "INVOKE",
            target = "Lcodechicken/nei/ItemStackAmount;isEmpty()Z"), cancellable = true, locals = LocalCapture.CAPTURE_FAILHARD)
    private void neikit$routePull(RecipeChainMath math, boolean shift, CallbackInfoReturnable<Boolean> ci,
            GuiContainer gui, IBookmarkContainerHandler handler, ItemStackAmount requested, InventoryPlayer player,
            ItemStackAmount inventory) {
        if (!requested.isEmpty() && PreparationClient.pull(gui, requested)) {
            clearTooltips();
            ci.setReturnValue(true);
        }
    }
}
