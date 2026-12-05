package cr.chromapie.neikit;

import java.awt.Rectangle;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.renderer.GLAllocation;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.resources.I18n;
import net.minecraft.entity.Entity;
import net.minecraft.item.ItemStack;
import net.minecraft.util.AxisAlignedBB;

import org.lwjgl.opengl.GL11;
import org.lwjgl.util.vector.Matrix4f;
import org.lwjgl.util.vector.Vector4f;

import codechicken.nei.guihook.GuiContainerManager;
import codechicken.nei.util.ReadableNumberConverter;

final class MachineOverlay {
    private static final int PAD = 4;
    private static final int ICON = OverlayItems.SIZE;
    private static final int LABEL_Y = 20;
    private static final int GAP = 3;
    private static final int BACKGROUND = 0xDC141C29;
    private static final int TEXT = 0xE6EEF8;
    private static final Comparator<Projected> NEAREST_FIRST = Comparator.comparingDouble(marker -> marker.depth);

    private final FloatBuffer matrixBuffer = GLAllocation.createDirectFloatBuffer(16);
    private final Matrix4f view = new Matrix4f();
    private final Matrix4f projection = new Matrix4f();
    private final Matrix4f combined = new Matrix4f();
    private final Vector4f point = new Vector4f();
    private final Vector4f clip = new Vector4f();
    private final List<Projected> projectionPool = new ArrayList<>();
    private final List<Projected> visible = new ArrayList<>();
    private final List<Projected> panels = new ArrayList<>();
    private final Map<Plan.Step, Row> rows = new IdentityHashMap<>();
    private final Map<List<Plan.Step>, PanelContent> content = new IdentityHashMap<>();
    private Plan layoutPlan;
    private FontRenderer layoutFont;
    private int layoutWidth;
    private int layoutHeight;
    private float layoutScale;
    private final AxisAlignedBB outlineBox = AxisAlignedBB.getBoundingBox(0, 0, 0, 0, 0, 0);

    void project(Minecraft mc, List<MachineTracker.Marker> markers, float partialTicks, boolean workbenchReady) {
        clearFrame();
        Entity camera = mc.renderViewEntity;
        if (markers.isEmpty() || camera == null) {
            return;
        }
        matrixBuffer.clear();
        GL11.glGetFloat(GL11.GL_MODELVIEW_MATRIX, matrixBuffer);
        view.load(matrixBuffer);
        matrixBuffer.clear();
        GL11.glGetFloat(GL11.GL_PROJECTION_MATRIX, matrixBuffer);
        projection.load(matrixBuffer);
        Matrix4f.mul(projection, view, combined);

        double cameraX = interpolate(camera.lastTickPosX, camera.posX, partialTicks);
        double cameraY = interpolate(camera.lastTickPosY, camera.posY, partialTicks);
        double cameraZ = interpolate(camera.lastTickPosZ, camera.posZ, partialTicks);
        Entity player = mc.thePlayer;
        double playerX = camera == player ? cameraX : interpolate(player.lastTickPosX, player.posX, partialTicks);
        double playerY = camera == player ? cameraY : interpolate(player.lastTickPosY, player.posY, partialTicks);
        double playerZ = camera == player ? cameraZ : interpolate(player.lastTickPosZ, player.posZ, partialTicks);
        double rangeSquared = Settings.machineRadius * Settings.machineRadius;

        if (Settings.machineOutline) {
            renderOutlines(markers, playerX, playerY, playerZ, cameraX, cameraY, cameraZ, rangeSquared, workbenchReady);
        }
        for (MachineTracker.Marker marker : markers) {
            double dx = marker.x - playerX;
            double dy = marker.y - playerY;
            double dz = marker.z - playerZ;
            if (dx * dx + dy * dy + dz * dz > rangeSquared) {
                continue;
            }
            point.set((float) (marker.x - cameraX), (float) (marker.y + 0.58 - cameraY), (float) (marker.z - cameraZ), 1.0F);
            Matrix4f.transform(combined, point, clip);
            if (clip.w > 0.0F && Math.abs(clip.x) <= clip.w && Math.abs(clip.y) <= clip.w && Math.abs(clip.z) <= clip.w) {
                int index = visible.size();
                if (index == projectionPool.size()) {
                    projectionPool.add(new Projected());
                }
                Projected projected = projectionPool.get(index);
                projected.marker = marker;
                projected.x = (clip.x / clip.w + 1.0F) * 0.5F;
                projected.y = (1.0F - clip.y / clip.w) * 0.5F;
                projected.depth = clip.w;
                visible.add(projected);
            }
        }
    }

    private void renderOutlines(List<MachineTracker.Marker> markers, double playerX, double playerY, double playerZ,
            double cameraX, double cameraY, double cameraZ, double rangeSquared, boolean workbenchReady) {
        GL11.glPushAttrib(GL11.GL_ENABLE_BIT | GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT
                | GL11.GL_LINE_BIT | GL11.GL_CURRENT_BIT | GL11.GL_TEXTURE_BIT);
        try {
            GL11.glDisable(GL11.GL_DEPTH_TEST);
            GL11.glDepthMask(false);
            GL11.glDisable(GL11.GL_ALPHA_TEST);
            GL11.glDisable(GL11.GL_FOG);
            GL11.glDisable(GL11.GL_LIGHTING);
            GL11.glDisable(GL11.GL_TEXTURE_2D);
            GL11.glEnable(GL11.GL_BLEND);
            OpenGlHelper.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);
            GL11.glLineWidth(2.0F);
            for (MachineTracker.Marker marker : markers) {
                double dx = marker.x - playerX;
                double dy = marker.y - playerY;
                double dz = marker.z - playerZ;
                if (dx * dx + dy * dy + dz * dz > rangeSquared) {
                    continue;
                }
                int color = HudOverlay.color(marker.steps.get(0), workbenchReady);
                GL11.glColor4f(((color >> 16) & 255) / 255F, ((color >> 8) & 255) / 255F, (color & 255) / 255F, 0.9F);
                double x = marker.pos.chunkPosX - cameraX;
                double y = marker.pos.chunkPosY - cameraY;
                double z = marker.pos.chunkPosZ - cameraZ;
                outlineBox.setBounds(x - 0.002, y - 0.002, z - 0.002, x + 1.002, y + 1.002, z + 1.002);
                RenderGlobal.drawOutlinedBoundingBox(outlineBox, -1);
            }
        } finally {
            GL11.glPopAttrib();
        }
    }

    void invalidateLayout() {
        layoutPlan = null;
        rows.clear();
        content.clear();
    }

    void draw(Minecraft mc, Plan plan, Rectangle hud) {
        if (visible.isEmpty()) {
            return;
        }
        try {
            if (mc.currentScreen != null || mc.gameSettings.hideGUI) {
                return;
            }
            FontRenderer font = mc.fontRenderer;
            ScaledResolution resolution = new ScaledResolution(mc, mc.displayWidth, mc.displayHeight);
            float scale = Settings.machineScale;
            int unscaledWidth = (int) (resolution.getScaledWidth_double() / scale);
            int unscaledHeight = (int) (resolution.getScaledHeight_double() / scale);
            if (layoutPlan != plan || layoutFont != font || layoutWidth != unscaledWidth
                    || layoutHeight != unscaledHeight || layoutScale != scale) {
                invalidateLayout();
                layoutPlan = plan;
                layoutFont = font;
                layoutWidth = unscaledWidth;
                layoutHeight = unscaledHeight;
                layoutScale = scale;
            }
            float screenWidth = (float) resolution.getScaledWidth_double();
            float screenHeight = (float) resolution.getScaledHeight_double();
            visible.sort(NEAREST_FIRST);
            for (Projected projected : visible) {
                PanelContent label = content.computeIfAbsent(projected.marker.steps, steps -> layoutContent(font, steps));
                if (label != null) {
                    projected.label = label;
                    projected.scale = scale;
                    projected.anchorX = projected.x * screenWidth;
                    projected.anchorY = projected.y * screenHeight;
                    if (place(projected, screenWidth, screenHeight, hud)) {
                        panels.add(projected);
                    }
                }
            }
            if (!panels.isEmpty()) {
                render(font, screenWidth, screenHeight, hud);
            }
        } finally {
            clearFrame();
        }
    }

    private void clearFrame() {
        for (int i = 0; i < visible.size(); i++) {
            Projected projected = visible.get(i);
            projected.marker = null;
            projected.label = null;
        }
        visible.clear();
        panels.clear();
    }

    private PanelContent layoutContent(FontRenderer font, List<Plan.Step> steps) {
        int space = layoutHeight - 4 - 2 * PAD;
        int lineHeight = font.FONT_HEIGHT + 2;
        int rowsHeight = 0;
        int width = 0;
        List<Row> panelRows = new ArrayList<>();
        for (int i = 0; i < steps.size(); i++) {
            Row row = rows.computeIfAbsent(steps.get(i), step -> new Row(font, step,
                    Math.min(152, layoutWidth - 2 * PAD - 2), layoutPlan.workbenchReady));
            int footer = i + 1 < steps.size() ? lineHeight : 0;
            if (rowsHeight + row.height + footer > space) {
                break;
            }
            panelRows.add(row);
            rowsHeight += row.height;
            width = Math.max(width, row.width);
        }
        if (panelRows.isEmpty()) {
            return null;
        }
        int remaining = steps.size() - panelRows.size();
        String more = remaining == 0 ? "" : I18n.format("neikit.hud.more", remaining);
        int moreWidth = font.getStringWidth(more);
        return new PanelContent(panelRows, more, moreWidth, Math.max(width, moreWidth) + 2 * PAD,
                rowsHeight + (remaining == 0 ? 0 : lineHeight) + 2 * PAD);
    }

    private boolean place(Projected panel, float screenWidth, float screenHeight, Rectangle hud) {
        float width = panel.width();
        float height = panel.height();
        float maxX = screenWidth - width - 1;
        panel.left = Math.max(1, Math.min(panel.anchorX - width * 0.5F, maxX));
        float limit = screenHeight - height - 1;
        float above = panel.anchorY - height - GAP;
        float below = panel.anchorY + GAP;
        float y = findSpace(panel, above, -1, limit, hud);
        if (y < 0) {
            y = findSpace(panel, below, 1, limit, hud);
        }
        if (y >= 0) {
            panel.top = y;
            return true;
        }
        panel.top = Math.max(1, Math.min(above >= 1 ? above : below, limit));
        if (outsideHud(panel, panel.top, -1, hud) == panel.top) {
            return true;
        }
        // Keep the crafting tracker readable when the available vertical space is too short.
        if (hud == null) {
            return false;
        }
        float left = hud.x - width - GAP;
        float right = hud.x + hud.width + GAP;
        if (left >= 1 && (right > maxX || panel.anchorX < hud.getCenterX())) {
            panel.left = left;
        } else if (right <= maxX) {
            panel.left = right;
        } else {
            return false;
        }
        return true;
    }

    private float findSpace(Projected target, float start, int direction, float limit, Rectangle hud) {
        float x = target.left;
        float width = target.width();
        float height = target.height();
        start = outsideHud(target, start, direction, hud);
        float y = start;
        while (y >= 1 && y <= limit && Math.abs(y - start) <= target.label.rows.get(0).height * layoutScale) {
            float next = y;
            for (Projected panel : panels) {
                float before = panel.top - height - GAP;
                float after = panel.top + panel.height() + GAP;
                if (x < panel.left + panel.width() + GAP && x + width + GAP > panel.left
                        && y > before && y < after) {
                    next = direction < 0 ? Math.min(next, before) : Math.max(next, after);
                }
            }
            if (next == y) {
                return y;
            }
            y = outsideHud(target, next, direction, hud);
        }
        return -1;
    }

    private static float outsideHud(Projected panel, float y, int direction, Rectangle hud) {
        if (hud != null && panel.left < hud.x + hud.width + GAP && panel.left + panel.width() + GAP > hud.x) {
            float above = hud.y - panel.height() - GAP;
            float below = hud.y + hud.height + GAP;
            if (y > above && y < below) {
                return direction < 0 ? above : below;
            }
        }
        return y;
    }

    private void render(FontRenderer font, float width, float height, Rectangle hud) {
        GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
        GL11.glMatrixMode(GL11.GL_PROJECTION);
        GL11.glPushMatrix();
        GL11.glLoadIdentity();
        GL11.glOrtho(0, width, height, 0, 1000, 3000);
        GL11.glMatrixMode(GL11.GL_MODELVIEW);
        GL11.glPushMatrix();
        GL11.glLoadIdentity();
        GL11.glTranslatef(0, 0, -2000);
        try {
            OverlayItems.prepare();
            GuiContainerManager.enable2DRender();
            GL11.glDisable(GL11.GL_FOG);
            GL11.glDepthMask(false);
            drawAnchors(hud);
            for (int i = panels.size() - 1; i >= 0; i--) {
                drawPanel(font, panels.get(i));
            }
        } finally {
            GL11.glPopMatrix();
            GL11.glMatrixMode(GL11.GL_PROJECTION);
            GL11.glPopMatrix();
            GL11.glPopAttrib();
        }
    }

    private void drawAnchors(Rectangle hud) {
        GL11.glEnable(GL11.GL_BLEND);
        GL11.glDisable(GL11.GL_TEXTURE_2D);
        OpenGlHelper.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);
        Tessellator tessellator = Tessellator.instance;
        tessellator.startDrawingQuads();
        for (int i = panels.size() - 1; i >= 0; i--) {
            Projected panel = panels.get(i);
            float x = panel.anchorX;
            float y = panel.anchorY;
            float edge = y < panel.top ? panel.top : panel.top + panel.height();
            if (hud != null && x + 2 > hud.x && x - 1 < hud.x + hud.width) {
                if (y + 1 > hud.y && y - 1 < hud.y + hud.height) {
                    continue;
                }
                edge = y < hud.y ? Math.min(edge, hud.y) : Math.max(edge, hud.y + hud.height);
            }
            int color = panel.label.rows.get(0).color;
            tessellator.setColorRGBA_I(color, 0x90);
            quad(tessellator, x, Math.min(edge, y), x + 1, Math.max(edge, y));
            tessellator.setColorRGBA_I(color, 0xFF);
            quad(tessellator, x - 1, y - 1, x + 2, y + 1);
        }
        tessellator.draw();
        GL11.glEnable(GL11.GL_TEXTURE_2D);
    }

    private static void quad(Tessellator tessellator, float left, float top, float right, float bottom) {
        tessellator.addVertex(right, top, 0);
        tessellator.addVertex(left, top, 0);
        tessellator.addVertex(left, bottom, 0);
        tessellator.addVertex(right, bottom, 0);
    }

    private void drawPanel(FontRenderer font, Projected panel) {
        PanelContent label = panel.label;
        GL11.glPushMatrix();
        // The item renderer takes integer coordinates. Move the complete panel in the modelview matrix.
        GL11.glTranslatef(panel.left, panel.top, 0);
        GL11.glScalef(panel.scale, panel.scale, 1);
        try {
            Gui.drawRect(0, 0, label.width, label.height, BACKGROUND);
            int lineY = PAD;
            int center = label.width / 2;
            for (Row row : label.rows) {
                int left = center - row.iconLineWidth / 2;
                OverlayItems.draw(left + row.iconArea - ICON, lineY, row.icon, false, row.quantity);
                font.drawStringWithShadow(row.count, left + row.iconArea, lineY + (ICON - font.FONT_HEIGHT) / 2, TEXT);
                row.handler.draw(font, center - row.handler.width / 2, lineY + LABEL_Y, row.color);
                lineY += row.height;
            }
            if (!label.more.isEmpty()) {
                font.drawStringWithShadow(label.more, center - label.moreWidth / 2, lineY, TEXT);
            }
        } finally {
            GL11.glPopMatrix();
        }
    }

    private static double interpolate(double from, double to, float partial) {
        return from + (to - from) * partial;
    }

    private static String number(long value) {
        return value < 10000 ? Long.toString(value) : ReadableNumberConverter.INSTANCE.toWideReadableForm(value);
    }

    private static final class Row {
        final ItemStack icon;
        final String quantity;
        final String count;
        final HudOverlay.HandlerLabel handler;
        final int color;
        final int iconArea;
        final int iconLineWidth;
        final int height;
        final int width;

        Row(FontRenderer font, Plan.Step step, int maxWidth, boolean workbenchReady) {
            Plan.Product product = step.items.get(0);
            icon = product.icon;
            quantity = (product.approximate ? "≈" : "") + number(product.amount) + (product.fluid ? " L" : "");
            count = " - " + number(step.crafts);
            handler = new HudOverlay.HandlerLabel(font, step, maxWidth);
            color = HudOverlay.color(step, workbenchReady);
            iconArea = Math.max(ICON + 1, font.getStringWidth(quantity) + 1);
            iconLineWidth = iconArea + font.getStringWidth(count);
            height = LABEL_Y + handler.height + 3;
            width = Math.max(iconLineWidth, handler.width);
        }
    }

    private static final class PanelContent {
        final List<Row> rows;
        final String more;
        final int moreWidth;
        final int width, height;

        PanelContent(List<Row> rows, String more, int moreWidth, int width, int height) {
            this.rows = rows;
            this.more = more;
            this.moreWidth = moreWidth;
            this.width = width;
            this.height = height;
        }
    }

    private static final class Projected {
        MachineTracker.Marker marker;
        PanelContent label;
        float x, y, depth;
        float anchorX, anchorY;
        float left, top, scale;

        float width() {
            return label.width * scale;
        }

        float height() {
            return label.height * scale;
        }
    }
}
