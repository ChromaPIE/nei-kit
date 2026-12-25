package cr.chromapie.neikit.mixin;

import java.awt.Rectangle;
import java.util.List;

import net.minecraft.client.Minecraft;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;

import cr.chromapie.neikit.InputAllocation.Hint;
import cr.chromapie.neikit.InputHints;
import cr.chromapie.neikit.preparation.Preparation;
import cr.chromapie.neikit.preparation.PreparationMaterialTooltip;

@Pseudo
@Mixin(targets = "com.slprime.chromatictooltips.TooltipRenderer", remap = false)
abstract class ChromaticTooltipMixin {
    @WrapOperation(method = "draw", at = @At(value = "INVOKE", target = "Lcom/slprime/chromatictooltips/TooltipRenderer;"
            + "drawContent(Lcom/slprime/chromatictooltips/api/TooltipContext;"
            + "Lcom/slprime/chromatictooltips/component/SectionComponent;FII)V"), require = 0)
    private void neikit$drawWithMaterialTooltip(@Coerce Object renderer, @Coerce Object tooltipContext,
            @Coerce Object page, float scale, int x, int y, Operation<Void> original, @Local Rectangle bounds) {
        int left = bounds.x;
        int top = bounds.y;
        Runnable draw = () -> original.call(renderer, tooltipContext, page, scale, x + bounds.x - left, y + bounds.y - top);
        if (Preparation.enabled) {
            PreparationMaterialTooltip.drawAboveChromaticTooltip(bounds, draw);
        } else {
            List<Hint> hints = InputHints.hovered();
            if (hints != null) InputHints.drawHeading(Minecraft.getMinecraft().fontRenderer, bounds, hints);
            draw.run();
        }
    }
}
