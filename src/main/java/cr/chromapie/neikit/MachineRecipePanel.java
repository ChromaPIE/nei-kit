package cr.chromapie.neikit;

import java.awt.Rectangle;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.item.ItemStack;

import org.lwjgl.opengl.GL11;

import codechicken.lib.vec.Rectangle4i;
import codechicken.nei.ItemsGrid;
import codechicken.nei.LayoutManager;
import codechicken.nei.Widget;
import codechicken.nei.api.GuiInfo;
import codechicken.nei.recipe.Recipe.RecipeId;
import codechicken.nei.recipe.RecipeHandlerRef;
import codechicken.nei.recipe.widget.RecipeWidget;
import codechicken.nei.scroll.GuiHelper;

/** Shares the left side with bookmarks in the inventory and replaces them at matching machines. */
public final class MachineRecipePanel extends Widget {
    // NEI draws lower z first and checks input in the opposite order.
    static final int BACKGROUND_LAYER = Integer.MIN_VALUE;
    private static MachineRecipePanel active;
    private static Rectangle inventoryArea;
    private final RecipeId id;
    private final RecipeHandlerRef ref;
    private final RecipeWidget recipe;
    static final int HEADER = 14;
    private String machine;
    private float scale;

    private MachineRecipePanel(RecipeId id, RecipeHandlerRef ref) {
        z = BACKGROUND_LAYER;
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
            if (ref == null) return false;
            active = new MachineRecipePanel(plan.preview, ref);
        }
        active.machine = plan.focusedStep().handler;
        if (active.machine.isEmpty()) active.machine = active.ref.handler.getRecipeName();
        return active.recipe.w > 0 && active.recipe.h > 0;
    }

    public static Rectangle4i reserveInventorySpace(GuiContainer gui, Rectangle4i bounds) {
        inventoryArea = null;
        Plan plan = InputHints.inventoryPlan(gui);
        if (plan == null || !prepare(plan)) return bounds;
        Rectangle bookmarks = new Rectangle(bounds.x, bounds.y, bounds.w, bounds.h);
        // NEI computes its left column relative to the unshifted player inventory.
        inventoryArea = reserve(bookmarks, (gui.width - 176) / 2 - 2, ItemsGrid.SLOT_SIZE,
                active.recipe.w, active.recipe.h);
        return new Rectangle4i(bookmarks.x, bookmarks.y, bookmarks.width, bookmarks.height);
    }

    static Rectangle reserve(Rectangle bookmarks, int right, int slot, int width, int height) {
        int gap = 4;
        int free = right - bookmarks.x - bookmarks.width - gap;
        int usableHeight = bookmarks.height - 44; // NEI options and preparation buttons
        if (slot <= 0 || usableHeight <= 0 || bookmarks.width <= 0) return null;
        // Keep the configured bookmark width when the right margin already fits the recipe.
        int columns = Math.max(0, (width - free + slot - 1) / slot);
        if (columns == 0 || bookmarks.width - columns * slot >= 6 * slot + 7) {
            bookmarks.width -= columns * slot;
            return new Rectangle(bookmarks.x + bookmarks.width + gap, bookmarks.y,
                    free + columns * slot, usableHeight);
        }
        // Narrow screens keep every bookmark column. NEI repaginates above the preview.
        int space = Math.min(usableHeight / 2, HEADER + (int) Math.ceil(height * Math.min(1D, (double) bookmarks.width / width)));
        if (space < slot + HEADER || usableHeight - space - gap < 4 * slot) return null;
        bookmarks.height = usableHeight - space - gap;
        return new Rectangle(bookmarks.x, bookmarks.y + bookmarks.height + gap, bookmarks.width, space);
    }

    public static boolean install(GuiContainer gui) {
        Widget area = LayoutManager.bookmarkPanel;
        if (area == null) return false;
        boolean inventory = InputHints.inventoryPlan(gui) != null;
        if (inventory) {
            Rectangle box = inventoryArea;
            if (box == null || active == null || !active.fit(box.x, box.y, box.width, box.height)) return false;
        } else if (!prepare(InputHints.matchingPlan(gui)) || !active.fit(area.x, area.y, area.w, area.h)) return false;
        // Container buttons and ModularUI popups can be drawn before the NEI pass.
        // Honor their exclusion areas for both rendering and hit testing on every layout.
        if (!GuiInfo.hideItemPanelSlot(gui, active.bounds())) LayoutManager.addWidget(active);
        return !inventory;
    }

    private boolean fit(int left, int top, int width, int height) {
        if (width <= 0 || height <= HEADER || recipe.w <= 0 || recipe.h <= 0) return false;
        scale = Math.min(1F, Math.min((float) width / recipe.w, (float) (height - HEADER) / recipe.h));
        w = (int) Math.ceil(recipe.w * scale);
        h = HEADER + (int) Math.ceil(recipe.h * scale);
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
    public boolean handleClick(int mouseX, int mouseY, int button) {
        // A click outside the container with a carried stack would drop it on the ground.
        Minecraft mc = Minecraft.getMinecraft();
        return mc.thePlayer != null && mc.thePlayer.inventory.getItemStack() != null;
    }

    @Override
    public java.util.List<String> handleTooltip(int mouseX, int mouseY, java.util.List<String> lines) {
        if (contains(mouseX, mouseY) && mouseY < y + HEADER) lines.add(machine);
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
            String title = HudOverlay.fit(font, machine, w - 4);
            font.drawStringWithShadow(title, x + (w - font.getStringWidth(title)) / 2,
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
