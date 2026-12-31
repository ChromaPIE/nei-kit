package cr.chromapie.neikit;

import java.awt.Rectangle;
import java.awt.geom.Path2D;
import java.awt.geom.PathIterator;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.renderer.GLAllocation;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.resources.I18n;
import net.minecraft.entity.Entity;
import net.minecraft.item.ItemStack;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.world.ChunkPosition;
import net.minecraft.world.World;

import org.lwjgl.opengl.GL11;
import org.lwjgl.util.vector.Matrix4f;
import org.lwjgl.util.vector.Vector4f;

import codechicken.nei.guihook.GuiContainerManager;
import codechicken.nei.util.ReadableNumberConverter;

final class MachineOverlay {
    private static final int PAD = 4;
    private static final int ICON = OverlayItems.SIZE;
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
    private final MachineSilhouette silhouette = new MachineSilhouette();
    private final Map<MachineShape, CachedOutline> silhouettes = new WeakHashMap<>();
    private final float[] silhouetteMatrix = new float[16];
    private final double[] outlinePoint = new double[2];
    private double silhouetteCameraX, silhouetteCameraY, silhouetteCameraZ;
    private final List<Projected> projectionPool = new ArrayList<>();
    private final List<Projected> visible = new ArrayList<>();
    private final List<Projected> panels = new ArrayList<>();
    private final List<MachineTracker.Marker> inRange = new ArrayList<>();
    private final Map<MachineTracker.Marker, Boolean> inputFocus = new IdentityHashMap<>();
    private final Map<MachineTracker.Marker, Projected> visibleMachines = new IdentityHashMap<>();
    private final List<ProjectedInput> inputPool = new ArrayList<>();
    private final List<ProjectedInput> visibleInputs = new ArrayList<>();
    private final Map<Plan.Step, Row> rows = new IdentityHashMap<>();
    private final Map<List<Plan.Step>, PanelContent> content = new HashMap<>();
    private Plan layoutPlan;
    private FontRenderer layoutFont;
    private int layoutWidth;
    private int layoutHeight;
    private float layoutScale;

    void project(Minecraft mc, List<MachineTracker.Marker> markers, List<MachineTracker.InputMarker> inputs,
            float partialTicks, boolean workbenchReady) {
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
        ChunkPosition aimedBlock = inputs.isEmpty() ? null : aimedBlock(mc, partialTicks);

        for (MachineTracker.Marker marker : markers) {
            if (!marker.shape.inRange(playerX, playerY, playerZ, rangeSquared)) {
                continue;
            }
            inRange.add(marker);
            if (aimedBlock != null) {
                inputFocus.put(marker, marker.ownsInputBlock(aimedBlock));
            }
            double height = marker.shape.members.isEmpty() ? 0.58 : 0.0;
            if (projectPoint(marker.x - cameraX, marker.y + height - cameraY, marker.z - cameraZ)) {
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
                visibleMachines.put(marker, projected);
            }
        }
        if (aimedBlock != null) {
            projectInputs(inputs, playerX, playerY, playerZ, cameraX, cameraY, cameraZ, rangeSquared);
        }
        if (Settings.machineOutline && !inRange.isEmpty()) {
            renderOutlines(mc.theWorld, cameraX, cameraY, cameraZ, workbenchReady);
        }
    }

    private static ChunkPosition aimedBlock(Minecraft mc, float partialTicks) {
        MovingObjectPosition hit = mc.objectMouseOver;
        if ((hit == null || hit.typeOfHit == MovingObjectPosition.MovingObjectType.MISS)
                && Settings.machineRadius > mc.playerController.getBlockReachDistance()) {
            hit = mc.renderViewEntity.rayTrace(Settings.machineRadius, partialTicks);
        }
        return hit != null && hit.typeOfHit == MovingObjectPosition.MovingObjectType.BLOCK
                ? new ChunkPosition(hit.blockX, hit.blockY, hit.blockZ) : null;
    }

    private void projectInputs(List<MachineTracker.InputMarker> inputs, double playerX, double playerY, double playerZ,
            double cameraX, double cameraY, double cameraZ, double rangeSquared) {
        for (MachineTracker.InputMarker input : inputs) {
            int kinds = 0;
            int owners = 0;
            for (MachineTracker.Marker owner : input.owners) {
                Boolean focused = inputFocus.get(owner);
                if (focused != null) {
                    owners++;
                    if (focused) {
                        kinds |= owner.inputs.get(input.pos);
                    }
                }
            }
            if (kinds == 0) {
                continue;
            }
            ChunkPosition pos = input.pos;
            double x = pos.chunkPosX + 0.5, y = pos.chunkPosY + 0.5, z = pos.chunkPosZ + 0.5;
            double dx = x - playerX, dy = y - playerY, dz = z - playerZ;
            if (dx * dx + dy * dy + dz * dz > rangeSquared || !projectPoint(x - cameraX, y + 0.45 - cameraY, z - cameraZ)) {
                continue;
            }
            int index = visibleInputs.size();
            if (index == inputPool.size()) {
                inputPool.add(new ProjectedInput());
            }
            ProjectedInput projected = inputPool.get(index);
            projected.input = input;
            projected.kinds = kinds;
            projected.owners = owners;
            projected.x = (clip.x / clip.w + 1.0F) * 0.5F;
            projected.y = (1.0F - clip.y / clip.w) * 0.5F;
            visibleInputs.add(projected);
        }
    }

    private boolean projectPoint(double x, double y, double z) {
        point.set((float) x, (float) y, (float) z, 1.0F);
        Matrix4f.transform(combined, point, clip);
        return clip.w > 0.0F && Math.abs(clip.x) <= clip.w && Math.abs(clip.y) <= clip.w && Math.abs(clip.z) <= clip.w;
    }

    private void renderOutlines(World world, double cameraX, double cameraY, double cameraZ, boolean workbenchReady) {
        updateSilhouetteView(cameraX, cameraY, cameraZ);
        GL11.glPushAttrib(GL11.GL_ENABLE_BIT | GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT
                | GL11.GL_LINE_BIT | GL11.GL_CURRENT_BIT | GL11.GL_TEXTURE_BIT | GL11.GL_TRANSFORM_BIT);
        GL11.glMatrixMode(GL11.GL_PROJECTION);
        GL11.glPushMatrix();
        GL11.glLoadIdentity();
        GL11.glMatrixMode(GL11.GL_MODELVIEW);
        GL11.glPushMatrix();
        GL11.glLoadIdentity();
        try {
            GL11.glDisable(GL11.GL_DEPTH_TEST);
            GL11.glDepthMask(false);
            GL11.glDisable(GL11.GL_ALPHA_TEST);
            GL11.glDisable(GL11.GL_FOG);
            GL11.glDisable(GL11.GL_LIGHTING);
            OpenGlHelper.setActiveTexture(OpenGlHelper.lightmapTexUnit);
            GL11.glDisable(GL11.GL_TEXTURE_2D);
            OpenGlHelper.setActiveTexture(OpenGlHelper.defaultTexUnit);
            GL11.glDisable(GL11.GL_TEXTURE_2D);
            GL11.glEnable(GL11.GL_BLEND);
            OpenGlHelper.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);
            GL11.glLineWidth(2.0F);

            Tessellator tessellator = Tessellator.instance;
            tessellator.startDrawing(GL11.GL_LINES);
            for (MachineTracker.Marker marker : inRange) {
                Path2D.Double outline = outline(world, marker);
                if (outline != null) {
                    tessellator.setColorRGBA_I(statusColor(marker, 0, workbenchReady), 230);
                    drawSilhouette(tessellator, outline);
                }
            }
            tessellator.draw();
        } finally {
            GL11.glPopMatrix();
            GL11.glMatrixMode(GL11.GL_PROJECTION);
            GL11.glPopMatrix();
            GL11.glPopAttrib();
        }
    }

    private Path2D.Double outline(World world, MachineTracker.Marker marker) {
        AxisAlignedBB bounds = null;
        if (marker.shape.members.isEmpty()) {
            int x = marker.pos.chunkPosX, y = marker.pos.chunkPosY, z = marker.pos.chunkPosZ;
            Block block = world.getBlock(x, y, z);
            block.setBlockBoundsBasedOnState(world, x, y, z);
            bounds = block.getSelectedBoundingBoxFromPool(world, x, y, z);
            if (bounds == null) {
                return null;
            }
        }
        CachedOutline cached = silhouettes.get(marker.shape);
        if (cached == null || !cached.matches(bounds)) {
            Path2D.Double path = bounds == null
                    ? silhouette.outline(marker.shape, silhouetteMatrix, silhouetteCameraX, silhouetteCameraY, silhouetteCameraZ)
                    : silhouette.outline(bounds, silhouetteMatrix, silhouetteCameraX, silhouetteCameraY, silhouetteCameraZ);
            cached = new CachedOutline(path, bounds);
            silhouettes.put(marker.shape, cached);
        }
        return cached.path;
    }

    private void updateSilhouetteView(double cameraX, double cameraY, double cameraZ) {
        boolean changed = cameraX != silhouetteCameraX || cameraY != silhouetteCameraY || cameraZ != silhouetteCameraZ;
        silhouetteCameraX = cameraX;
        silhouetteCameraY = cameraY;
        silhouetteCameraZ = cameraZ;
        matrixBuffer.clear();
        combined.store(matrixBuffer);
        for (int i = 0; i < silhouetteMatrix.length; i++) {
            float element = matrixBuffer.get(i);
            changed |= element != silhouetteMatrix[i];
            silhouetteMatrix[i] = element;
        }
        if (changed) {
            silhouettes.clear();
        }
    }

    private void drawSilhouette(Tessellator tessellator, Path2D.Double outline) {
        double startX = 0, startY = 0, lastX = 0, lastY = 0;
        for (PathIterator it = outline.getPathIterator(null); !it.isDone(); it.next()) {
            int segment = it.currentSegment(outlinePoint);
            if (segment == PathIterator.SEG_MOVETO) {
                startX = lastX = outlinePoint[0];
                startY = lastY = outlinePoint[1];
            } else {
                double x = segment == PathIterator.SEG_CLOSE ? startX : outlinePoint[0];
                double y = segment == PathIterator.SEG_CLOSE ? startY : outlinePoint[1];
                if (lastX != x || lastY != y) {
                    tessellator.addVertex(lastX, lastY, 0);
                    tessellator.addVertex(x, y, 0);
                }
                lastX = x;
                lastY = y;
            }
        }
    }

    private static int statusColor(MachineTracker.Marker marker, int row, boolean workbenchReady) {
        Plan.Step step = marker.steps.get(row);
        Plan.Status status = marker.statuses.get(row);
        return status == step.status ? HudOverlay.color(step, workbenchReady) : HudOverlay.color(status);
    }

    void invalidateLayout() {
        layoutPlan = null;
        rows.clear();
        content.clear();
    }

    void draw(Minecraft mc, Plan plan, MachineProcessing processing) {
        try {
            boolean showHud = Settings.hudEnabled && (plan.state == Plan.State.ACTIVE || !processing.extraHudRows().isEmpty());
            if (mc.theWorld == null || mc.currentScreen != null || mc.gameSettings.hideGUI
                    || (!showHud && visible.isEmpty() && visibleInputs.isEmpty())) {
                return;
            }
            render(mc.fontRenderer, new ScaledResolution(mc, mc.displayWidth, mc.displayHeight), plan, processing, showHud);
        } finally {
            clearFrame();
        }
    }

    private void layoutPanels(FontRenderer font, float screenWidth, float screenHeight, Plan plan, Rectangle hud) {
        float scale = Settings.machineScale;
        int unscaledWidth = (int) (screenWidth / scale);
        int unscaledHeight = (int) (screenHeight / scale);
        if (layoutPlan != plan || layoutFont != font || layoutWidth != unscaledWidth
                || layoutHeight != unscaledHeight || layoutScale != scale) {
            invalidateLayout();
            layoutPlan = plan;
            layoutFont = font;
            layoutWidth = unscaledWidth;
            layoutHeight = unscaledHeight;
            layoutScale = scale;
        }
        visible.sort(NEAREST_FIRST);
        for (Projected projected : visible) {
            PanelContent label = content.computeIfAbsent(projected.marker.steps, steps -> layoutContent(font, steps));
            if (label != null) {
                projected.label = label;
                projected.panelWidth = label.width;
                projected.panelHeight = label.height;
                ChunkPosition pos = projected.marker.pos;
                projected.coordinates = Settings.machineCoordinates
                        ? HudOverlay.fit(font, pos.chunkPosX + "  " + pos.chunkPosY + "  " + pos.chunkPosZ,
                                unscaledWidth - 2 * PAD - 2) : "";
                if (!projected.coordinates.isEmpty()) {
                    projected.panelWidth = Math.max(label.width, font.getStringWidth(projected.coordinates) + 2 * PAD);
                    projected.panelHeight += font.FONT_HEIGHT + 2;
                }
                projected.scale = scale;
                projected.anchorX = projected.x * screenWidth;
                projected.anchorY = projected.y * screenHeight;
                if (place(projected, screenWidth, screenHeight, hud)) {
                    panels.add(projected);
                }
            }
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
        inRange.clear();
        inputFocus.clear();
        visibleMachines.clear();
        for (ProjectedInput input : visibleInputs) {
            input.input = null;
        }
        visibleInputs.clear();
    }

    private PanelContent layoutContent(FontRenderer font, List<Plan.Step> steps) {
        Map<String, List<Integer>> groups = new LinkedHashMap<>();
        for (int i = 0; i < steps.size(); i++) {
            groups.computeIfAbsent(steps.get(i).handlerId, id -> new ArrayList<>()).add(i);
        }

        int space = layoutHeight - 4 - 2 * PAD;
        int maxWidth = Math.min(152, layoutWidth - 2 * PAD - 2);
        int recipeHeight = recipeHeight(font);
        int labelHeight = font.FONT_HEIGHT + 2;
        if (Settings.machineCoordinates) space -= labelHeight;
        int height = 0;
        int width = 0;
        int shown = 0;
        List<CategoryRows> categories = new ArrayList<>();
        for (List<Integer> indices : groups.values()) {
            int visible = 0;
            for (int index : indices) {
                int overflowHeight = shown + 1 < steps.size() ? labelHeight : 0;
                int nextHeight = height + recipeHeight + (visible == 0 ? labelHeight : 0);
                if (nextHeight + overflowHeight > space) {
                    break;
                }
                Row row = rows.computeIfAbsent(steps.get(index), step -> new Row(font, step, maxWidth));
                width = Math.max(width, row.width);
                height = nextHeight;
                visible++;
                shown++;
            }
            if (visible > 0) {
                String title = HudOverlay.fit(font, steps.get(indices.get(0)).handler, maxWidth);
                int titleWidth = font.getStringWidth(title);
                categories.add(new CategoryRows(indices.subList(0, visible), title, titleWidth));
                width = Math.max(width, titleWidth);
            }
            if (visible < indices.size()) {
                break;
            }
        }
        if (shown == 0) {
            return null;
        }
        int remaining = steps.size() - shown;
        String more = remaining == 0 ? "" : I18n.format("neikit.hud.more", remaining);
        int moreWidth = font.getStringWidth(more);
        return new PanelContent(categories, more, moreWidth, Math.max(width, moreWidth) + 2 * PAD,
                height + (remaining == 0 ? 0 : labelHeight) + 2 * PAD);
    }

    private static int recipeHeight(FontRenderer font) {
        return Math.max(ICON, font.FONT_HEIGHT) + 3;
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
        while (y >= 1 && y <= limit && Math.abs(y - start) <= recipeHeight(layoutFont) * layoutScale) {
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

    private void render(FontRenderer font, ScaledResolution resolution, Plan plan, MachineProcessing processing, boolean showHud) {
        float width = (float) resolution.getScaledWidth_double();
        float height = (float) resolution.getScaledHeight_double();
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
            GL11.glDisable(GL11.GL_FOG);
            GL11.glDepthMask(false);
            Rectangle hud = showHud ? HudOverlay.draw(font, resolution, plan, processing) : null;
            if (visible.isEmpty() && visibleInputs.isEmpty()) {
                return;
            }
            layoutPanels(font, width, height, plan, hud);
            OverlayItems.prepare();
            GuiContainerManager.enable2DRender();
            boolean workbenchReady = plan.workbenchReady;
            drawInputs(font, width, height, hud, workbenchReady);
            drawAnchors(hud, workbenchReady);
            long now = System.nanoTime();
            for (int i = panels.size() - 1; i >= 0; i--) {
                drawPanel(font, panels.get(i), workbenchReady, processing, now);
            }
        } finally {
            GL11.glPopMatrix();
            GL11.glMatrixMode(GL11.GL_PROJECTION);
            GL11.glPopMatrix();
            GL11.glPopAttrib();
        }
    }

    private void drawAnchors(Rectangle hud, boolean workbenchReady) {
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
            int color = statusColor(panel.marker, 0, workbenchReady);
            tessellator.setColorRGBA_I(color, 0x90);
            quad(tessellator, x, Math.min(edge, y), x + 1, Math.max(edge, y));
            tessellator.setColorRGBA_I(color, 0xFF);
            quad(tessellator, x - 1, y - 1, x + 2, y + 1);
        }
        tessellator.draw();
        GL11.glEnable(GL11.GL_TEXTURE_2D);
    }

    private void drawInputs(FontRenderer font, float screenWidth, float screenHeight, Rectangle hud, boolean workbenchReady) {
        if (visibleInputs.isEmpty()) {
            return;
        }
        float scale = layoutScale;
        for (ProjectedInput input : visibleInputs) {
            input.label = I18n.format("neikit.machine.input." + input.input.labelKey(input.kinds));
            if (input.owners > 1) {
                input.label = I18n.format("neikit.machine.input.shared", input.label, input.owners);
            }
            input.x *= screenWidth;
            input.y *= screenHeight;
            input.width = (font.getStringWidth(input.label) + 2 * PAD) * scale;
            input.height = (font.FONT_HEIGHT + 4) * scale;
            input.placed = placeInput(input, screenWidth, screenHeight, hud);
        }
        GL11.glDisable(GL11.GL_TEXTURE_2D);
        GL11.glEnable(GL11.GL_BLEND);
        OpenGlHelper.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);
        Tessellator tessellator = Tessellator.instance;
        tessellator.startDrawing(GL11.GL_LINES);
        for (ProjectedInput input : visibleInputs) {
            if (hud != null && hud.contains(input.x, input.y)) {
                continue;
            }
            for (MachineTracker.Marker owner : input.input.owners) {
                if (!Boolean.TRUE.equals(inputFocus.get(owner))) {
                    continue;
                }
                Projected machine = visibleMachines.get(owner);
                if (machine != null) {
                    float x = machine.x * screenWidth;
                    float y = machine.y * screenHeight;
                    if (hud == null || !hud.intersectsLine(input.x, input.y, x, y)) {
                        tessellator.setColorRGBA_I(statusColor(owner, 0, workbenchReady), 105);
                        tessellator.addVertex(input.x, input.y, 0);
                        tessellator.addVertex(x, y, 0);
                    }
                }
            }
        }
        tessellator.draw();
        GL11.glEnable(GL11.GL_TEXTURE_2D);
        for (ProjectedInput input : visibleInputs) {
            if (hud == null || !hud.contains(input.x, input.y)) {
                int color = TEXT;
                for (MachineTracker.Marker owner : input.input.owners) {
                    if (Boolean.TRUE.equals(inputFocus.get(owner))) {
                        color = statusColor(owner, 0, workbenchReady);
                        break;
                    }
                }
                int x = Math.round(input.x), y = Math.round(input.y);
                Gui.drawRect(x - 2, y - 2, x + 3, y + 3, 0xFF000000 | color);
            }
            if (input.placed) {
                GL11.glPushMatrix();
                GL11.glTranslatef(input.left, input.top, 0);
                GL11.glScalef(scale, scale, 1);
                try {
                    Gui.drawRect(0, 0, Math.round(input.width / scale), font.FONT_HEIGHT + 4, BACKGROUND);
                    font.drawStringWithShadow(input.label, PAD, 2, TEXT);
                } finally {
                    GL11.glPopMatrix();
                }
            }
        }
    }

    private boolean placeInput(ProjectedInput input, float screenWidth, float screenHeight, Rectangle hud) {
        input.left = Math.max(1, Math.min(input.x - input.width / 2, screenWidth - input.width - 1));
        for (int offset = 0; offset < 3; offset++) {
            float gap = GAP + 2 + offset * (input.height + GAP);
            if (tryInput(input, input.y + gap, screenHeight, hud)
                    || tryInput(input, input.y - input.height - gap, screenHeight, hud)) {
                return true;
            }
        }
        return false;
    }

    private boolean tryInput(ProjectedInput input, float y, float limit, Rectangle hud) {
        if (y < 1 || y + input.height > limit - 1
                || (hud != null && hud.intersects(input.left, y, input.width, input.height))) {
            return false;
        }
        for (Projected panel : panels) {
            if (overlaps(input, y, panel.left, panel.top, panel.width(), panel.height())) {
                return false;
            }
        }
        for (ProjectedInput other : visibleInputs) {
            if (other == input) {
                break;
            }
            if (other.placed && overlaps(input, y, other.left, other.top, other.width, other.height)) {
                return false;
            }
        }
        input.top = y;
        return true;
    }

    private static boolean overlaps(ProjectedInput input, float y, float left, float top, float width, float height) {
        return input.left < left + width + GAP && input.left + input.width + GAP > left
                && y < top + height + GAP && y + input.height + GAP > top;
    }

    private static void quad(Tessellator tessellator, float left, float top, float right, float bottom) {
        tessellator.addVertex(right, top, 0);
        tessellator.addVertex(left, top, 0);
        tessellator.addVertex(left, bottom, 0);
        tessellator.addVertex(right, bottom, 0);
    }

    private void drawPanel(FontRenderer font, Projected panel, boolean workbenchReady, MachineProcessing processing, long now) {
        PanelContent label = panel.label;
        GL11.glPushMatrix();
        // The item renderer takes integer coordinates. Move the complete panel in the modelview matrix.
        GL11.glTranslatef(panel.left, panel.top, 0);
        GL11.glScalef(panel.scale, panel.scale, 1);
        try {
            Gui.drawRect(0, 0, panel.panelWidth, panel.panelHeight, BACKGROUND);
            int lineY = PAD;
            int center = panel.panelWidth / 2;
            int recipeHeight = recipeHeight(font);
            int rowContentHeight = recipeHeight - 3;
            for (CategoryRows category : label.categories) {
                for (int index : category.indices) {
                    Plan.Step step = panel.marker.steps.get(index);
                    RecipeProgress progress = processing.machineRow(panel.marker.pos, step.recipe);
                    if (progress != null) progress.draw(0, lineY, panel.panelWidth, recipeHeight, now);
                    Row row = rows.get(step);
                    int left = center - row.width / 2;
                    int iconY = lineY + (rowContentHeight - ICON) / 2;
                    int countX = left + row.iconArea;
                    int textY = lineY + (rowContentHeight - font.FONT_HEIGHT) / 2;
                    OverlayItems.draw(countX - ICON, iconY, row.icon, false, row.quantity);
                    font.drawStringWithShadow(row.count, countX, textY, statusColor(panel.marker, index, workbenchReady));
                    OverlayItems.drawInputs(step, row.inputCount, countX + row.countWidth + OverlayItems.GAP, iconY);
                    lineY += recipeHeight;
                }
                font.drawStringWithShadow(category.title, center - category.width / 2, lineY, TEXT);
                lineY += font.FONT_HEIGHT + 2;
            }
            if (!label.more.isEmpty()) {
                font.drawStringWithShadow(label.more, center - label.moreWidth / 2, lineY, TEXT);
                lineY += font.FONT_HEIGHT + 2;
            }
            if (!panel.coordinates.isEmpty()) {
                font.drawStringWithShadow(panel.coordinates, center - font.getStringWidth(panel.coordinates) / 2, lineY, TEXT);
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

    private static final class CachedOutline {
        final Path2D.Double path;
        private final AxisAlignedBB bounds;

        CachedOutline(Path2D.Double path, AxisAlignedBB bounds) {
            this.path = path;
            this.bounds = bounds == null ? null : bounds.copy();
        }

        boolean matches(AxisAlignedBB selected) {
            if (bounds == null || selected == null) {
                return bounds == selected;
            }
            return bounds.minX == selected.minX && bounds.minY == selected.minY && bounds.minZ == selected.minZ
                    && bounds.maxX == selected.maxX && bounds.maxY == selected.maxY && bounds.maxZ == selected.maxZ;
        }
    }

    private static final class Row {
        final ItemStack icon;
        final String quantity;
        final String count;
        final int iconArea;
        final int countWidth;
        final int inputCount;
        final int width;

        Row(FontRenderer font, Plan.Step step, int maxWidth) {
            Plan.Product product = step.items.get(0);
            icon = product.icon;
            quantity = (product.approximate ? "≈" : "") + number(product.amount) + (product.fluid ? " L" : "");
            count = " - " + number(step.crafts);
            iconArea = Math.max(ICON + 1, font.getStringWidth(quantity) + 1);
            countWidth = font.getStringWidth(count);
            int recipeWidth = iconArea + countWidth;
            inputCount = Math.min(step.inputIcons().size(), Math.max(0, (maxWidth - recipeWidth) / OverlayItems.PITCH));
            width = recipeWidth + inputCount * OverlayItems.PITCH;
        }
    }

    private static final class CategoryRows {
        final List<Integer> indices;
        final String title;
        final int width;

        CategoryRows(List<Integer> indices, String title, int width) {
            this.indices = indices;
            this.title = title;
            this.width = width;
        }
    }

    private static final class PanelContent {
        final List<CategoryRows> categories;
        final String more;
        final int moreWidth;
        final int width, height;

        PanelContent(List<CategoryRows> categories, String more, int moreWidth, int width, int height) {
            this.categories = categories;
            this.more = more;
            this.moreWidth = moreWidth;
            this.width = width;
            this.height = height;
        }
    }

    private static final class Projected {
        MachineTracker.Marker marker;
        PanelContent label;
        String coordinates;
        int panelWidth, panelHeight;
        float x, y, depth;
        float anchorX, anchorY;
        float left, top, scale;

        float width() {
            return panelWidth * scale;
        }

        float height() {
            return panelHeight * scale;
        }
    }

    private static final class ProjectedInput {
        MachineTracker.InputMarker input;
        String label;
        int kinds, owners;
        float x, y;
        float left, top, width, height;
        boolean placed;
    }
}
