package cr.chromapie.neikit;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import net.minecraft.inventory.Container;
import net.minecraft.inventory.Slot;
import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.common.util.ForgeDirection;

import com.cleanroommc.modularui.screen.ModularContainer;
import com.cleanroommc.modularui.utils.item.IItemHandlerModifiable;
import com.cleanroommc.modularui.value.sync.ModularSyncManager;
import com.cleanroommc.modularui.widgets.slot.ModularSlot;
import com.cleanroommc.modularui.widgets.slot.SlotGroup;
import com.gtnewhorizons.modularui.api.screen.ModularUIContext;
import com.gtnewhorizons.modularui.api.screen.ModularWindow;
import com.gtnewhorizons.modularui.common.internal.wrapper.BaseSlot;
import com.gtnewhorizons.modularui.common.internal.wrapper.ModularUIContainer;
import com.gtnewhorizons.modularui.common.widget.SlotWidget;

import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.metatileentity.MetaTileEntity;
import gregtech.api.modularui2.CoverGuiData;
import gregtech.common.covers.Cover;
import gregtech.common.covers.CoverChest;

final class MachineCoverSlots {
    private static final String CHEST_PANEL = "cover.chest.";
    private static final String CHEST_GROUP = "cover_chest_items";

    private MachineCoverSlots() {}

    static List<IItemHandlerModifiable> open(Container container, MetaTileEntity owner) {
        IGregTechTileEntity base = owner.getBaseMetaTileEntity();
        if (!(base instanceof TileEntity) || base.getMetaTileEntity() != owner || ((TileEntity) base).isInvalid()
                || MachineWindow.tile(container) != base) return Collections.emptyList();
        List<IItemHandlerModifiable> inventories = new ArrayList<>();
        for (ForgeDirection side : ForgeDirection.VALID_DIRECTIONS) {
            Cover attached = base.getCoverAtSide(side);
            if (!(attached instanceof CoverChest) || !attached.isValid() || attached.getTile() != base
                    || attached.getSide() != side) continue;
            CoverChest chest = (CoverChest) attached;
            IItemHandlerModifiable items = chest.getItems();
            if (items.getSlots() != chest.getSlotCount()) continue;
            if (container instanceof ModularContainer && modernOpen((ModularContainer) container, chest, items)
                    || container instanceof ModularUIContainer && legacyOpen((ModularUIContainer) container, side, items)) {
                inventories.add(items);
            }
        }
        return inventories;
    }

    private static boolean modernOpen(ModularContainer container, CoverChest chest, IItemHandlerModifiable items) {
        if (container.isClientOnly()) return false;
        if (container.getGuiData() instanceof CoverGuiData) {
            CoverGuiData data = (CoverGuiData) container.getGuiData();
            if (data.getSide() != chest.getSide() || data.getCoverID() != chest.getCoverID()) return false;
        }
        String panel = CHEST_PANEL + chest.getSide();
        ModularSyncManager sync = container.getSyncManager();
        if (sync == null || !sync.isOpen(panel)) return false;
        SlotGroup group = sync.getSlotGroup(panel, CHEST_GROUP);
        if (group == null || group.getSlots().size() != items.getSlots()) return false;
        for (Slot entry : group.getSlots()) {
            if (!(entry instanceof ModularSlot)) return false;
            ModularSlot slot = (ModularSlot) entry;
            if (slot.getItemHandler() != items || slot.isPhantom() || !slot.isCanPut() || !slot.isCanTake()) return false;
        }
        return true;
    }

    private static boolean legacyOpen(ModularUIContainer container, ForgeDirection side, IItemHandlerModifiable items) {
        ModularUIContext context = container.getContext();
        // GT's legacy cover window IDs start at 1 and follow ForgeDirection order.
        if (context.clientOnly || !context.isWindowOpen(side.ordinal() + 1)) return false;
        for (Object entry : container.inventorySlots) {
            if (!(entry instanceof BaseSlot)) continue;
            BaseSlot slot = (BaseSlot) entry;
            if (slot.getItemHandler() != items || slot.isPhantom() || !slot.isEnabled() || !slot.isCanInsert()
                    || !(slot.getParentWidget() instanceof SlotWidget)) continue;
            SlotWidget widget = (SlotWidget) slot.getParentWidget();
            ModularWindow window = widget.getWindow();
            if (window == null || !window.isEnabled() || !widget.isEnabled()) continue;
            for (ModularWindow open : context.getOpenWindows()) {
                if (open == window && open != context.getMainWindow()) return true;
            }
        }
        return false;
    }
}
