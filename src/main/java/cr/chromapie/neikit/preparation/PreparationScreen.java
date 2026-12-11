package cr.chromapie.neikit.preparation;

import com.cleanroommc.modularui.screen.GuiContainerWrapper;
import com.cleanroommc.modularui.screen.ModularContainer;
import com.cleanroommc.modularui.screen.ModularScreen;
import com.cleanroommc.modularui.widgets.slot.ModularSlot;
import net.minecraft.inventory.Slot;

final class PreparationScreen extends GuiContainerWrapper {
    PreparationUi.PackedGrid storage;

    PreparationScreen(ModularContainer container, ModularScreen screen) {
        super(container, screen);
    }

    @Override
    protected void handleMouseClick(Slot slot, int index, int button, int mode) {
        Slot clicked = slot == null && index >= 0 && index < inventorySlots.inventorySlots.size()
                ? inventorySlots.getSlot(index) : slot;
        if (mode == 6) {
            PreparationContainer container = (PreparationContainer) inventorySlots;
            if (container.stagedSlot(clicked) == null) super.handleMouseClick(slot, index, button, mode);
            if (storage != null) storage.collect(container.getPlayer().inventory.getItemStack());
            return;
        }
        if (!take(clicked, mode, button, 64)) {
            super.handleMouseClick(slot, index, button, mode);
        }
    }

    boolean take(Slot slot, int mode, int button, int limit) {
        ModularSlot staged = ((PreparationContainer) inventorySlots).stagedSlot(slot);
        if (staged == null) return false;
        if (storage != null && limit > 0) storage.take(staged.getSlotIndex(), mode, button, limit);
        return true;
    }
}
