package cr.chromapie.neikit.preparation;

import java.awt.Rectangle;
import java.util.List;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumChatFormatting;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;

import com.cleanroommc.modularui.api.drawable.IKey;
import com.cleanroommc.modularui.api.drawable.ITextLine;
import com.cleanroommc.modularui.api.widget.IWidget;
import com.cleanroommc.modularui.drawable.GuiDraw;
import com.cleanroommc.modularui.drawable.text.RichText;
import com.cleanroommc.modularui.drawable.text.TextRenderer;
import com.cleanroommc.modularui.screen.RichTooltip;
import com.cleanroommc.modularui.screen.viewport.GuiContext;
import com.cleanroommc.modularui.screen.viewport.ModularGuiContext;
import com.cleanroommc.modularui.widgets.slot.ItemSlot;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import cr.chromapie.neikit.RecipeMachines;

@SideOnly(Side.CLIENT)
public final class PreparationMaterialTooltip extends RichTooltip {
    private static final String KEY = "neikit.preparation.";
    private static final int SCREEN_PADDING = 7;
    private static final int BOX_SPACING = 9;
    private static final int FRAME_PADDING = 4;
    private final RichTooltip heading = new RichTooltip();
    private final TextRenderer headingMeasure = new TextRenderer();
    private List<ITextLine> headingLines;
    private PreparationReadiness.Step step;
    private long missingMaterial;
    private long missingTotal;
    private Rectangle headingArea;

    PreparationMaterialTooltip(ItemSlot slot) {
        parent(slot);
        setAutoUpdate(true);
        tooltipBuilder(tooltip -> slot.buildTooltip(slot.getSlot().getStack(), tooltip));
    }

    void material(PreparationReadiness.Step step, long missing) {
        if (this.step == step && missingMaterial == missing && missingTotal == step.missingTotal) return;
        this.step = step;
        missingMaterial = missing;
        missingTotal = step.missingTotal;
        String handler = step.recipe.getHandlerName();
        heading.clearText();
        heading.addLine(status(missingMaterial));
        heading.addLine(IKey.lang(KEY + "materials", status(missingTotal)));
        heading.add(PreparationIcons.environment(handler)).space();
        heading.add(IKey.str(RecipeMachines.title(handler)).color(PreparationIcons.SKY_BLUE).shadow(false).asTextIcon());
        heading.addLine(IKey.lang(KEY + "recipe_material"));
        heading.add(IKey.lang(KEY + "used_for")).space().add(PreparationIcons.item(step.result, true));
    }

    private static IKey status(long missing) {
        if (missing == 0) return IKey.lang(KEY + "ready").style(EnumChatFormatting.GREEN);
        return IKey.lang(KEY + "missing", IKey.lang(KEY + "not_ready").style(EnumChatFormatting.YELLOW),
                IKey.str(Long.toString(missing)).style(EnumChatFormatting.YELLOW));
    }

    @Override
    public void draw(GuiContext context, ItemStack item) {
        headingArea = null;
        super.draw(context, item);
        if (headingArea != null) drawHeading(context, headingArea);
    }

    @Override
    public Rectangle determineTooltipArea(RichText text, GuiContext context, TextRenderer renderer,
            int width, int height, int mouseX, int mouseY) {
        Rectangle itemArea = super.determineTooltipArea(text, context, renderer, width, height, mouseX, mouseY);
        headingArea = placeHeading(context, itemArea, width);
        return itemArea;
    }

    public static void drawAboveChromaticTooltip(Rectangle bounds, Runnable drawItemTooltip) {
        GuiScreen gui = Minecraft.getMinecraft().currentScreen;
        if (!(gui instanceof PreparationScreen)) {
            drawItemTooltip.run();
            return;
        }
        ModularGuiContext context = ((PreparationScreen) gui).getScreen().getContext();
        IWidget hovered = context.getTopHovered();
        PreparationMaterialTooltip tooltip = hovered instanceof PreparationUi.TintedSlot && !context.hasDraggable()
                ? ((PreparationUi.TintedSlot) hovered).materialTooltip() : null;
        if (tooltip == null) {
            drawItemTooltip.run();
            return;
        }

        Rectangle itemArea = new Rectangle(bounds.x + FRAME_PADDING, bounds.y + FRAME_PADDING, bounds.width,
                bounds.height);
        Rectangle headingArea = tooltip.placeHeading(context, itemArea, context.getScreenArea().width);
        bounds.setLocation(itemArea.x - FRAME_PADDING, itemArea.y - FRAME_PADDING);
        drawItemTooltip.run();
        tooltip.drawHeading(context, headingArea);
    }

    private Rectangle placeHeading(GuiContext context, Rectangle itemArea, int width) {
        RichText headingText = (RichText) heading.getRichText();
        headingText.setupRenderer(headingMeasure, 0, 0, width - 2 * SCREEN_PADDING, -1, 0xFFFFFFFF, false);
        headingLines = headingText.compileAndDraw(headingMeasure, context, true);
        int headingWidth = (int) Math.ceil(headingMeasure.getLastTrimmedWidth());
        int headingHeight = (int) Math.ceil(headingMeasure.getLastTrimmedHeight());
        itemArea.x = Math.min(itemArea.x, width - SCREEN_PADDING - headingWidth);
        itemArea.y = Math.max(itemArea.y, SCREEN_PADDING + headingHeight + BOX_SPACING);
        return new Rectangle(itemArea.x, itemArea.y - BOX_SPACING - headingHeight, headingWidth, headingHeight);
    }

    private void drawHeading(GuiContext context, Rectangle area) {
        GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
        GL11.glPushMatrix();
        try {
            GL11.glTranslatef(0, 0, 300);
            GL11.glDisable(GL12.GL_RESCALE_NORMAL);
            RenderHelper.disableStandardItemLighting();
            GL11.glDisable(GL11.GL_DEPTH_TEST);
            GuiDraw.drawTooltipBackground(null, ((RichText) heading.getRichText()).getAsStrings(), area.x, area.y,
                    area.width, area.height, heading);
            GL11.glColor4f(1, 1, 1, 1);
            headingMeasure.setPos(area.x, area.y);
            headingMeasure.drawCompiled(context, headingLines);
        } finally {
            GL11.glPopMatrix();
            GL11.glPopAttrib();
        }
    }
}
