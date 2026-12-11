package cr.chromapie.neikit.mixin;

import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.item.ItemStack;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import codechicken.nei.ItemStackAmount;
import codechicken.nei.recipe.AutoCraftingManager;
import cr.chromapie.neikit.preparation.PreparationClient;

@Mixin(value = AutoCraftingManager.class, remap = false)
abstract class PreparationCraftingMixin {
    @Inject(method = "getInventoryItems", at = @At("RETURN"), cancellable = true)
    private static void neikit$includePreparationInventory(GuiContainer gui, CallbackInfoReturnable<ItemStackAmount> ci) {
        ci.setReturnValue(PreparationClient.inventoryFor(gui, ci.getReturnValue()));
    }

    @Inject(method = "restoreLayout", at = @At("HEAD"), cancellable = true)
    private static void neikit$keepPreparationLayout(GuiContainer gui, ItemStack[] layout, CallbackInfo ci) {
        if (PreparationClient.isPreparationScreen(gui)) ci.cancel();
    }
}
