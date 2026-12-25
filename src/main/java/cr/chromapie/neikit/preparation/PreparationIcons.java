package cr.chromapie.neikit.preparation;

import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.item.ItemStack;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;

import com.cleanroommc.modularui.drawable.Icon;

import codechicken.nei.drawable.DrawableBuilder;
import codechicken.nei.drawable.DrawableResource;
import codechicken.nei.guihook.GuiContainerManager;
import codechicken.nei.recipe.GuiRecipeTab;
import codechicken.nei.recipe.HandlerInfo;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

@SideOnly(Side.CLIENT)
public final class PreparationIcons {
    static final int ICON_SIZE = 12;
    private static final DrawableResource CRAFTING = new DrawableBuilder("nei:textures/gui/craftingtree.png",
            67, 48, 16, 16).build();

    private PreparationIcons() {}

    static void drawBadge(ItemStack result) {
        drawItem(result, 9, 0, 150, 8);
    }

    static Icon environment(String handler) {
        return tab(GuiRecipeTab.getHandlerInfo(handler, null)).size(ICON_SIZE);
    }

    public static Icon tab(HandlerInfo info) {
        if (info != null && info.getItemStack() != null) return item(info.getItemStack());
        DrawableResource image = info == null || info.getImage() == null ? CRAFTING : info.getImage();
        return new Icon((context, left, top, width, height, theme) -> {
            GL11.glPushMatrix();
            try {
                GL11.glTranslatef(left, top, 0);
                GL11.glScalef((float) width / image.getWidth(), (float) height / image.getHeight(), 1);
                GL11.glColor4f(1, 1, 1, 1);
                image.draw(0, 0);
            } finally {
                GL11.glPopMatrix();
            }
        }).size(ICON_SIZE);
    }

    static Icon item(ItemStack stack) {
        return new Icon((context, left, top, width, height, theme) ->
                drawItem(stack, left, top, 0, width)).size(ICON_SIZE);
    }

    private static void drawItem(ItemStack stack, int left, int top, int depth, int size) {
        GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
        GL11.glPushMatrix();
        try {
            GL11.glEnable(GL12.GL_RESCALE_NORMAL);
            RenderHelper.enableGUIStandardItemLighting();
            GL11.glTranslatef(left, top, depth);
            // Rescaling normals assumes a uniform model scale.
            float scale = size / 16F;
            GL11.glScalef(scale, scale, scale);
            GL11.glColor4f(1, 1, 1, 1);
            GuiContainerManager.drawItem(0, 0, stack, true, "");
        } finally {
            GL11.glPopMatrix();
            GL11.glPopAttrib();
        }
    }
}
