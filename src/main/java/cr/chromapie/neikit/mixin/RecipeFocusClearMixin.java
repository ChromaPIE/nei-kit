package cr.chromapie.neikit.mixin;

import net.minecraft.item.ItemStack;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import codechicken.nei.KeyManager;
import codechicken.nei.NEIClientConfig;
import codechicken.nei.api.ShortcutInputHandler;
import cr.chromapie.neikit.CraftingHighlight;

@Mixin(value = ShortcutInputHandler.class, remap = false)
abstract class RecipeFocusClearMixin {
    @Inject(method = "handleKeyEvent", at = @At("HEAD"))
    private static void neikit$clearPreview(ItemStack hovered, CallbackInfoReturnable<Boolean> ci) {
        if (hovered == null && NEIClientConfig.isLoaded() && KeyManager.isKeyDown("gui.overlay")) CraftingHighlight.select(null);
    }
}
