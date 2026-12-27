package cr.chromapie.neikit.mixin;

import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.item.ItemStack;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import codechicken.nei.recipe.AutoCraftingManager;
import codechicken.nei.recipe.chain.RecipeChainMath;
import cr.chromapie.neikit.CraftingHighlight;
import cr.chromapie.neikit.NeiKit;
import cr.chromapie.neikit.preparation.Preparation;
import cr.chromapie.neikit.preparation.PreparationClient;
import cr.chromapie.neikit.transfer.TransferOverlay;

@Mixin(value = AutoCraftingManager.class, remap = false)
abstract class AutoCraftingMixin {
    @Inject(method = "runProcessing", at = @At("HEAD"))
    private static void neikit$trackChain(RecipeChainMath math, CallbackInfo ci) {
        CraftingHighlight.track(math);
    }

    @Inject(method = "snapshotLayout", at = @At("HEAD"))
    private static void neikit$beginTask(GuiContainer gui, CallbackInfoReturnable<ItemStack[]> ci) {
        if (NeiKit.machineTransfer) TransferOverlay.beginTask(gui);
    }

    @Inject(method = "restoreLayout", at = @At("HEAD"), cancellable = true)
    private static void neikit$keepPreparationLayout(GuiContainer gui, ItemStack[] layout, CallbackInfo ci) {
        if (Preparation.enabled && (PreparationClient.isPreparationScreen(gui) || PreparationClient.isMachine(gui))) ci.cancel();
    }
}
