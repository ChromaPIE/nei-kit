package cr.chromapie.neikit;

import java.awt.Rectangle;
import java.util.List;

import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.resources.I18n;
import net.minecraft.item.ItemStack;

import org.lwjgl.opengl.GL11;

import codechicken.nei.guihook.GuiContainerManager;
import codechicken.nei.util.ReadableNumberConverter;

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

    private HudOverlay() {}

    static Rectangle draw(FontRenderer font, ScaledResolution resolution, Plan plan) {
        int width = Math.min(Settings.maxWidth, resolution.getScaledWidth());
        int screenHeight = resolution.getScaledHeight();
        int lineHeight = font.FONT_HEIGHT + 3;
        int headerHeight = lineHeight + 2 * PAD;
        int footerHeight = plan.blocked.isEmpty() ? 0 : lineHeight;
        int height = headerHeight + footerHeight;
        int rows = 0;
        int limit = Math.min(plan.steps.size(), Settings.maxRows);
        while (rows < limit) {
            int nextHeight = rowHeight(font, plan.steps.get(rows));
            if (height + nextHeight > screenHeight) {
                break;
            }
            height += nextHeight;
            rows++;
        }
        boolean overflow = rows < plan.steps.size();
        if (overflow) {
            height += lineHeight;
            while (rows > 0 && height > screenHeight) {
                height -= rowHeight(font, plan.steps.get(--rows));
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
                Plan.Step step = plan.steps.get(i);
                int rowHeight = rowHeight(font, step);
                drawStep(font, step, x, rowY, width, rowHeight, plan.workbenchReady);
                rowY += rowHeight;
            }
            if (overflow) {
                text(font, I18n.format("neikit.hud.more", plan.steps.size() - rows), x + PAD, rowY + 1,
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
        return step.circuits.isEmpty() ? font.FONT_HEIGHT : font.FONT_HEIGHT + 1 + HandlerLabel.circuitLineHeight(font);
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
        if (!step.circuits.isEmpty()) {
            int labelWidth = x + width - PAD - itemX;
            new HandlerLabel(font, step, labelWidth).draw(font, itemX, textY + font.FONT_HEIGHT + 1, MUTED);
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

    static final class HandlerLabel {
        private static final int ICON_GAP = 2;
        private static final int ICON_PITCH = OverlayItems.SIZE + ICON_GAP;

        private final String title;
        private final int titleWidth;
        private final List<ItemStack> circuits;
        private final int circuitCount;
        final int width;
        final int height;

        HandlerLabel(FontRenderer font, Plan.Step step, int maxWidth) {
            circuits = step.circuits;
            circuitCount = Math.min(circuits.size(), Math.max(0, (maxWidth + ICON_GAP) / ICON_PITCH));
            int circuitWidth = circuitCount * ICON_PITCH;
            title = fit(font, step.handler, maxWidth - circuitWidth);
            titleWidth = font.getStringWidth(title);
            width = titleWidth + circuitWidth - (titleWidth == 0 && circuitCount > 0 ? ICON_GAP : 0);
            height = circuitCount == 0 ? font.FONT_HEIGHT : circuitLineHeight(font);
        }

        static int circuitLineHeight(FontRenderer font) {
            return Math.max(font.FONT_HEIGHT, OverlayItems.SIZE);
        }

        void draw(FontRenderer font, int left, int top, int color) {
            font.drawStringWithShadow(title, left, top + (height - font.FONT_HEIGHT) / 2, color);
            int iconX = titleWidth == 0 ? left : left + titleWidth + ICON_GAP;
            int iconY = top + (height - OverlayItems.SIZE) / 2;
            for (int i = 0; i < circuitCount; i++) {
                OverlayItems.draw(iconX + i * ICON_PITCH, iconY, circuits.get(i), false, "");
            }
        }
    }
}
