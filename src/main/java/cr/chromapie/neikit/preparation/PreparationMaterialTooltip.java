package cr.chromapie.neikit.preparation;

import java.awt.Rectangle;

import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumChatFormatting;

import com.cleanroommc.modularui.api.drawable.IKey;
import com.cleanroommc.modularui.drawable.ItemDrawable;
import com.cleanroommc.modularui.drawable.text.RichText;
import com.cleanroommc.modularui.drawable.text.TextRenderer;
import com.cleanroommc.modularui.screen.RichTooltip;
import com.cleanroommc.modularui.screen.viewport.GuiContext;
import com.cleanroommc.modularui.widgets.slot.ItemSlot;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

@SideOnly(Side.CLIENT)
final class PreparationMaterialTooltip extends RichTooltip {
    private static final int SCREEN_PADDING = 7;
    private static final int BOX_SPACING = 9;
    private final RichTooltip heading = new RichTooltip();
    private final TextRenderer headingMeasure = new TextRenderer();
    private ItemStack result;
    private Rectangle itemArea;
    private int headingY;

    PreparationMaterialTooltip(ItemSlot slot) {
        parent(slot);
        setAutoUpdate(true);
        tooltipBuilder(tooltip -> slot.buildTooltip(slot.getSlot().getStack(), tooltip));
    }

    void result(ItemStack result) {
        if (this.result == result) return;
        this.result = result;
        heading.clearText();
        heading.add(new ItemDrawable(StockMoves.copyWithCount(result, 1)).asIcon().size(12).marginRight(3));
        heading.add(IKey.lang("neikit.preparation.material_for",
                EnumChatFormatting.getTextWithoutFormattingCodes(result.getDisplayName())));
    }

    @Override
    public void draw(GuiContext context, ItemStack item) {
        itemArea = null;
        super.draw(context, item);
        if (itemArea != null) heading.pos(itemArea.x, headingY).draw(context);
    }

    @Override
    public Rectangle determineTooltipArea(RichText text, GuiContext context, TextRenderer renderer,
            int width, int height, int mouseX, int mouseY) {
        itemArea = super.determineTooltipArea(text, context, renderer, width, height, mouseX, mouseY);
        RichText headingText = (RichText) heading.getRichText();
        headingText.setupRenderer(headingMeasure, 0, 0, width - 2 * SCREEN_PADDING, -1, 0xFFFFFFFF, false);
        headingText.compileAndDraw(headingMeasure, context, true);
        int headingWidth = (int) Math.ceil(headingMeasure.getLastTrimmedWidth());
        int headingHeight = (int) Math.ceil(headingMeasure.getLastTrimmedHeight());
        itemArea.x = Math.min(itemArea.x, width - SCREEN_PADDING - headingWidth);
        itemArea.y = Math.max(itemArea.y, SCREEN_PADDING + headingHeight + BOX_SPACING);
        headingY = itemArea.y - BOX_SPACING - headingHeight;
        return itemArea;
    }
}
