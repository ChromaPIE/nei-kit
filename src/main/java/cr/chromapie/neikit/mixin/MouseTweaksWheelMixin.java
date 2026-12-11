package cr.chromapie.neikit.mixin;

import net.minecraft.client.gui.GuiScreen;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.llamalad7.mixinextras.sugar.Local;
import cr.chromapie.neikit.preparation.PreparationClient;

@Pseudo
@Mixin(targets = "yalter.mousetweaks.handlers.WheelHandler", remap = false)
abstract class MouseTweaksWheelMixin {
    @Inject(method = "handleWheelTweak", at = @At(value = "INVOKE", ordinal = 0,
            target = "Lyalter/mousetweaks/handlers/WheelHandler;getSlotNumber(Lnet/minecraft/inventory/Slot;)I"),
            cancellable = true)
    private static void neikit$movePreparationStock(GuiScreen gui, Slot slot, ItemStack held, int slots, int wheel,
            @Coerce Object context, CallbackInfo ci, @Local(index = 6) int count, @Local(index = 10) boolean push) {
        // Mouse Tweaks normally places the remainder back in the source slot.
        if (PreparationClient.scrollStock(gui, slot, push ? count : 0)) ci.cancel();
    }
}
