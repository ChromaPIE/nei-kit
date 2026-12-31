package cr.chromapie.neikit;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.ContainerFurnace;
import net.minecraft.inventory.ContainerWorkbench;
import net.minecraft.inventory.IInventory;
import net.minecraft.inventory.Slot;
import net.minecraft.inventory.SlotCrafting;
import net.minecraft.inventory.SlotFurnace;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.ChunkPosition;

import com.cleanroommc.modularui.factory.GuiData;
import com.cleanroommc.modularui.factory.PosGuiData;
import com.cleanroommc.modularui.screen.ModularContainer;
import com.cleanroommc.modularui.utils.item.IItemHandlerModifiable;
import com.cleanroommc.modularui.value.sync.IntSyncValue;
import com.cleanroommc.modularui.value.sync.ModularSyncManager;
import com.cleanroommc.modularui.widgets.slot.ModularSlot;
import com.gtnewhorizons.modularui.common.internal.wrapper.BaseSlot;

import cpw.mods.fml.common.Loader;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import cr.chromapie.neikit.mixin.GregTechInventoryAccess;
import cr.chromapie.neikit.preparation.Preparation;
import gregtech.api.interfaces.IConfigurationCircuitSupport;
import gregtech.api.interfaces.metatileentity.IMetaTileEntity;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.metatileentity.MetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEBasicMachine;
import gregtech.api.metatileentity.implementations.MTEHatch;
import gregtech.api.metatileentity.implementations.MTEHatchInputBus;
import gregtech.api.metatileentity.implementations.MTEMultiBlockBase;
import gregtech.api.modularui2.ProxiedMteGui.ProxiedMteGuiData;
import gregtech.api.util.GTUtility;
import gregtech.common.tileentities.machines.IDualInputHatch;
import gregtech.common.tileentities.machines.MTEHatchInputBusME;

public final class MachineWindow {
    private static final boolean GT = Loader.isModLoaded("gregtech");
    private static final boolean MUI = Loader.isModLoaded("modularui");

    private MachineWindow() {}

    public static TileEntity tile(Container container) {
        if (Preparation.enabled && Modular.isModular(container)) return Modular.tile(container);
        TileEntity found = null;
        for (Object entry : container.inventorySlots) {
            Slot slot = (Slot) entry;
            TileEntity tile = slot.inventory instanceof TileEntity ? (TileEntity) slot.inventory : null;
            if (GT && tile == null) tile = GregTech.owner(slot);
            if (tile == null) continue;
            if (found != null && found != tile) return null;
            found = tile;
        }
        return found;
    }

    static boolean isGregTech(TileEntity tile) {
        return GT && GregTechMachineProbe.isGregTech(tile);
    }

    public static Map<ChunkPosition, MachineSnapshot> controllers(TileEntity tile, EntityPlayerMP player) {
        Map<ChunkPosition, MachineSnapshot> machines = new LinkedHashMap<>();
        if (isGregTech(tile) && !tile.isInvalid() && tile.getWorldObj() == player.worldObj) {
            GregTechMachineProbe.window(tile, player, machines);
        }
        return machines;
    }

    static boolean multiblock(TileEntity tile) {
        return isGregTech(tile) && GregTech.multiblock(tile);
    }

    public static List<ItemStack> virtualMolds(Container container) {
        if (!Preparation.enabled || Modular.moldSelector(container) == null) return Collections.emptyList();
        return GtnrMolds.CATALOG;
    }

    public static List<IItemHandlerModifiable> coverInventories(Container container, MetaTileEntity owner) {
        return owner == null || !GT || !Preparation.enabled ? Collections.emptyList() : MachineCoverSlots.open(container, owner);
    }

    public static ItemStack[] coverStock(Container container, MetaTileEntity owner) {
        List<ItemStack> stock = new ArrayList<>();
        for (IItemHandlerModifiable cover : coverInventories(container, owner)) {
            for (int i = 0; i < cover.getSlots(); i++) {
                ItemStack stack = cover.getStackInSlot(i);
                stock.add(stack == null || stack.stackSize <= 0 ? null : stack.copy());
            }
        }
        return stock.toArray(new ItemStack[0]);
    }

    public static boolean hasManualMoldSlots(Object bus) {
        return bus.getClass().getName().equals("com.xyp.gtneverreset.common.machine.hatch.SuperMTEHatchCraftingInputME");
    }

    private static final class GtnrMolds {
        static final List<ItemStack> CATALOG = load();

        private static List<ItemStack> load() {
            try {
                Class<?> manager = Class.forName("com.xyp.gtneverreset.common.me.MoldDataManager");
                return Arrays.asList((ItemStack[]) manager.getMethod("getMolds").invoke(null));
            } catch (ReflectiveOperationException | LinkageError e) {
                return Collections.emptyList();
            }
        }
    }

    @SideOnly(Side.CLIENT)
    static boolean interactive(Slot slot, EntityPlayer player) {
        return slot.func_111238_b() && !(slot instanceof SlotCrafting || slot instanceof SlotFurnace)
                && (!Preparation.enabled || Modular.real(slot)) && (!MUI || Legacy.real(slot))
                && slot.canTakeStack(player);
    }

    @SideOnly(Side.CLIENT)
    static boolean input(Container container, TileEntity tile, Slot slot, ItemStack stack) {
        int index = slot.getSlotIndex();
        if (container instanceof ContainerFurnace) return index == 0 && slot.inventory == tile;
        if (container instanceof ContainerWorkbench) return slot.inventory == ((ContainerWorkbench) container).craftMatrix;
        if (isGregTech(tile)) return GregTech.input(tile, slot, index);
        if (!(tile instanceof IInventory) || !slot.isSlotInInventory((IInventory) tile, index)) return false;
        // SlotItemHandler.isItemValid temporarily writes to the inventory, even when simulating.
        if (Preparation.enabled && Modular.handled(slot) || MUI && Legacy.handled(slot)) return true;
        return slot.isItemValid(stack) && ((IInventory) tile).isItemValidForSlot(index, stack);
    }

    public static final class Modular {
        static boolean isModular(Container container) {
            return container instanceof ModularContainer;
        }

        public static IntSyncValue moldSelector(Container container) {
            if (!isModular(container) || !Loader.isModLoaded("gtneverreset")) return null;
            ModularContainer modular = (ModularContainer) container;
            if (modular.isClientOnly()) return null;
            ModularSyncManager sync = modular.getSyncManager();
            Object selector = sync.findSyncHandlerNullable("gtnrVirtualMold");
            if (selector == null) selector = sync.findSyncHandlerNullable("ghostMoldIndex");
            return selector instanceof IntSyncValue ? (IntSyncValue) selector : null;
        }

        static TileEntity tile(Container container) {
            GuiData data = ((ModularContainer) container).getGuiData();
            if (data instanceof PosGuiData) return ((PosGuiData) data).getTileEntity();
            return GT ? GregTech.proxy(container, data) : null;
        }

        static boolean handled(Slot slot) {
            return slot instanceof ModularSlot;
        }

        static boolean real(Slot slot) {
            if (!handled(slot)) return true;
            ModularSlot modular = (ModularSlot) slot;
            return !modular.isPhantom() && modular.isCanPut() && modular.isCanTake();
        }
    }

    private static final class Legacy {
        static boolean handled(Slot slot) {
            return slot instanceof BaseSlot;
        }

        static boolean real(Slot slot) {
            if (!handled(slot)) return true;
            BaseSlot modular = (BaseSlot) slot;
            return !modular.isPhantom() && modular.isCanInsert();
        }
    }

    public static final class GregTech {
        static boolean multiblock(TileEntity tile) {
            IMetaTileEntity meta = ((IGregTechTileEntity) tile).getMetaTileEntity();
            return meta instanceof MTEMultiBlockBase || meta instanceof MTEHatch;
        }

        static TileEntity proxy(Container container, GuiData data) {
            if (!(data instanceof ProxiedMteGuiData)) return null;
            ProxiedMteGuiData proxy = (ProxiedMteGuiData) data;
            if (proxy.getServerMTE() != null) return (TileEntity) proxy.getServerMTE().getBaseMetaTileEntity();
            // The client builds a separate meta tile for a proxied panel. Its handler owns the synced slots.
            for (Object entry : container.inventorySlots) {
                if (!(entry instanceof ModularSlot)) continue;
                Object handler = ((ModularSlot) entry).getItemHandler();
                if (!(handler instanceof GregTechInventoryAccess)) continue;
                IGregTechTileEntity base = ((GregTechInventoryAccess) handler).neikit$machine().getBaseMetaTileEntity();
                if (base != null && base.getMetaTileID() == proxy.getMetaId() && base.getXCoord() == proxy.getX()
                        && base.getYCoord() == proxy.getY() && base.getZCoord() == proxy.getZ()) return (TileEntity) base;
            }
            return null;
        }

        static TileEntity owner(Slot slot) {
            if (!(slot instanceof BaseSlot)) return null;
            Object inventory = ((BaseSlot) slot).getItemHandler();
            if (!(inventory instanceof GregTechInventoryAccess)) return null;
            return (TileEntity) ((GregTechInventoryAccess) inventory).neikit$machine().getBaseMetaTileEntity();
        }

        public static boolean canConfigureCircuit(MetaTileEntity owner) {
            if (!(owner instanceof IConfigurationCircuitSupport)) return false;
            IConfigurationCircuitSupport support = (IConfigurationCircuitSupport) owner;
            if (!support.allowSelectCircuit()) return false;
            int slot = support.getCircuitSlot();
            if (slot < 0 || slot >= owner.getInventoryHandler().getSlots()) return false;
            ItemStack current = owner.getInventoryHandler().getStackInSlot(slot);
            return current == null || current.stackSize == 0 && GTUtility.isAnyIntegratedCircuit(current);
        }

        public static boolean itemSlot(MetaTileEntity owner, int index) {
            if (owner instanceof MTEBasicMachine) {
                MTEBasicMachine basic = (MTEBasicMachine) owner;
                return index >= basic.getInputSlot() && index < basic.getInputSlot() + basic.mInputSlotCount;
            }
            if (owner instanceof MTEHatchInputBusME) return index == ((MTEHatchInputBusME) owner).getManualSlot();
            if (!(owner instanceof MTEHatchInputBus)) return false;
            MTEHatchInputBus bus = (MTEHatchInputBus) owner;
            int circuit = bus.getCircuitSlot();
            if (hasManualMoldSlots(bus)) return index > circuit && index <= circuit + 9;
            return index != circuit && bus.isValidSlot(index);
        }

        static boolean input(TileEntity tile, Slot slot, int index) {
            IMetaTileEntity meta = ((IGregTechTileEntity) tile).getMetaTileEntity();
            if (!(meta instanceof MetaTileEntity)) return false;
            Object handler = slot instanceof ModularSlot ? ((ModularSlot) slot).getItemHandler()
                    : slot instanceof BaseSlot ? ((BaseSlot) slot).getItemHandler() : null;
            if (slot.inventory != tile && handler != ((MetaTileEntity) meta).getInventoryHandler()) return false;
            if (meta instanceof MTEBasicMachine && index == ((MTEBasicMachine) meta).getSpecialSlotIndex()) return true;
            if (meta instanceof MTEHatchInputBus || meta instanceof MTEBasicMachine) return itemSlot((MetaTileEntity) meta, index);
            if (meta instanceof MTEMultiBlockBase) return index == ((MTEMultiBlockBase) meta).getControllerSlotIndex();
            return meta instanceof IDualInputHatch;
        }
    }
}
