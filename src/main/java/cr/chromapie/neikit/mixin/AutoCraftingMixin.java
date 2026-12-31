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
import cr.chromapie.neikit.MeContinuation;
import cr.chromapie.neikit.preparation.Preparation;
import cr.chromapie.neikit.preparation.PreparationClient;

@Mixin(value = AutoCraftingManager.class, remap = false)
abstract class AutoCraftingMixin {
    @Inject(method = "runProcessing", at = @At("HEAD"))
    private static void neikit$trackChain(RecipeChainMath math, CallbackInfo ci) {
        CraftingHighlight.track(math);
        MeContinuation.preparingTask(math);
    }

    @Inject(method = "snapshotLayout", at = @At("HEAD"))
    private static void neikit$beginWorkbenchTask(GuiContainer gui, CallbackInfoReturnable<ItemStack[]> ci) {
        if (Preparation.enabled) PreparationClient.beginWorkbenchTask();
    }

    @Inject(method = "restoreLayout", at = @At("HEAD"), cancellable = true)
    private static void neikit$keepPreparationLayout(GuiContainer gui, ItemStack[] layout, CallbackInfo ci) {
        if (Preparation.enabled && (PreparationClient.isPreparationScreen(gui) || PreparationClient.isMachine(gui)
                || PreparationClient.usedNativeWorkbench(gui))) ci.cancel();
    }
}
