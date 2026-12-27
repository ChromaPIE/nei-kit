package cr.chromapie.neikit.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.ScaledResolution;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import codechicken.nei.NEIClientUtils;

@Mixin(value = NEIClientUtils.class, remap = false)
abstract class HudBadgeMixin {
    // NEI scales recipe badges using currentScreen.width. In-world HUD rendering has no GuiScreen.
    // Match the production SRG field and the development field without changing Minecraft.currentScreen.
    @WrapOperation(method = "drawNEIOverlayText(Ljava/lang/String;Lcodechicken/lib/vec/Rectangle4i;FIZ"
            + "Lcodechicken/nei/NEIClientUtils$Alignment;)V", at = {
            @At(value = "FIELD", target = "Lnet/minecraft/client/gui/GuiScreen;field_146294_l:I"),
            @At(value = "FIELD", target = "Lnet/minecraft/client/gui/GuiScreen;width:I")
    })
    private static int neikit$badgeWidth(GuiScreen screen, Operation<Integer> original) {
        if (screen != null) return original.call(screen);
        Minecraft mc = Minecraft.getMinecraft();
        return new ScaledResolution(mc, mc.displayWidth, mc.displayHeight).getScaledWidth();
    }
}
