package cr.chromapie.neikit.mixin;

import java.awt.Color;

import net.minecraft.util.EnumChatFormatting;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import codechicken.lib.gui.GuiDraw;
import codechicken.nei.BookmarkPanel;
import codechicken.nei.ItemPanels;
import codechicken.nei.Label;
import cr.chromapie.neikit.CraftingHighlight;

@Mixin(value = Label.class, remap = false)
abstract class BookmarkPageLabelMixin {
    @WrapOperation(method = "draw", at = @At(value = "INVOKE", target =
            "Lcodechicken/lib/gui/GuiDraw;drawStringC(Ljava/lang/String;III)V"))
    private void neikit$drawDefaultChain(String text, int x, int y, int color, Operation<Void> original) {
        // NEI marks the default crafting chain with the brackets around the page count.
        if (text != null && text.startsWith("\u00a72[") && text.endsWith("\u00a72]\u00a7r")) {
            BookmarkPanel panel = ItemPanels.bookmarkPanel;
            if ((Object) this == panel.pageLabel) {
                Color tint = CraftingHighlight.pageBracketColor(panel.getGrid(), color);
                if (tint != null) {
                    String label = EnumChatFormatting.getTextWithoutFormattingCodes(text);
                    int left = x - GuiDraw.getStringWidth(label) / 2;
                    GuiDraw.drawString("[", left, y, tint.getRGB());
                    GuiDraw.drawString(label.substring(1, label.length() - 1), left + GuiDraw.getStringWidth("["), y, color);
                    GuiDraw.drawString("]", left + GuiDraw.getStringWidth(label.substring(0, label.length() - 1)), y,
                            tint.getRGB());
                    return;
                }
            }
        }
        original.call(text, x, y, color);
    }
}
