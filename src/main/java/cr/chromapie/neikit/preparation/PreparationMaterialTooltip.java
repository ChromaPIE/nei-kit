package cr.chromapie.neikit.preparation;

import java.awt.Rectangle;
import java.util.List;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumChatFormatting;
import net.minecraftforge.fluids.FluidStack;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;

import com.cleanroommc.modularui.api.drawable.IDrawable;
import com.cleanroommc.modularui.api.drawable.IKey;
import com.cleanroommc.modularui.api.drawable.ITextLine;
import com.cleanroommc.modularui.api.widget.IWidget;
import com.cleanroommc.modularui.drawable.GuiDraw;
import com.cleanroommc.modularui.drawable.text.RichText;
import com.cleanroommc.modularui.drawable.text.TextRenderer;
import com.cleanroommc.modularui.screen.RichTooltip;
import com.cleanroommc.modularui.screen.viewport.GuiContext;
import com.cleanroommc.modularui.screen.viewport.ModularGuiContext;
import com.cleanroommc.modularui.utils.Alignment;
import com.cleanroommc.modularui.widgets.slot.ItemSlot;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import cr.chromapie.neikit.InputAllocation.Hint;
import cr.chromapie.neikit.InputHints;
import cr.chromapie.neikit.RecipeMachines;
import cr.chromapie.neikit.preparation.PreparationReadiness.MaterialStatus;

@SideOnly(Side.CLIENT)
public final class PreparationMaterialTooltip extends RichTooltip {
    private static final String KEY = "neikit.preparation.";
    private static final int SKY_BLUE = 0xFF87CEEB;
    // The inline gap also gives text-only rows the same height as rows with icons.
    private static final IDrawable INLINE_GAP = IDrawable.EMPTY.asIcon().size(1, PreparationIcons.ICON_SIZE);
    private static final int SCREEN_PADDING = 7;
    private static final int BOX_SPACING = 9;
    private static final int FRAME_PADDING = 4;
    private static final PreparationMaterialTooltip INPUTS = new PreparationMaterialTooltip();
    private List<Hint> hints;
    private final RichTooltip heading = new RichTooltip();
    private final TextRenderer headingMeasure = new TextRenderer();
    private List<ITextLine> headingLines;
    private PreparationReadiness.Step step;
    private long missingMaterial;
    private PreparationLayout.Cell material;
    private MaterialStatus materialStatus;
    private Rectangle headingArea;

    private PreparationMaterialTooltip() {}

    PreparationMaterialTooltip(ItemSlot slot) {
        parent(slot);
        setAutoUpdate(true);
        tooltipBuilder(tooltip -> {
            FluidStack fluid = material == null ? null : material.fluid;
            if (fluid == null) slot.buildTooltip(slot.getSlot().getStack(), tooltip);
            else tooltip.addFromFluid(fluid).newLine().addLine(fluidAmount(fluid.amount));
        });
    }

    void material(PreparationReadiness.Step step, PreparationLayout.Cell cell) {
        long missing = step == null ? 0 : step.missing(cell.variant);
        MaterialStatus status = step == null ? null : step.materialStatus(cell.variant);
        if (this.step == step && missingMaterial == missing && materialStatus == status && material == cell) return;
        this.step = step;
        missingMaterial = missing;
        material = cell;
        materialStatus = status;
        heading.clearText();
        if (step == null) return;
        String handler = step.recipe.getHandlerName();
        heading.add(ingredientStatus(missing, cell.fluidUse > 0)).addLine(INLINE_GAP);
        heading.add(producerStatus(status)).addLine(INLINE_GAP);
        heading.add(PreparationIcons.environment(handler)).add(INLINE_GAP).add(skyBlueName(RecipeMachines.title(handler)));
        heading.addLine(IKey.lang(KEY + "recipe_material"));
        product(step.result, EnumChatFormatting.getTextWithoutFormattingCodes(step.result.getDisplayName()));
        if (cell.required > 0) heading.newLine().add(IKey.lang(KEY + "shared", cell.required, cell.available));
        if (cell.fluid == null && cell.fluidUse > 0) {
            heading.newLine().add(IKey.lang(KEY + "fluid_use", fluidAmount(cell.fluidUse))).add(INLINE_GAP);
        }
    }

    private static IKey fluidAmount(long amount) {
        return IKey.str(amount + " mB").style(EnumChatFormatting.AQUA);
    }

    private void product(ItemStack stack, String name) {
        heading.add(IKey.lang(KEY + "used_for")).add(INLINE_GAP).add(PreparationIcons.item(stack)).add(INLINE_GAP);
        heading.add(skyBlueName(name));
    }

    private static PreparationMaterialTooltip inputs(List<Hint> hints) {
        if (hints == null) return null;
        if (INPUTS.hints != hints) {
            INPUTS.hints = hints;
            INPUTS.heading.clearText();
            for (int i = 0; i < hints.size(); i++) {
                if (i > 0) INPUTS.heading.newLine();
                Hint hint = hints.get(i);
                INPUTS.heading.add(IKey.lang("neikit.machine.load", hint.quantity()).color(hint.color)
                        .shadow(false).alignment(Alignment.TopLeft).asTextIcon());
                if (hint.fluidIcon != null) INPUTS.heading.add(INLINE_GAP).add(PreparationIcons.item(hint.fluidIcon));
                INPUTS.heading.addLine(INLINE_GAP);
                INPUTS.product(hint.product, hint.name);
                if (!hint.circuits.isEmpty()) {
                    INPUTS.heading.newLine().add(IKey.lang("neikit.machine.circuit"));
                    for (ItemStack circuit : hint.circuits) INPUTS.heading.add(INLINE_GAP).add(PreparationIcons.item(circuit));
                }
            }
        }
        return INPUTS;
    }

    public static void drawInputs(GuiContext context, Rectangle itemArea, List<Hint> hints) {
        PreparationMaterialTooltip tooltip = inputs(hints);
        tooltip.drawHeading(context, tooltip.placeHeading(context, itemArea, context.getScreenArea().width));
    }

    private static IKey ingredientStatus(long missing, boolean fluid) {
        if (missing == 0) return readiness(true);
        IKey count = IKey.str(fluid ? missing + "mB" : Long.toString(missing)).style(EnumChatFormatting.YELLOW);
        return IKey.lang(KEY + (fluid ? "missing_fluid" : "missing"), readiness(false), count);
    }

    private static IKey producerStatus(MaterialStatus status) {
        if (status == MaterialStatus.BASE) {
            return IKey.lang(KEY + "base_material").style(EnumChatFormatting.WHITE, EnumChatFormatting.BOLD);
        }
        return IKey.lang(KEY + "materials", readiness(status == MaterialStatus.READY));
    }

    private static IKey readiness(boolean ready) {
        return ready ? IKey.lang(KEY + "ready").style(EnumChatFormatting.GREEN)
                : IKey.lang(KEY + "not_ready").style(EnumChatFormatting.YELLOW);
    }

    private static IDrawable skyBlueName(String text) {
        // ComposedLine already centers the text icon against the surrounding text.
        return IKey.str(text).color(SKY_BLUE).shadow(false).alignment(Alignment.TopLeft).asTextIcon();
    }

    @Override
    public void draw(GuiContext context, ItemStack item) {
        headingArea = null;
        // ModularUI and Chromatic Tooltips render native fluids through the fluid tooltip builder.
        super.draw(context, material != null && material.fluid != null ? null : item);
        drawHeading(context, headingArea);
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
        PreparationMaterialTooltip tooltip;
        GuiContext context;
        if (gui instanceof PreparationScreen) {
            ModularGuiContext modular = ((PreparationScreen) gui).getScreen().getContext();
            context = modular;
            IWidget hovered = modular.getTopHovered();
            tooltip = hovered instanceof PreparationUi.TintedSlot && !modular.hasDraggable()
                    ? ((PreparationUi.TintedSlot) hovered).materialTooltip() : null;
        } else {
            tooltip = inputs(InputHints.hovered());
            context = tooltip == null ? null : GuiContext.getDefault();
        }
        if (tooltip == null) {
            drawItemTooltip.run();
            return;
        }

        Rectangle itemArea = new Rectangle(bounds.x + FRAME_PADDING, bounds.y + FRAME_PADDING, bounds.width,
                bounds.height);
        Rectangle headingArea = tooltip.placeHeading(context, itemArea, context.getScreenArea().width);
        if (headingArea != null) {
            bounds.setLocation(itemArea.x - FRAME_PADDING, itemArea.y - FRAME_PADDING);
            tooltip.headingArea = null;
        }
        drawItemTooltip.run();
        tooltip.drawHeading(context, headingArea);
    }

    private Rectangle placeHeading(GuiContext context, Rectangle itemArea, int width) {
        if (heading.isEmpty()) return null;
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
        if (area == null) return;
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
