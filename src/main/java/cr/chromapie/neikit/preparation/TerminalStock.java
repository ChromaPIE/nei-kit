package cr.chromapie.neikit.preparation;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.inventory.Slot;
import net.minecraft.inventory.SlotCrafting;
import net.minecraft.item.ItemStack;

import codechicken.nei.ItemStackAmount;
import codechicken.nei.PositionedStack;
import codechicken.nei.api.IItemsOutsideSlots;
import codechicken.nei.recipe.GuiOverlayButton.ItemOverlayState;
import cpw.mods.fml.common.Loader;

public final class TerminalStock {
    private static final TerminalStock ACCESS = load();
    private final Method supported;
    private final Method stock;

    private TerminalStock() throws ReflectiveOperationException {
        String terminal = "com.asdflj.ae2thing.nei.terminal.";
        supported = Class.forName(terminal + "TerminalCraftOverlay").getMethod("isSupportedTerminal", GuiContainer.class);
        stock = Class.forName(terminal + "TerminalStockCache").getMethod("get", GuiContainer.class);
    }

    private static TerminalStock load() {
        if (!Loader.isModLoaded("ae2thing")) return null;
        try {
            return new TerminalStock();
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }

    public static boolean supports(GuiContainer gui) {
        if (ACCESS == null || gui == null || !(gui.inventorySlots instanceof IItemsOutsideSlots)) return false;
        try {
            return (boolean) ACCESS.supported.invoke(null, gui);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Cannot check the AE2Things terminal", e);
        }
    }

    public static List<ItemStack> outsideSlots(GuiContainer gui, List<ItemStack> provided) {
        if (!supports(gui)) return provided;
        // AE2Things checks the foreground screen. A tree or recipe page covers its terminal.
        return PreparationClient.stock().terminalItems(provided, () -> gui.mc.currentScreen == gui ? null : read(gui));
    }

    public static List<ItemOverlayState> presence(GuiContainer gui, List<PositionedStack> ingredients) {
        List<ItemStack> physical = new ArrayList<>();
        for (Object entry : gui.inventorySlots.inventorySlots) {
            Slot slot = (Slot) entry;
            if (slot.getHasStack() && !(slot instanceof SlotCrafting) && slot.canTakeStack(gui.mc.thePlayer)) {
                physical.add(slot.getStack());
            }
        }
        return PreparationClient.stock().terminalPresence(ingredients, physical, read(gui));
    }

    private static ItemStackAmount read(GuiContainer gui) {
        try {
            return (ItemStackAmount) ACCESS.stock.invoke(null, gui);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Cannot read the AE2Things terminal inventory", e);
        }
    }
}
