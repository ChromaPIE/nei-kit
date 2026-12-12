package cr.chromapie.neikit.preparation;

import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.item.ItemStack;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;

import codechicken.nei.guihook.GuiContainerManager;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

@SideOnly(Side.CLIENT)
final class PreparationRecipeBadge {
    private PreparationRecipeBadge() {}

    static void draw(ItemStack result) {
        GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
        GL11.glPushMatrix();
        try {
            GL11.glEnable(GL12.GL_RESCALE_NORMAL);
            RenderHelper.enableGUIStandardItemLighting();
            GL11.glTranslatef(9, 0, 150);
            // Rescaling normals assumes a uniform model scale.
            GL11.glScalef(0.5F, 0.5F, 0.5F);
            GL11.glColor4f(1, 1, 1, 1);
            GuiContainerManager.drawItem(0, 0, result, true, "");
        } finally {
            GL11.glPopMatrix();
            GL11.glPopAttrib();
        }
    }
}
