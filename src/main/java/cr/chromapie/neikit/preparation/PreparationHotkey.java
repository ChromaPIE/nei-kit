package cr.chromapie.neikit.preparation;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.client.settings.KeyBinding;

import org.lwjgl.input.Keyboard;

import codechicken.nei.LayoutManager;
import codechicken.nei.guihook.GuiContainerManager;
import codechicken.nei.guihook.IContainerInputHandler;
import cpw.mods.fml.client.registry.ClientRegistry;

public final class PreparationHotkey implements IContainerInputHandler {
    private final KeyBinding openKey = new KeyBinding("neikit.preparation.open", Keyboard.KEY_NONE, "key.categories.neikit");

    public PreparationHotkey() {
        ClientRegistry.registerKeyBinding(openKey);
        GuiContainerManager.inputHandlers.addFirst(this);
    }

    public void poll(Minecraft mc) {
        if (!openKey.isPressed()) return;
        // Drain queued presses even in menus so closing a screen cannot reopen preparation.
        while (openKey.isPressed()) {}
        if (mc.currentScreen == null && openKey.getKeyCode() != Keyboard.KEY_NONE) PreparationClient.open();
    }

    private boolean openFromContainer(GuiContainer gui, int code) {
        return code != Keyboard.KEY_NONE && code == openKey.getKeyCode() && gui.mc.currentScreen == gui
                && LayoutManager.getInputFocused() == null && PreparationClient.open();
    }

    @Override
    public boolean keyTyped(GuiContainer gui, char key, int code) {
        return code > 0 && !Keyboard.isRepeatEvent() && openFromContainer(gui, code);
    }

    @Override
    public boolean mouseClicked(GuiContainer gui, int x, int y, int button) {
        return button >= 0 && button < 100 && openFromContainer(gui, button - 100);
    }

    @Override public void onKeyTyped(GuiContainer gui, char key, int code) {}
    @Override public boolean lastKeyTyped(GuiContainer gui, char key, int code) { return false; }
    @Override public void onMouseClicked(GuiContainer gui, int x, int y, int button) {}
    @Override public void onMouseUp(GuiContainer gui, int x, int y, int button) {}
    @Override public boolean mouseScrolled(GuiContainer gui, int x, int y, int delta) { return false; }
    @Override public void onMouseScrolled(GuiContainer gui, int x, int y, int delta) {}
    @Override public void onMouseDragged(GuiContainer gui, int x, int y, int button, long time) {}
}
