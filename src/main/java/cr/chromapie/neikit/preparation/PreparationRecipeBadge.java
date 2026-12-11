package cr.chromapie.neikit.preparation;

import net.minecraft.client.renderer.RenderHelper;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;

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

    static void draw(RecipeId recipe) {
        HandlerInfo info = GuiRecipeTab.getHandlerInfo(recipe.getHandlerName(), null);
        boolean itemIcon = info != null && info.hasImageOrItem() && info.getImage() == null;
        GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
        GL11.glPushMatrix();
        try {
            if (itemIcon) {
                GL11.glEnable(GL12.GL_RESCALE_NORMAL);
                RenderHelper.enableGUIStandardItemLighting();
            }
            GL11.glTranslatef(9, 0, 150);
            // Rescaling normals assumes a uniform model scale.
            GL11.glScalef(0.5F, 0.5F, 0.5F);
            GL11.glColor4f(1, 1, 1, 1);
            if (itemIcon) {
                GuiContainerManager.drawItem(0, 0, info.getItemStack(), true, "");
            } else if (info != null && info.getImage() != null) {
                info.getImage().draw(0, 0, 16, 16);
            } else {
                CRAFTING.draw(0, 0);
            }
        } finally {
            GL11.glPopMatrix();
            GL11.glPopAttrib();
        }
    }
}
