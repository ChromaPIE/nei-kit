package cr.chromapie.neikit.mixin;

import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.item.ItemStack;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import codechicken.nei.recipe.AutoCraftingManager;
import cr.chromapie.neikit.preparation.PreparationClient;

@Mixin(value = AutoCraftingManager.class, remap = false)
abstract class PreparationCraftingMixin {
    @Inject(method = "restoreLayout", at = @At("HEAD"), cancellable = true)
    private static void neikit$keepPreparationLayout(GuiContainer gui, ItemStack[] layout, CallbackInfo ci) {
        if (PreparationClient.isPreparationScreen(gui) || PreparationClient.isMachine(gui)) ci.cancel();
    }
}
