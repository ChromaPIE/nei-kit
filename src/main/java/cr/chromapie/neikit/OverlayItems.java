package cr.chromapie.neikit;

import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.item.ItemStack;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;

import codechicken.nei.guihook.GuiContainerManager;

final class OverlayItems {
    static final int SIZE = 16;
    static final int GAP = 2;
    static final int PITCH = SIZE + GAP;

    private OverlayItems() {}

    // The surrounding overlay saves and restores these attributes for the entire pass.
    static void prepare() {
        OpenGlHelper.setActiveTexture(OpenGlHelper.lightmapTexUnit);
        GL11.glDisable(GL11.GL_TEXTURE_2D);
        OpenGlHelper.setActiveTexture(OpenGlHelper.defaultTexUnit);
        GL11.glEnable(GL11.GL_TEXTURE_2D);
        GL11.glEnable(GL12.GL_RESCALE_NORMAL);
        RenderHelper.enableGUIStandardItemLighting();
    }

    static void drawInputs(Plan.Step step, int count, int x, int y) {
        for (int i = 0; i < count; i++) {
            draw(x + i * PITCH, y, step.inputIcons().get(i), false, "");
        }
    }

    static void draw(int x, int y, ItemStack stack, boolean smallCount, String count) {
        GL11.glColor4f(1, 1, 1, 1);
        GuiContainerManager.drawItem(x, y, stack, smallCount, count);
    }
}
