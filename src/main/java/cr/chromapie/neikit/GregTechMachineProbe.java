package cr.chromapie.neikit;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.ChunkPosition;
import net.minecraft.world.World;
import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.FluidTankInfo;

import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionHost;
import appeng.api.networking.security.MachineSource;
import appeng.api.storage.IMEMonitor;
import appeng.api.storage.data.IAEItemStack;
import appeng.me.GridAccessException;
import appeng.me.helpers.AENetworkProxy;
import appeng.util.item.AEItemStack;
import cr.chromapie.neikit.mixin.GregTechBasicMachineAccess;
import cr.chromapie.neikit.mixin.GregTechHatchAccess;
import cr.chromapie.neikit.mixin.GregTechMultiblockAccess;
import ggfab.mte.MTELinkedInputBus;
import gregtech.api.interfaces.metatileentity.IMetaTileEntity;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.api.metatileentity.MetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEBasicMachine;
import gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase;
import gregtech.api.metatileentity.implementations.MTEHatch;
import gregtech.api.metatileentity.implementations.MTEHatchInput;
import gregtech.api.metatileentity.implementations.MTEHatchInputBus;
import gregtech.api.metatileentity.implementations.MTEHatchInputBusCompressed;
import gregtech.api.metatileentity.implementations.MTEHatchInputBusDebug;
import gregtech.api.metatileentity.implementations.MTEHatchInputDebug;
import gregtech.api.metatileentity.implementations.MTEHatchMultiInput;
import gregtech.api.metatileentity.implementations.MTEMultiBlockBase;
import gregtech.common.tileentities.machines.IDualInputHatch;
import gregtech.common.tileentities.machines.IDualInputHatchWithPattern;
import gregtech.common.tileentities.machines.IDualInputInventory;
import gregtech.common.tileentities.machines.IDualInputInventoryWithPattern;
import gregtech.common.tileentities.machines.IHatchWatcher;
import gregtech.common.tileentities.machines.MTEHatchInputBusME;
import gregtech.common.tileentities.machines.MTEHatchInputME;
import gregtech.common.tileentities.machines.multi.MTEAssemblyLine;
import gtPlusPlus.xmod.gregtech.api.metatileentity.implementations.MTEHatchSolidifier;
import gtPlusPlus.xmod.gregtech.api.metatileentity.implementations.MTEHatchSteamBusInput;
import gtPlusPlus.xmod.gregtech.api.metatileentity.implementations.base.MTEHatchCustomFluidBase;
import gtPlusPlus.xmod.gregtech.api.metatileentity.implementations.base.MTESteamMultiBlockBase;
import org.joml.Vector3f;

final class GregTechMachineProbe {
    private GregTechMachineProbe() {}

    static boolean isGregTech(TileEntity tile) {
        return tile instanceof IGregTechTileEntity;
    }

    static boolean isHatch(TileEntity tile) {
        return isGregTech(tile) && ((IGregTechTileEntity) tile).getMetaTileEntity() instanceof MTEHatch;
    }

    static boolean mightReach(TileEntity tile, EntityPlayer player, int radius) {
        if (!isGregTech(tile)
                || player.getDistanceSq(tile.xCoord + 0.5, tile.yCoord + 0.5, tile.zCoord + 0.5)
                    > MachineProbeNetwork.MAX_CONTROLLER_DISTANCE * MachineProbeNetwork.MAX_CONTROLLER_DISTANCE) {
            return false;
        }
        IMetaTileEntity meta = ((IGregTechTileEntity) tile).getMetaTileEntity();
        if (meta instanceof MTEEnhancedMultiBlockBase<?>) {
            MTEEnhancedMultiBlockBase<?> machine = (MTEEnhancedMultiBlockBase<?>) meta;
            Vector3f center = machine.getCenter();
            if (center != null && machine.getApproximateRadius() > 0) {
                double reach = radius + Math.sqrt(3) * (machine.getApproximateRadius() + 1.5);
                return player.getDistanceSq(center.x + 0.5, center.y + 0.5, center.z + 0.5) <= reach * reach;
            }
        }
        return false;
    }

    static MachineSnapshot read(TileEntity tile, EntityPlayerMP player, ChunkPosition pos) {
        return read(tile, player, pos, null);
    }

    static void window(TileEntity tile, EntityPlayerMP player, Map<ChunkPosition, MachineSnapshot> results) {
        IGregTechTileEntity base = (IGregTechTileEntity) tile;
        if (!accessible(base, player)) return;
        ChunkPosition open = new ChunkPosition(tile.xCoord, tile.yCoord, tile.zCoord);
        IMetaTileEntity meta = base.getMetaTileEntity();
        if (!(meta instanceof MTEHatch)) {
            MachineSnapshot machine = read(tile, player, open, open);
            if (machine != null) results.put(open, machine);
            return;
        }
        for (IHatchWatcher watcher : ((GregTechHatchAccess) meta).neikit$watchers()) {
            if (!(watcher instanceof MTEMultiBlockBase)) continue;
            MTEMultiBlockBase controller = (MTEMultiBlockBase) watcher;
            IGregTechTileEntity owner = controller.getBaseMetaTileEntity();
            if (!(owner instanceof TileEntity) || owner.getMetaTileEntity() != controller || !controller.mMachine
                    || owner.getWorld() != player.worldObj || ((TileEntity) owner).isInvalid()) continue;
            ChunkPosition pos = new ChunkPosition(owner.getXCoord(), owner.getYCoord(), owner.getZCoord());
            if (results.containsKey(pos) || !MachineProbeNetwork.within(player, pos, MachineProbeNetwork.MAX_CONTROLLER_DISTANCE)) continue;
            MachineSnapshot machine = read((TileEntity) owner, player, pos, open);
            if (machine != null && machine.ports.stream().anyMatch(port -> port.pos.equals(open))) results.put(pos, machine);
        }
    }

    private static MachineSnapshot read(TileEntity tile, EntityPlayerMP player, ChunkPosition pos, ChunkPosition open) {
        IGregTechTileEntity base = (IGregTechTileEntity) tile;
        if (!accessible(base, player)) {
            return null;
        }
        IMetaTileEntity meta = base.getMetaTileEntity();
        if (meta instanceof MTEMultiBlockBase) {
            return readMulti((MTEMultiBlockBase) meta, player, pos, open);
        }
        if (!(meta instanceof MTEBasicMachine) || !MachineProbeNetwork.within(player, pos, MachineProbeNetwork.MAX_DISTANCE)) {
            return null;
        }
        MTEBasicMachine machine = (MTEBasicMachine) meta;
        List<ItemStack> items = new ArrayList<>();
        if (open == null) addItems(items, ((GregTechBasicMachineAccess) machine).neikit$getAllInputs());
        List<FluidStack> fluids = new ArrayList<>();
        addFluid(fluids, machine.getFillableStack());
        MachineSnapshot.Port port = new MachineSnapshot.Port(pos, MachineSnapshot.BOTH,
                -1, false, items, fluids);
        MachineSnapshot.Process process = open == null && machine.getRecipeMap() != null
                ? process(machine.mProgresstime, machine.mMaxProgresstime, base.isActive() && !machine.isStuttering(),
                        machine.mOutputItems, null, machine.mOutputFluid) : null;
        return new MachineSnapshot(true, false, false, 0, Collections.emptyList(), Collections.singletonList(port),
                machine.getRecipeMap() != null ? machine.getRecipeMap().unlocalizedName : null,
                process);
    }

    private static MachineSnapshot readMulti(MTEMultiBlockBase machine, EntityPlayerMP player, ChunkPosition origin,
            ChunkPosition open) {
        GregTechStructure.Structure shape = open == null && machine.mMachine ? GregTechStructure.shape(machine, origin)
                : GregTechStructure.Structure.EMPTY;
        if (open == null && !MachineProbeNetwork.within(player, origin, MachineProbeNetwork.MAX_DISTANCE)
                && shape.members.stream().noneMatch(pos -> MachineProbeNetwork.within(player, pos, MachineProbeNetwork.MAX_DISTANCE))) {
            return null;
        }
        List<MachineSnapshot.Port> ports = new ArrayList<>();
        boolean ordered = machine instanceof MTEAssemblyLine;
        if (machine.mMachine) {
            Set<ChunkPosition> added = new HashSet<>();
            for (IDualInputHatch hatch : machine.mDualInputHatches) {
                ChunkPosition pos = port(hatch, player, added, ports.size());
                if (pos != null) {
                    readDualInput(hatch, pos, ports, open);
                }
            }
            Set<ChunkPosition> addedFluids = new HashSet<>(added);
            for (int index = 0; index < machine.mInputBusses.size(); index++) {
                MTEHatchInputBus bus = machine.mInputBusses.get(index);
                if (open != null && (bus instanceof MTEHatchInputBusDebug || bus instanceof MTEHatchInputBusCompressed
                        || bus instanceof MTELinkedInputBus)) continue;
                ChunkPosition pos = port(bus, player, added, ports.size());
                if (pos != null) {
                    if (bus instanceof MTEHatchInputBusME) {
                        MTEHatchInputBusME me = (MTEHatchInputBusME) bus;
                        if (open != null) {
                            if (ordered) continue;
                            List<ItemStack> local = new ArrayList<>();
                            if (!pos.equals(open)) addItem(local, me.getStackInSlot(me.getManualSlot()));
                            ports.add(new MachineSnapshot.Port(pos, MachineSnapshot.ITEM, bus.getColor(), false,
                                    local, Collections.emptyList()));
                            continue;
                        }
                        List<ItemStack> networkStock = stockingItems(me, ordered);
                        ports.add(new MachineSnapshot.Port(pos, MachineSnapshot.ITEM, bus.getColor(), false, true,
                                ordered ? index : -1, 0, networkStock, Collections.emptyList()));
                        if (!ordered && ports.size() < MachineProbeNetwork.MAX_PORTS) {
                            List<ItemStack> local = new ArrayList<>();
                            addItem(local, me.getStackInSlot(me.getCircuitSlot()));
                            addItem(local, me.getStackInSlot(me.getManualSlot()));
                            if (!local.isEmpty()) {
                                ports.add(new MachineSnapshot.Port(pos, 0, bus.getColor(), false, false,
                                        MachineSnapshot.STOCKING_LOCAL_SLOTS, 0, local, Collections.emptyList()));
                            }
                        }
                    } else {
                        List<ItemStack> items = new ArrayList<>();
                        if (open != null) {
                            if (!pos.equals(open)) physicalItems(items, bus, ordered);
                        } else if (ordered) {
                            addItem(items, bus.getFirstStack());
                        } else {
                            addItems(items, bus.getRealInventory());
                        }
                        ports.add(new MachineSnapshot.Port(pos, MachineSnapshot.ITEM, bus.getColor(), false, false,
                                ordered ? index : -1, 0, items, Collections.emptyList()));
                    }
                }
            }
            for (int index = 0; index < machine.mInputHatches.size(); index++) {
                MTEHatchInput hatch = machine.mInputHatches.get(index);
                if (hatch instanceof MTEHatchSolidifier || open != null
                        && (hatch instanceof MTEHatchInputME || hatch instanceof MTEHatchInputDebug)) {
                    continue;
                }
                IGregTechTileEntity base = hatch == null ? null : hatch.getBaseMetaTileEntity();
                IMetaTileEntity installed = base == null ? null : base.getMetaTileEntity();
                // Some assemblies register a fluid delegate on the installed item bus's tile.
                if (installed != hatch && (!(hatch instanceof MetaTileEntity) || !((MetaTileEntity) hatch).isValid()
                        || !(installed instanceof MTEHatchInputBus)
                        || installed instanceof IDualInputHatch || !machine.mInputBusses.contains(installed))) {
                    continue;
                }
                ChunkPosition pos = port(installed, player, addedFluids, ports.size());
                if (pos != null) {
                    added.add(pos);
                    List<FluidStack> fluids = new ArrayList<>();
                    int tanks = 1;
                    if (hatch instanceof MTEHatchMultiInput) {
                        MTEHatchMultiInput input = (MTEHatchMultiInput) hatch;
                        if (ordered) {
                            addFluid(fluids, input.getFluid());
                        } else {
                            FluidStack[] stored = input.getStoredFluid();
                            tanks = stored.length;
                            addFluids(fluids, stored);
                        }
                    } else if (hatch instanceof MTEHatchInputME) {
                        FluidTankInfo[] tankInfo = hatch.getTankInfo(ForgeDirection.UNKNOWN);
                        if (tankInfo != null) {
                            for (FluidTankInfo tank : tankInfo) {
                                if (tank != null) {
                                    addFluid(fluids, tank.fluid);
                                }
                            }
                        }
                        if (ordered && fluids.size() > 1 && fluids.stream().anyMatch(fluid -> !fluid.isFluidEqual(fluids.get(0)))) {
                            fluids.clear();
                        }
                        tanks = 0;
                    } else if (hatch instanceof MTEHatchInputDebug) {
                        for (FluidStack fluid : ((MTEHatchInputDebug) hatch).getFluidList()) {
                            if (fluid != null) {
                                addFluid(fluids, new FluidStack(fluid, Integer.MAX_VALUE));
                            }
                        }
                    } else {
                        addFluid(fluids, hatch.getFillableStack());
                    }
                    ports.add(new MachineSnapshot.Port(pos, MachineSnapshot.FLUID, hatch.getColor(), false,
                            hatch instanceof MTEHatchInputME, ordered ? index : -1, tanks, Collections.emptyList(), fluids));
                }
            }
            if (machine instanceof MTESteamMultiBlockBase<?>) {
                MTESteamMultiBlockBase<?> steam = (MTESteamMultiBlockBase<?>) machine;
                for (MTEHatchSteamBusInput bus : steam.mSteamInputs) {
                    ChunkPosition pos = port(bus, player, added, ports.size());
                    if (pos != null) {
                        List<ItemStack> items = new ArrayList<>();
                        IGregTechTileEntity base = bus.getBaseMetaTileEntity();
                        for (int i = 0; !pos.equals(open) && i < base.getSizeInventory(); i++) {
                            if (open != null && i == bus.getCircuitSlot()) continue;
                            addItem(items, base.getStackInSlot(i));
                        }
                        ports.add(new MachineSnapshot.Port(pos, MachineSnapshot.ITEM, bus.getColor(), false, items, Collections.emptyList()));
                    }
                }
                for (MTEHatchCustomFluidBase hatch : steam.mSteamInputFluids) {
                    ChunkPosition pos = port(hatch, player, added, ports.size());
                    if (pos != null) {
                        List<FluidStack> fluids = new ArrayList<>();
                        addFluid(fluids, hatch.getFillableStack());
                        ports.add(new MachineSnapshot.Port(pos, MachineSnapshot.FLUID, hatch.getColor(), false, Collections.emptyList(), fluids));
                    }
                }
            }
            ItemStack controllerInput = machine.getControllerSlot();
            if (!ordered && ports.size() < MachineProbeNetwork.MAX_PORTS && (controllerInput != null || origin.equals(open))
                    && ((GregTechMultiblockAccess) machine).neikit$canUseControllerSlotForRecipe()) {
                ports.add(new MachineSnapshot.Port(origin, 0, -1, false, false, MachineSnapshot.CONTROLLER_SLOT, 0,
                        origin.equals(open) ? Collections.emptyList() : Collections.singletonList(controllerInput.copy()),
                        Collections.emptyList()));
            }
        }
        MachineSnapshot.Process process = open == null && machine.mMachine && machine.getRecipeMap() != null
                ? process(machine.mProgresstime, machine.mMaxProgresstime, machine.getBaseMetaTileEntity().isActive(),
                        machine.mOutputItems, machine.mOutputFluids, null) : null;
        return new MachineSnapshot(machine.mMachine, machine.isInputSeparationEnabled(), ordered, shape.version, shape.members,
                ports, machine.getRecipeMap() != null ? machine.getRecipeMap().unlocalizedName : null,
                process);
    }

    private static MachineSnapshot.Process process(int elapsed, int duration, boolean running,
            ItemStack[] pendingItems, FluidStack[] pendingFluids, FluidStack singleFluid) {
        if (duration <= 0 || elapsed > duration) return null;
        List<ItemStack> items = new ArrayList<>();
        List<FluidStack> fluids = new ArrayList<>();
        addItems(items, pendingItems);
        addFluids(fluids, pendingFluids);
        addFluid(fluids, singleFluid);
        return items.isEmpty() && fluids.isEmpty() ? null
                : new MachineSnapshot.Process(Math.max(0, elapsed), duration, running && elapsed >= 0, items, fluids);
    }

    private static void physicalItems(List<ItemStack> items, MTEHatchInputBus bus, boolean ordered) {
        ItemStack[] inventory = bus.getRealInventory();
        int first = MachineWindow.hasManualMoldSlots(bus) ? bus.getCircuitSlot() + 1 : 0;
        for (int slot = first; slot < inventory.length && items.size() < MachineProbeNetwork.MAX_STACKS; slot++) {
            if (!MachineWindow.GregTech.itemSlot(bus, slot)) continue;
            addItem(items, inventory[slot]);
            if (ordered && !items.isEmpty()) break;
        }
    }

    private static void readDualInput(IDualInputHatch hatch, ChunkPosition pos, List<MachineSnapshot.Port> ports,
            ChunkPosition open) {
        if (open != null && hatch instanceof IDualInputHatchWithPattern) {
            if (hatch instanceof MTEHatchInputBus) readManualSlots((MTEHatchInputBus) hatch, pos, ports, open);
            return;
        }
        int kinds = hatch.supportsFluids() ? MachineSnapshot.BOTH : MachineSnapshot.ITEM;
        int tankCount = 0;
        if (kinds == MachineSnapshot.BOTH && !(hatch instanceof IDualInputHatchWithPattern)) {
            FluidTankInfo[] tanks = hatch.getTankInfo(ForgeDirection.UNKNOWN);
            if (tanks != null) {
                for (FluidTankInfo tank : tanks) {
                    if (tank != null && tank.capacity > 0) {
                        tankCount++;
                    }
                }
            }
        }
        ItemStack[] shared = hatch.getSharedItems();
        Iterator<? extends IDualInputInventory> inventories = hatch.inventories();
        while (inventories.hasNext() && ports.size() < MachineProbeNetwork.MAX_PORTS) {
            IDualInputInventory inventory = inventories.next();
            boolean direct = tankCount > 0 && !(inventory instanceof IDualInputInventoryWithPattern);
            if (open != null && !direct) continue;
            boolean empty = inventory.isEmpty();
            if (empty && !direct) {
                continue;
            }
            List<ItemStack> items = new ArrayList<>();
            List<FluidStack> fluids = new ArrayList<>();
            if (open == null) addItems(items, shared);
            if (!empty) {
                if (!pos.equals(open)) addItems(items, inventory.getItemInputs());
                addFluids(fluids, inventory.getFluidInputs());
            }
            // A directly loadable dual hatch is still an independent recipe input group.
            ports.add(new MachineSnapshot.Port(pos, kinds, hatch.getBaseMetaTileEntity().getColorization(), true, false,
                    direct ? MachineSnapshot.DIRECT_DUAL_INPUT : -1, direct ? tankCount : 0, items, fluids));
        }
    }

    private static void readManualSlots(MTEHatchInputBus bus, ChunkPosition pos, List<MachineSnapshot.Port> ports,
            ChunkPosition open) {
        List<ItemStack> items = new ArrayList<>();
        List<FluidStack> fluids = new ArrayList<>();
        int tanks = 0;
        if (MachineWindow.hasManualMoldSlots(bus)) {
            physicalItems(items, bus, false);
        } else if (bus.getClass().getName().equals("reobf.proghatches.gt.metatileentity.DualInputHatch")) {
            if (!pos.equals(open)) physicalItems(items, bus, false);
            FluidTankInfo[] info = bus.getTankInfo(ForgeDirection.UNKNOWN);
            if (info != null) {
                tanks = info.length;
                for (FluidTankInfo tank : info) if (tank != null) addFluid(fluids, tank.fluid);
            }
        } else return;
        ports.add(new MachineSnapshot.Port(pos, tanks == 0 ? MachineSnapshot.ITEM : MachineSnapshot.BOTH,
                bus.getColor(), true, false, MachineSnapshot.DIRECT_DUAL_INPUT, tanks, items, fluids));
    }

    private static List<ItemStack> stockingItems(MTEHatchInputBusME bus, boolean ordered) {
        List<ItemStack> stock = new ArrayList<>();
        if (!bus.isAllowedToWork()) {
            return stock;
        }
        try {
            AENetworkProxy proxy = bus.getProxy();
            IMEMonitor<IAEItemStack> inventory = proxy.getStorage().getItemInventory();
            MachineSource source = new MachineSource((IActionHost) bus.getBaseMetaTileEntity());
            int slotCount = bus.getSizeInventory();
            for (int i = 0; i < slotCount && stock.size() < MachineProbeNetwork.MAX_STACKS; i++) {
                ItemStack item = bus.getSlotConfig(i);
                if (item == null) {
                    continue;
                }
                IAEItemStack request = AEItemStack.create(item);
                request.setStackSize(Integer.MAX_VALUE);
                IAEItemStack available = inventory.extractItems(request, Actionable.SIMULATE, source);
                if (available != null) {
                    addItem(stock, available.getItemStack());
                }
            }
        } catch (GridAccessException ignored) {
            return Collections.emptyList();
        }
        if (ordered && stock.size() > 1 && stock.stream().anyMatch(item -> !item.isItemEqual(stock.get(0))
                || !ItemStack.areItemStackTagsEqual(item, stock.get(0)))) {
            stock.clear();
        }
        return stock;
    }

    private static boolean accessible(IGregTechTileEntity base, EntityPlayerMP player) {
        IMetaTileEntity meta = base.getMetaTileEntity();
        return meta != null && meta.isAccessAllowed(player)
                && (!(base instanceof BaseMetaTileEntity) || !((BaseMetaTileEntity) base).privateAccess()
                        || player.getUniqueID().equals(base.getOwnerUuid()));
    }

    private static ChunkPosition port(IMetaTileEntity hatch, EntityPlayerMP player, Set<ChunkPosition> added, int count) {
        if (hatch == null || count >= MachineProbeNetwork.MAX_PORTS) {
            return null;
        }
        IGregTechTileEntity base = hatch.getBaseMetaTileEntity();
        World world = player.worldObj;
        if (!(base instanceof TileEntity) || ((TileEntity) base).isInvalid() || base.getMetaTileEntity() != hatch
                || base.getWorld() != world || !world.getChunkProvider().chunkExists(base.getXCoord() >> 4, base.getZCoord() >> 4)
                || !accessible(base, player)) {
            return null;
        }
        ChunkPosition pos = new ChunkPosition(base.getXCoord(), base.getYCoord(), base.getZCoord());
        return added.add(pos) ? pos : null;
    }

    private static void addItems(List<ItemStack> result, ItemStack[] stacks) {
        if (stacks != null) {
            Arrays.stream(stacks).forEach(stack -> addItem(result, stack));
        }
    }

    private static void addFluids(List<FluidStack> result, FluidStack[] stacks) {
        if (stacks != null) {
            Arrays.stream(stacks).forEach(stack -> addFluid(result, stack));
        }
    }

    private static void addItem(List<ItemStack> result, ItemStack stack) {
        if (stack != null && stack.stackSize > 0 && result.size() < MachineProbeNetwork.MAX_STACKS) {
            result.add(stack.copy());
        }
    }

    private static void addFluid(List<FluidStack> result, FluidStack stack) {
        if (stack != null && stack.amount > 0 && result.size() < MachineProbeNetwork.MAX_STACKS) {
            result.add(stack.copy());
        }
    }
}
