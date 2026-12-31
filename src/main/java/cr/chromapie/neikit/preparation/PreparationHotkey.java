package cr.chromapie.neikit.preparation;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.client.gui.inventory.GuiInventory;
import net.minecraft.client.settings.KeyBinding;

import org.lwjgl.input.Keyboard;

import com.cleanroommc.modularui.api.IMuiScreen;

import codechicken.nei.LayoutManager;
import codechicken.nei.guihook.GuiContainerManager;
import codechicken.nei.guihook.IContainerInputHandler;
import cpw.mods.fml.client.registry.ClientRegistry;

public final class PreparationHotkey implements IContainerInputHandler {
    private final KeyBinding openKey = new KeyBinding("neikit.preparation.open", Keyboard.KEY_NONE, "key.categories.neikit");
    private final KeyBinding depositKey = new KeyBinding("neikit.preparation.deposit", Keyboard.KEY_NONE, "key.categories.neikit");

    public PreparationHotkey() {
        ClientRegistry.registerKeyBinding(openKey);
        ClientRegistry.registerKeyBinding(depositKey);
        GuiContainerManager.inputHandlers.addFirst(this);
    }

    public void poll(Minecraft mc) {
        boolean open = pollKey(openKey);
        boolean deposit = pollKey(depositKey);
        if (mc.currentScreen != null) return;
        if (open && openKey.getKeyCode() != Keyboard.KEY_NONE) PreparationClient.open();
        else if (deposit && canDeposit(mc, depositKey.getKeyCode())) PreparationClient.deposit();
    }

    private static boolean pollKey(KeyBinding key) {
        if (!key.isPressed()) return false;
        // Drop queued repeats, including presses while a screen is open.
        while (key.isPressed()) {}
        return true;
    }

    private boolean canDeposit(Minecraft mc, int code) {
        if (code == Keyboard.KEY_NONE || code != depositKey.getKeyCode()) return false;
        for (KeyBinding key : mc.gameSettings.keyBindings) {
            if (key != depositKey && key.getKeyCode() == code) return false;
        }
        return true;
    }

    private boolean depositFromContainer(GuiContainer gui, int code) {
        return (gui instanceof GuiInventory || gui instanceof PreparationScreen) && gui.mc.currentScreen == gui
                && canDeposit(gui.mc, code) && LayoutManager.getInputFocused() == null
                && (!(gui instanceof IMuiScreen) || !((IMuiScreen) gui).getScreen().getContext().isFocused())
                && PreparationClient.deposit();
    }

    private boolean openFromContainer(GuiContainer gui, int code) {
        return code != Keyboard.KEY_NONE && code == openKey.getKeyCode() && gui.mc.currentScreen == gui
                && LayoutManager.getInputFocused() == null && PreparationClient.open();
    }

    @Override
    public boolean keyTyped(GuiContainer gui, char key, int code) {
        return code > 0 && code == openKey.getKeyCode() && !Keyboard.isRepeatEvent() && openFromContainer(gui, code);
    }

    @Override
    public boolean mouseClicked(GuiContainer gui, int x, int y, int button) {
        return button >= 0 && button < 100 && (openFromContainer(gui, button - 100)
                || button > 2 && depositFromContainer(gui, button - 100));
    }

    @Override public void onKeyTyped(GuiContainer gui, char key, int code) {}
    @Override
    public boolean lastKeyTyped(GuiContainer gui, char key, int code) {
        return code > 0 && code == depositKey.getKeyCode() && !Keyboard.isRepeatEvent() && depositFromContainer(gui, code);
    }
    @Override public void onMouseClicked(GuiContainer gui, int x, int y, int button) {}
    @Override public void onMouseUp(GuiContainer gui, int x, int y, int button) {}
    @Override public boolean mouseScrolled(GuiContainer gui, int x, int y, int delta) { return false; }
    @Override public void onMouseScrolled(GuiContainer gui, int x, int y, int delta) {}
    @Override public void onMouseDragged(GuiContainer gui, int x, int y, int button, long time) {}
}
