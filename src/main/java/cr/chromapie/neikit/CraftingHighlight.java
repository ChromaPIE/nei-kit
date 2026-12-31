package cr.chromapie.neikit;

import java.awt.Color;
import java.lang.ref.WeakReference;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.Tessellator;

import org.lwjgl.opengl.GL11;

import codechicken.nei.ItemPanels;
import codechicken.nei.NEIClientUtils;
import codechicken.nei.bookmark.BookmarkGrid;
import codechicken.nei.bookmark.BookmarkGroup;
import codechicken.nei.bookmark.BookmarkItem;
import codechicken.nei.recipe.AutoCraftingManager;
import codechicken.nei.recipe.RecipeHandlerRef;
import codechicken.nei.recipe.Recipe.RecipeId;
import codechicken.nei.recipe.chain.RecipeChainMath;
import cr.chromapie.neikit.preparation.Preparation;
import cr.chromapie.neikit.preparation.PreparationClient;

public final class CraftingHighlight {
    private static final Color TEAL = new Color(0x17DFBE);
    private static final Color GOLD = new Color(0xFFCA50);
    private static final long FOCUS_PERIOD = 3600;
    private static WeakReference<BookmarkGroup> running;
    private static volatile RecipeHandlerRef executing;
    private static RecipeHandlerRef selected;

    private CraftingHighlight() {}

    public static void track(RecipeChainMath math) {
        running = null;
        executing = null;
        if (math == null) return;
        if (Preparation.enabled) PreparationClient.resetBatches();
        for (BookmarkItem item : math.recipeResults) {
            if (item.groupId >= BookmarkGrid.DEFAULT_GROUP_ID) {
                running = new WeakReference<>(ItemPanels.bookmarkPanel.getGrid().getGroup(item.groupId));
                return;
            }
        }
    }

    public static void select(RecipeHandlerRef recipe) {
        selected = recipe;
    }

    public static void executing(RecipeHandlerRef recipe) {
        executing = recipe;
    }

    static RecipeHandlerRef preferred() {
        RecipeHandlerRef task = executing;
        if (task != null && AutoCraftingManager.processing()) return task;
        return selected;
    }

    static RecipeId recipeId(RecipeHandlerRef ref) {
        return ref == null ? null : RecipeId.of(ref.handler, ref.recipeIndex);
    }

    public static boolean active(BookmarkGroup group) {
        return running != null && group != null && group == running.get() && AutoCraftingManager.processing();
    }

    public static Color focusColor(Color original) {
        return focusColor(original, Minecraft.getSystemTime());
    }

    public static Color pageBracketColor(BookmarkGrid grid, int labelColor) {
        if (grid == null) return null;
        int groupId = BookmarkGrid.DEFAULT_GROUP_ID;
        if (active(grid.getGroup(groupId))) return TEAL;
        return ClientTracker.isFocusedTree(grid, groupId) ? focusColor(new Color(labelColor, true)) : null;
    }

    static Color focusColor(Color original, long time) {
        double phase = (double) (time % FOCUS_PERIOD) / FOCUS_PERIOD;
        double brightness = 0.88 - 0.12 * Math.cos(phase * 2 * Math.PI);
        return new Color((int) Math.round(GOLD.getRed() * brightness),
                (int) Math.round(GOLD.getGreen() * brightness), (int) Math.round(GOLD.getBlue() * brightness),
                original.getAlpha());
    }

    public static void draw(double x, double y, double width, double height) {
        if (width > 1) {
            NEIClientUtils.drawRect(x, y, width, height, TEAL);
            return;
        }
        double phase = Minecraft.getSystemTime() % 1900L / 1900.0;
        double head = (height - 1) * (0.5 - 0.5 * Math.cos(phase * 2 * Math.PI));
        double radius = Math.max(3, Math.min(26, height * 0.32));
        GL11.glPushAttrib(GL11.GL_ENABLE_BIT | GL11.GL_CURRENT_BIT);
        try {
            GL11.glDisable(GL11.GL_TEXTURE_2D);
            GL11.glDisable(GL11.GL_LIGHTING);
            Tessellator tess = Tessellator.instance;
            tess.startDrawingQuads();
            for (int i = 0; i < height; i++) {
                double glow = Math.max(0, 1 - Math.abs(i - head) / radius);
                glow *= glow * (3 - 2 * glow);
                tess.setColorOpaque(23 + (int) (207 * glow), 223 + (int) (32 * glow), 190 + (int) (58 * glow));
                tess.addVertex(x, y + i + 1, 0);
                tess.addVertex(x + width, y + i + 1, 0);
                tess.addVertex(x + width, y + i, 0);
                tess.addVertex(x, y + i, 0);
            }
            tess.draw();
        } finally {
            GL11.glPopAttrib();
        }
    }
}
