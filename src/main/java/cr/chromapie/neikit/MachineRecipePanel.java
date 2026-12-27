package cr.chromapie.neikit;

import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.item.ItemStack;

import org.lwjgl.opengl.GL11;

import codechicken.nei.LayoutManager;
import codechicken.nei.Widget;
import codechicken.nei.recipe.Recipe.RecipeId;
import codechicken.nei.recipe.RecipeHandlerRef;
import codechicken.nei.recipe.widget.RecipeWidget;
import codechicken.nei.scroll.GuiHelper;

/** Replaces the bookmark widget in both NEI's draw and input lists for this layout only. */
public final class MachineRecipePanel extends Widget {
    private static MachineRecipePanel active;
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

    public static boolean install(GuiContainer gui) {
        Plan plan = InputHints.matchingPlan(gui);
        Widget area = LayoutManager.bookmarkPanel;
        if (plan == null || area == null || area.w <= 0 || area.h <= 0) {
            active = null;
            return false;
        }
        if (active == null || !plan.preview.equals(active.id)) {
            RecipeHandlerRef ref = RecipeHandlerRef.of(plan.preview);
            if (ref == null) return false;
            active = new MachineRecipePanel(plan.preview, ref);
        }
        if (!active.fit(area)) return false;
        LayoutManager.addWidget(active);
        return true;
    }

    private boolean fit(Widget area) {
        if (recipe.w <= 0 || recipe.h <= 0) return false;
        scale = Math.min(1F, Math.min((float) area.w / recipe.w, (float) area.h / recipe.h));
        w = (int) Math.ceil(recipe.w * scale);
        h = (int) Math.ceil(recipe.h * scale);
        x = area.x + (area.w - w) / 2;
        y = area.y + (area.h - h) / 2;
        z = area.z;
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
