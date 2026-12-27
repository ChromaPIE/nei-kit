package cr.chromapie.neikit;

import java.awt.Dimension;
import java.awt.Rectangle;

import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.resources.I18n;

import org.lwjgl.opengl.GL11;

import codechicken.nei.guihook.GuiContainerManager;
import codechicken.nei.recipe.RecipeTooltipLineHandler;
import codechicken.nei.recipe.StackInfo;
import codechicken.nei.util.ReadableNumberConverter;
import net.minecraft.item.ItemStack;

final class HudOverlay {
    private static final int PAD = 5;
    private static final int ROW_HEIGHT = 19;
    private static final int TEXT = 0xE6EEF8;
    private static final int MUTED = 0xA7B9CF;
    private static final int GATHER = 0xFFA5AB;
    private static final int READY = 0x87EAC0;
    private static final int STAGED = 0xC6A3FF;
    private static final int WAITING = 0xF8D484;
    private static final int WORKBENCH = 0x8FC5FF;

    private static RecipeTooltipLineHandler preview;

    private HudOverlay() {}

    private static Dimension previewSize(Plan plan, int width) {
        if (plan.focusedStep() == null) {
            preview = null;
            return new Dimension();
        }
        if (preview == null || !plan.preview.equals(preview.getRecipeId())) {
            preview = new RecipeTooltipLineHandler(plan.preview);
        }
        Dimension size = preview.getSize();
        if (size.width > 0 && size.height > 0) return size;
        // Some handlers expose only bookmark ingredients, without a drawable NEI recipe.
        int columns = Math.max(1, width / OverlayItems.PITCH);
        int rows = (plan.preview.getIngredients().size() + columns - 1) / columns;
        return new Dimension(width, rows * OverlayItems.PITCH);
    }

    private static void drawPreview(Plan plan, int x, int y, int width, Dimension size, float scale) {
        if (preview.getSize().width <= 0 || preview.getSize().height <= 0) {
            int columns = Math.max(1, width / OverlayItems.PITCH);
            int index = 0;
            for (ItemStack input : plan.preview.getIngredients()) {
                long count = StackInfo.getAmount(input);
                String label = count > 1 ? ReadableNumberConverter.INSTANCE.toWideReadableForm(count) : "";
                OverlayItems.draw(x + index % columns * OverlayItems.PITCH, y + index / columns * OverlayItems.PITCH,
                        input, true, label);
                index++;
            }
            return;
        }
        GL11.glPushMatrix();
        try {
            GL11.glTranslatef(x + (width - size.width * scale) / 2, y, 0);
            GL11.glScalef(scale, scale, 1);
            preview.draw(0, 0);
        } finally {
            GL11.glPopMatrix();
        }
        GuiContainerManager.enable2DRender();
    }

    static Rectangle draw(FontRenderer font, ScaledResolution resolution, Plan plan) {
        int width = Math.min(Settings.maxWidth, resolution.getScaledWidth());
        int screenHeight = resolution.getScaledHeight();
        int lineHeight = font.FONT_HEIGHT + 3;
        int headerHeight = lineHeight + 2 * PAD;
        int footerHeight = plan.blocked.isEmpty() ? 0 : lineHeight;
        int height = headerHeight + footerHeight;
        int contentWidth = width - 2 * PAD;
        Dimension size = previewSize(plan, contentWidth);
        int available = plan.displaySteps.isEmpty() ? 0
                : screenHeight - height - lineHeight - rowHeight(font, plan.displaySteps.get(0)) - PAD;
        float scale = size.height == 0 ? 0 : Math.max(0, Math.min(1F,
                Math.min((float) contentWidth / size.width, (float) available / size.height)));
        int previewHeight = scale > 0 ? (int) Math.ceil(size.height * scale) + PAD : 0;
        height += previewHeight;
        int rows = 0;
        int limit = Math.min(plan.displaySteps.size(), Settings.maxRows);
        while (rows < limit) {
            int nextHeight = rowHeight(font, plan.displaySteps.get(rows));
            if (height + nextHeight > screenHeight) {
                break;
            }
            height += nextHeight;
            rows++;
        }
        boolean overflow = rows < plan.displaySteps.size();
        if (overflow) {
            height += lineHeight;
            while (rows > 0 && height > screenHeight) {
                height -= rowHeight(font, plan.displaySteps.get(--rows));
            }
        }
        int xInset = Math.min(Settings.offsetX, resolution.getScaledWidth() - width);
        int yInset = Math.min(Settings.offsetY, Math.max(0, screenHeight - height));
        int x = Settings.corner.right() ? resolution.getScaledWidth() - width - xInset : xInset;
        int y = Settings.corner.bottom() ? screenHeight - height - yInset : yInset;

        GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
        try {
            if (rows > 0) {
                OverlayItems.prepare();
            }
            GuiContainerManager.enable2DRender();
            Gui.drawRect(x, y, x + width, y + height, 0xE8161D2A);
            Gui.drawRect(x, y, x + width, y + 1, 0xFF7397BC);
            String heading = I18n.format("neikit.hud.title");
            text(font, heading, x + PAD, y + PAD, width - 2 * PAD, TEXT);
            int rowY = y + headerHeight - PAD;
            for (int i = 0; i < rows; i++) {
                Plan.Step step = plan.displaySteps.get(i);
                int rowHeight = rowHeight(font, step);
                drawStep(font, step, x, rowY, width, rowHeight, plan.workbenchReady);
                rowY += rowHeight;
                if (i == 0 && previewHeight > 0) {
                    drawPreview(plan, x + PAD, rowY, contentWidth, size, scale);
                    rowY += previewHeight;
                }
            }
            if (overflow) {
                text(font, I18n.format("neikit.hud.more", plan.displaySteps.size() - rows), x + PAD, rowY + 1,
                        width - 2 * PAD, MUTED);
                rowY += lineHeight;
            }
            if (!plan.blocked.isEmpty()) {
                text(font, I18n.format("neikit.hud.blocked", plan.blocked.size()), x + PAD, rowY + 1,
                        width - 2 * PAD, WAITING);
            }
        } finally {
            GL11.glPopAttrib();
        }
        return new Rectangle(x, y, width, height);
    }

    private static int rowHeight(FontRenderer font, Plan.Step step) {
        return Math.max(ROW_HEIGHT, textHeight(font, step) + 4);
    }

    private static int textHeight(FontRenderer font, Plan.Step step) {
        return step.inputIcons().isEmpty() ? font.FONT_HEIGHT : font.FONT_HEIGHT + 1 + Math.max(font.FONT_HEIGHT, OverlayItems.SIZE);
    }

    private static void drawStep(FontRenderer font, Plan.Step step, int x, int y, int width, int rowHeight,
            boolean workbenchReady) {
        Plan.Product item = step.items.get(0);
        boolean gather = step.status == Plan.Status.GATHER;
        int color = color(step, workbenchReady);
        OverlayItems.draw(x + PAD, y + (rowHeight - OverlayItems.SIZE) / 2, item.icon, true, "");
        long count = gather ? item.amount : step.crafts;
        String prefix = gather ? "" : "×";
        String suffix = gather && item.fluid ? " L" : "";
        String quantity = prefix + count + suffix;
        if (font.getStringWidth(quantity) > width - 2 * PAD - 25) {
            quantity = prefix + ReadableNumberConverter.INSTANCE.toWideReadableForm(count) + suffix;
        }
        int quantityX = x + width - PAD - font.getStringWidth(quantity);
        int textY = y + (rowHeight - textHeight(font, step)) / 2;
        int itemX = x + PAD + 20;
        String name = step.items.size() == 1 ? item.name : item.name + " +" + (step.items.size() - 1);
        text(font, name, itemX, textY, quantityX - itemX - PAD, color);
        font.drawStringWithShadow(quantity, quantityX, textY, TEXT);
        if (!step.inputIcons().isEmpty()) {
            int labelWidth = x + width - PAD - itemX;
            drawHandler(font, step, itemX, textY + font.FONT_HEIGHT + 1, labelWidth);
        }
    }

    static int color(Plan.Step step, boolean workbenchReady) {
        if (workbenchReady && step.status == Plan.Status.READY) {
            return WORKBENCH;
        }
        return color(step.status);
    }

    static int color(Plan.Status status) {
        switch (status) {
            case GATHER: return GATHER;
            case READY: return READY;
            case STAGED: return STAGED;
            default: return WAITING;
        }
    }

    private static void text(FontRenderer font, String value, int x, int y, int width, int color) {
        if (width > 0) {
            font.drawStringWithShadow(fit(font, value, width), x, y, color);
        }
    }

    static String fit(FontRenderer font, String value, int width) {
        if (font.getStringWidth(value) <= width) {
            return value;
        }
        int textWidth = width - font.getStringWidth("…");
        return textWidth >= 0 ? font.trimStringToWidth(value, textWidth) + "…" : "";
    }

    private static void drawHandler(FontRenderer font, Plan.Step step, int left, int top, int width) {
        int count = Math.min(step.inputIcons().size(), (width + OverlayItems.GAP) / OverlayItems.PITCH);
        String title = fit(font, step.handler, width - count * OverlayItems.PITCH);
        int height = Math.max(font.FONT_HEIGHT, OverlayItems.SIZE);
        font.drawStringWithShadow(title, left, top + (height - font.FONT_HEIGHT) / 2, MUTED);
        int iconX = title.isEmpty() ? left : left + font.getStringWidth(title) + OverlayItems.GAP;
        OverlayItems.drawInputs(step, count, iconX, top + (height - OverlayItems.SIZE) / 2);
    }
}
