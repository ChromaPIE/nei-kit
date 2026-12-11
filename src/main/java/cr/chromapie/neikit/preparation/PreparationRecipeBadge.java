package cr.chromapie.neikit.preparation;

import net.minecraft.client.gui.Gui;
import net.minecraft.item.ItemStack;

import org.lwjgl.opengl.GL11;

import codechicken.nei.drawable.DrawableBuilder;
import codechicken.nei.drawable.DrawableResource;
import codechicken.nei.guihook.GuiContainerManager;
import codechicken.nei.recipe.GuiRecipeTab;
import codechicken.nei.recipe.HandlerInfo;
import codechicken.nei.recipe.Recipe.RecipeId;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

@SideOnly(Side.CLIENT)
final class PreparationRecipeBadge {
    private static final DrawableResource CRAFTING = new DrawableBuilder("nei:textures/gui/craftingtree.png",
            67, 48, 16, 16).build();

    private PreparationRecipeBadge() {}

    static void draw(RecipeId[] recipes) {
        GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
        try {
            for (int row = 0; row < recipes.length; row++) {
                RecipeId recipe = recipes[row];
                if (recipe == null) continue;
                int y = row * 18;
                Gui.drawRect(0, y, 18, y + 18, 0xFF70778A);
                ItemStack result = recipe.getResult();
                if (result != null) drawItem(1, y + 1, result);
                drawEnvironment(GuiRecipeTab.getHandlerInfo(recipe.getHandlerName(), null), y);
            }
        } finally {
            GL11.glPopAttrib();
        }
    }

    private static void drawEnvironment(HandlerInfo info, int y) {
        GL11.glPushMatrix();
        try {
            GL11.glTranslatef(8, y, 40);
            GL11.glScalef(0.6F, 0.6F, 1);
            GL11.glColor4f(1, 1, 1, 1);
            if (info == null || !info.hasImageOrItem()) {
                CRAFTING.draw(0, 0);
            } else if (info.getImage() != null) {
                info.getImage().draw(0, 0, 16, 16);
            } else {
                drawItem(0, 0, info.getItemStack());
            }
        } finally {
            GL11.glPopMatrix();
        }
    }

    private static void drawItem(int x, int y, ItemStack stack) {
        GuiContainerManager.enable3DRender();
        GL11.glColor4f(1, 1, 1, 1);
        GuiContainerManager.drawItem(x, y, stack, true, "");
        GuiContainerManager.enable2DRender();
    }
}
