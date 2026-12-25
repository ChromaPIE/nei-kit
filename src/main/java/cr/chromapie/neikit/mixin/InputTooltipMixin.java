package cr.chromapie.neikit.mixin;

import java.awt.Dimension;
import java.awt.Rectangle;
import java.util.List;

import net.minecraft.client.gui.FontRenderer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import codechicken.lib.gui.GuiDraw;
import codechicken.nei.guihook.GuiContainerManager;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.ref.LocalIntRef;
import cr.chromapie.neikit.InputAllocation.Hint;
import cr.chromapie.neikit.InputHints;

// Chromatic Tooltips Compat can overwrite drawPagedTooltip and route it to TooltipRenderer.
@Mixin(value = GuiContainerManager.class, remap = false, priority = 1100)
abstract class InputTooltipMixin {
    @Inject(method = "drawPagedTooltip", require = 0, at = @At(value = "INVOKE",
            target = "Lcodechicken/nei/NEIModContainer;isGTNHLibLoaded()Z"))
    private static void neikit$addHeading(FontRenderer font, int left, int top, List<String> tooltip, CallbackInfo ci,
            @Local(ordinal = 2) List<String> page, @Local(argsOnly = true, ordinal = 0) LocalIntRef x,
            @Local(argsOnly = true, ordinal = 1) LocalIntRef y) {
        List<Hint> hints = InputHints.hovered();
        if (hints == null) return;
        // Use the current page's actual bounds, including NEI's custom lines and title margin.
        Dimension screen = GuiDraw.displaySize();
        int width = 0;
        int height = -2;
        for (int i = 0; i < page.size(); i++) {
            String text = page.get(i);
            GuiDraw.ITooltipLineHandler line = GuiDraw.getTipLine(text);
            if (line == null) {
                width = Math.max(width, font.getStringWidth(text));
                height += text.endsWith("§h") && i + 1 < page.size() ? 12 : 10;
            } else {
                Dimension size = line.getSize();
                width = Math.max(width, size.width);
                height += size.height;
            }
        }
        if (left + width + 8 > screen.width) left -= width + 24;
        Rectangle area = new Rectangle(Math.max(8, left), Math.max(8, Math.min(top, screen.height - height - 8)), width, height);
        InputHints.drawHeading(font, area, hints);
        x.set(area.x);
        y.set(area.y);
    }
}
