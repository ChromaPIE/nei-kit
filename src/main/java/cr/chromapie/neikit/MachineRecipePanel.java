package cr.chromapie.neikit;

import java.awt.Rectangle;

import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.client.gui.inventory.GuiInventory;
import net.minecraft.item.ItemStack;

import org.lwjgl.opengl.GL11;

import codechicken.lib.vec.Rectangle4i;
import codechicken.nei.ItemsGrid;
import codechicken.nei.LayoutManager;
import codechicken.nei.NEIClientConfig;
import codechicken.nei.Widget;
import codechicken.nei.recipe.Recipe.RecipeId;
import codechicken.nei.recipe.RecipeHandlerRef;
import codechicken.nei.recipe.widget.RecipeWidget;
import codechicken.nei.scroll.GuiHelper;

/** Shares NEI's left column with the interactive bookmark panel. */
public final class MachineRecipePanel extends Widget {
    private static MachineRecipePanel active;
    private static Rectangle area;
    private static final int FOOTER = 44;
    private final RecipeId id;
    private final RecipeHandlerRef ref;
    private final RecipeWidget recipe;
    private float scale;

    private MachineRecipePanel(RecipeId id, RecipeHandlerRef ref) {
        this.id = id;
        this.ref = ref;
        recipe = new RecipeWidget(ref);
        recipe.showAsWidget(true);
        recipe.setLocation(0, 0);
        recipe.update(); // Recompute height after enabling widget mode for handlers with vertical overflow.
    }

    private static boolean prepare(Plan plan) {
        if (plan == null) {
            active = null;
            return false;
        }
        if (active == null || !plan.preview.equals(active.id)) {
            RecipeHandlerRef ref = RecipeHandlerRef.of(plan.preview);
            if (ref == null) {
                active = null;
                return false;
            }
            active = new MachineRecipePanel(plan.preview, ref);
        }
        return active.recipe.w > 0 && active.recipe.h > 0;
    }

    public static Rectangle4i reserveSpace(GuiContainer gui, Rectangle4i bounds) {
        area = null;
        if (!prepare(InputHints.preview(gui))) return bounds;
        Rectangle bookmarks = new Rectangle(bounds.x, bounds.y, bounds.w, bounds.h);
        if (NEIClientConfig.isBookmarkPanelHidden()) {
            bookmarks.height -= FOOTER;
            area = bookmarks;
            return bounds;
        }
        // Machine windows vary in width. Stay within NEI's measured bounds there.
        int right = gui instanceof GuiInventory ? (gui.width - 176) / 2 - 2 : bounds.x + bounds.w;
        area = reserve(bookmarks, right, ItemsGrid.SLOT_SIZE, active.recipe.w, active.recipe.h);
        if (area == null) return bounds;
        return new Rectangle4i(bookmarks.x, bookmarks.y, bookmarks.width, bookmarks.height);
    }

    static Rectangle reserve(Rectangle bookmarks, int right, int slot, int width, int height) {
        int gap = 4;
        int free = right - bookmarks.x - bookmarks.width - gap;
        int usableHeight = bookmarks.height - FOOTER;
        if (slot <= 0 || usableHeight < slot || bookmarks.width < slot || width <= 0 || height <= 0) return null;
        // Keep the configured bookmark width when the right margin already fits the recipe.
        int columns = Math.max(0, (width - free + slot - 1) / slot);
        if (columns == 0 || bookmarks.width - columns * slot >= 6 * slot + 7) {
            bookmarks.width -= columns * slot;
            return new Rectangle(bookmarks.x + bookmarks.width + gap, bookmarks.y,
                    free + columns * slot, usableHeight);
        }
        // Narrow screens keep every bookmark column. NEI repaginates above the preview.
        int space = Math.min(usableHeight / 2, (int) Math.ceil(height * Math.min(1D, (double) bookmarks.width / width)));
        if (space < slot || usableHeight - space - gap < 4 * slot) return null;
        bookmarks.height = usableHeight - space - gap;
        return new Rectangle(bookmarks.x, bookmarks.y + bookmarks.height + gap, bookmarks.width, space);
    }

    public static void install(GuiContainer gui) {
        Plan plan = InputHints.preview(gui);
        if (area == null || active == null || plan == null || !active.id.equals(plan.preview)
                || !active.fit(area.x, area.y, area.width, area.height)) return;
        active.z = LayoutManager.bookmarkPanel.z;
        LayoutManager.addWidget(active);
    }

    private boolean fit(int left, int top, int width, int height) {
        if (width <= 0 || height <= 0 || recipe.w <= 0 || recipe.h <= 0) return false;
        scale = Math.min(1F, Math.min((float) width / recipe.w, (float) height / recipe.h));
        w = (int) Math.ceil(recipe.w * scale);
        h = (int) Math.ceil(recipe.h * scale);
        x = left + (width - w) / 2;
        y = top + (height - h) / 2;
        return true;
    }

    @Override
    public void update() {
        ref.handler.onUpdate();
        recipe.update();
    }

    static int local(int coordinate, int origin, float scale) {
        return (int) Math.floor((coordinate - origin) / scale);
    }

    @Override
    public ItemStack getStackMouseOver(int mouseX, int mouseY) {
        return contains(mouseX, mouseY)
                ? recipe.getStackMouseOver(local(mouseX, x, scale), local(mouseY, y, scale)) : null;
    }

    @Override
    public void draw(int mouseX, int mouseY) {
        GL11.glPushMatrix();
        GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
        try {
            Gui.drawRect(x, y, x + w, y + h, 0xFFCCCCCC);
            GL11.glTranslatef(x, y, 0);
            GL11.glScalef(scale, scale, 1);
            GuiHelper.useScissor(0, 0, recipe.w, recipe.h,
                    () -> recipe.draw(local(mouseX, x, scale), local(mouseY, y, scale)));
        } finally {
            GL11.glPopAttrib();
            GL11.glPopMatrix();
        }
    }
}
