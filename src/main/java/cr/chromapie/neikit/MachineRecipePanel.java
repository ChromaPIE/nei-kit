package cr.chromapie.neikit;

import java.awt.Rectangle;
import java.util.List;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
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
import codechicken.nei.api.GuiInfo;
import codechicken.nei.recipe.Recipe.RecipeId;
import codechicken.nei.recipe.RecipeHandlerRef;
import codechicken.nei.recipe.widget.RecipeWidget;
import codechicken.nei.scroll.GuiHelper;

/** Shares NEI's left column with the interactive bookmark panel. */
public final class MachineRecipePanel extends Widget {
    static final int BACKGROUND_LAYER = Integer.MIN_VALUE;
    static final int HEADER = 14;
    private static final int FOOTER = 44;
    private static MachineRecipePanel active;
    private static RecipeId unresolved;
    private static long retryAt;
    private static GuiContainer reservedScreen;
    private final RecipeId id;
    private final RecipeHandlerRef ref;
    private final RecipeWidget recipe;
    private final String title;
    private float scale;

    private MachineRecipePanel(RecipeId id, RecipeHandlerRef ref) {
        z = BACKGROUND_LAYER;
        this.id = id;
        this.ref = ref;
        title = ref.handler.getRecipeName();
        recipe = new RecipeWidget(ref);
        recipe.showAsWidget(true);
        recipe.setLocation(0, 0);
        recipe.update(); // Recompute height after enabling widget mode for handlers with vertical overflow.
    }

    private static boolean prepare(Plan plan) {
        if (plan == null) {
            invalidate();
            return false;
        }
        if (active == null || !plan.preview.equals(active.id)) {
            long now = Minecraft.getSystemTime();
            if (plan.preview.equals(unresolved) && now < retryAt) return false;
            RecipeHandlerRef ref = RecipeHandlerRef.of(plan.preview);
            if (ref == null) {
                active = null;
                unresolved = plan.preview;
                retryAt = now + 1000;
                return false;
            }
            unresolved = null;
            active = new MachineRecipePanel(plan.preview, ref);
        }
        return active.recipe.w > 0 && active.recipe.h > 0;
    }

    static void invalidate() {
        active = null;
        unresolved = null;
        reservedScreen = null;
    }

    public static Rectangle4i reserveSpace(GuiContainer gui, Rectangle4i bounds) {
        reservedScreen = null;
        if (!prepare(InputHints.preview(gui))) return bounds;
        Rectangle bookmarks = new Rectangle(bounds.x, bounds.y, bounds.w, bounds.h);
        Rectangle area;
        if (NEIClientConfig.isBookmarkPanelHidden()) {
            area = new Rectangle(bounds.x, bounds.y, bounds.w, bounds.h - FOOTER);
        } else {
            int right = gui instanceof GuiInventory ? (gui.width - 176) / 2 - 2 : bounds.x + bounds.w;
            area = reserve(bookmarks, right, ItemsGrid.SLOT_SIZE, active.recipe.w, active.recipe.h);
        }
        if (area == null || !active.fit(area) || GuiInfo.hideItemPanelSlot(gui, active.bounds())) return bounds;
        reservedScreen = gui;
        return new Rectangle4i(bookmarks.x, bookmarks.y, bookmarks.width, bookmarks.height);
    }

    static Rectangle reserve(Rectangle bookmarks, int right, int slot, int width, int height) {
        int gap = 4;
        int free = right - bookmarks.x - bookmarks.width - gap;
        int usableHeight = bookmarks.height - FOOTER;
        if (slot <= 0 || usableHeight < slot + HEADER || bookmarks.width < slot || width <= 0 || height <= 0) return null;
        // Keep the configured bookmark width when the right margin already fits the recipe.
        int columns = Math.max(0, (width - free + slot - 1) / slot);
        if (columns == 0 || bookmarks.width - columns * slot >= 6 * slot + 7) {
            bookmarks.width -= columns * slot;
            return new Rectangle(bookmarks.x + bookmarks.width + gap, bookmarks.y,
                    free + columns * slot, usableHeight);
        }
        // Narrow screens keep every bookmark column. NEI repaginates above the preview.
        int scaledHeight = (int) Math.ceil(height * Math.min(1D, (double) bookmarks.width / width));
        int space = Math.min(usableHeight / 2, HEADER + scaledHeight);
        if (space < slot + HEADER || usableHeight - space - gap < 4 * slot) return null;
        bookmarks.height = usableHeight - space - gap;
        return new Rectangle(bookmarks.x, bookmarks.y + bookmarks.height + gap, bookmarks.width, space);
    }

    public static void install(GuiContainer gui) {
        Plan plan = InputHints.preview(gui);
        if (reservedScreen == gui && active != null && plan != null && active.id.equals(plan.preview)) {
            LayoutManager.addWidget(active);
        }
    }

    private boolean fit(Rectangle area) {
        if (area.width <= 0 || area.height <= HEADER) return false;
        scale = Math.min(1F, Math.min((float) area.width / recipe.w, (float) (area.height - HEADER) / recipe.h));
        w = (int) Math.ceil(recipe.w * scale);
        h = HEADER + (int) Math.ceil(recipe.h * scale);
        x = area.x + (area.width - w) / 2;
        y = area.y + (area.height - h) / 2;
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
    public boolean handleClick(int mouseX, int mouseY, int button) {
        Minecraft mc = Minecraft.getMinecraft();
        return mc.thePlayer != null && mc.thePlayer.inventory.getItemStack() != null;
    }

    @Override
    public List<String> handleTooltip(int mouseX, int mouseY, List<String> lines) {
        if (contains(mouseX, mouseY) && mouseY < y + HEADER) lines.add(title);
        return lines;
    }

    @Override
    public ItemStack getStackMouseOver(int mouseX, int mouseY) {
        return contains(mouseX, mouseY) && mouseY >= y + HEADER
                ? recipe.getStackMouseOver(local(mouseX, x, scale), local(mouseY, y + HEADER, scale)) : null;
    }

    @Override
    public void draw(int mouseX, int mouseY) {
        GL11.glPushMatrix();
        GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
        try {
            Gui.drawRect(x, y, x + w, y + HEADER, 0xF0161D2A);
            FontRenderer font = Minecraft.getMinecraft().fontRenderer;
            String caption = font.trimStringToWidth(title, Math.max(0, w - 4));
            font.drawStringWithShadow(caption, x + (w - font.getStringWidth(caption)) / 2,
                    y + (HEADER - font.FONT_HEIGHT) / 2, 0xFFE09A);
            Gui.drawRect(x, y + HEADER, x + w, y + h, 0xFFCCCCCC);
            GL11.glTranslatef(x, y + HEADER, 0);
            GL11.glScalef(scale, scale, 1);
            GuiHelper.useScissor(0, 0, recipe.w, recipe.h,
                    () -> recipe.draw(local(mouseX, x, scale), local(mouseY, y + HEADER, scale)));
        } finally {
            GL11.glPopAttrib();
            GL11.glPopMatrix();
        }
    }
}
