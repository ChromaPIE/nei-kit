package cr.chromapie.neikit;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.ChunkPosition;
import net.minecraftforge.fluids.FluidStack;

import gregtech.api.interfaces.metatileentity.IMetaTileEntity;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEBasicMachine;
import gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase;
import gregtech.api.metatileentity.implementations.MTEHatchInput;
import gregtech.api.metatileentity.implementations.MTEHatchInputBus;
import gregtech.api.metatileentity.implementations.MTEHatchInputDebug;
import gregtech.api.metatileentity.implementations.MTEHatchMultiInput;
import gregtech.api.metatileentity.implementations.MTEMultiBlockBase;
import gregtech.common.tileentities.machines.IDualInputHatch;
import gregtech.common.tileentities.machines.IDualInputInventory;
import gregtech.common.tileentities.machines.MTEHatchInputBusME;
import gregtech.common.tileentities.machines.MTEHatchInputME;
import gregtech.common.tileentities.machines.multi.MTEAssemblyLine;
import gtPlusPlus.xmod.gregtech.api.metatileentity.implementations.MTEHatchSolidifier;
import org.joml.Vector3f;

final class GregTechMachineProbe {
    private GregTechMachineProbe() {}

    static boolean isGregTech(TileEntity tile) {
        return tile instanceof IGregTechTileEntity;
    }

    static boolean isController(TileEntity tile) {
        return tile instanceof IGregTechTileEntity
                && ((IGregTechTileEntity) tile).getMetaTileEntity() instanceof MTEMultiBlockBase;
    }

    static boolean mightReach(TileEntity tile, EntityPlayer player, int radius) {
        if (!isController(tile)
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
        IGregTechTileEntity base = (IGregTechTileEntity) tile;
        if (!accessible(base, player)) {
            return null;
        }
        IMetaTileEntity meta = base.getMetaTileEntity();
        if (meta instanceof MTEMultiBlockBase) {
            return readMulti((MTEMultiBlockBase) meta, player, pos);
        }
        if (!(meta instanceof MTEBasicMachine) || !MachineProbeNetwork.within(player, pos, MachineProbeNetwork.MAX_DISTANCE)) {
            return null;
        }
        MTEBasicMachine machine = (MTEBasicMachine) meta;
        List<ItemStack> items = new ArrayList<>();
        for (int i = 0; i < machine.mInputSlotCount; i++) {
            addItem(items, machine.getStackInSlot(machine.getInputSlot() + i));
        }
        if (machine.allowSelectCircuit()) {
            addItem(items, machine.getStackInSlot(machine.getCircuitSlot()));
        }
        List<FluidStack> fluids = new ArrayList<>();
        addFluid(fluids, machine.getFillableStack());
        MachineSnapshot.Port port = new MachineSnapshot.Port(pos, MachineSnapshot.ITEM | MachineSnapshot.FLUID,
                -1, false, items, fluids);
        return new MachineSnapshot(true, false, Collections.emptyList(), Collections.singletonList(port));
    }

    private static MachineSnapshot readMulti(MTEMultiBlockBase machine, EntityPlayerMP player, ChunkPosition origin) {
        GregTechStructure.Structure shape = machine.mMachine ? GregTechStructure.shape(machine, origin)
                : GregTechStructure.Structure.EMPTY;
        if (!MachineProbeNetwork.within(player, origin, MachineProbeNetwork.MAX_DISTANCE)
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
                    IDualInputInventory inventory = hatch.getFirstNonEmptyInventory().orElse(null);
                    List<ItemStack> items = new ArrayList<>();
                    List<FluidStack> fluids = new ArrayList<>();
                    if (inventory != null) {
                        addItems(items, hatch.getSharedItems());
                        addItems(items, inventory.getItemInputs());
                        addFluids(fluids, inventory.getFluidInputs());
                    }
                    ports.add(new MachineSnapshot.Port(pos, MachineSnapshot.ITEM | (hatch.supportsFluids() ? MachineSnapshot.FLUID : 0),
                            hatch.getBaseMetaTileEntity().getColorization(), true, items, fluids));
                }
            }
            for (int index = 0; index < machine.mInputBusses.size(); index++) {
                MTEHatchInputBus bus = machine.mInputBusses.get(index);
                ChunkPosition pos = port(bus, player, added, ports.size());
                if (pos != null) {
                    List<ItemStack> items = new ArrayList<>();
                    boolean networked = bus instanceof MTEHatchInputBusME;
                    if (ordered && !networked) {
                        addItem(items, bus.getBaseMetaTileEntity().getStackInSlot(0));
                    } else if (!networked) {
                        addItems(items, bus.getRealInventory());
                    } else {
                        IGregTechTileEntity base = bus.getBaseMetaTileEntity();
                        for (int slot = 0; slot < base.getSizeInventory(); slot++) {
                            addItem(items, base.getStackInSlot(slot));
                        }
                    }
                    ports.add(new MachineSnapshot.Port(pos, MachineSnapshot.ITEM, bus.getColor(), false, networked,
                            ordered ? index : -1, 0, items, Collections.emptyList()));
                }
            }
            for (int index = 0; index < machine.mInputHatches.size(); index++) {
                MTEHatchInput hatch = machine.mInputHatches.get(index);
                if (hatch instanceof MTEHatchSolidifier) {
                    continue;
                }
                ChunkPosition pos = port(hatch, player, added, ports.size());
                if (pos != null) {
                    List<FluidStack> fluids = new ArrayList<>();
                    int tanks = 1;
                    if (hatch instanceof MTEHatchMultiInput) {
                        FluidStack[] stored = ((MTEHatchMultiInput) hatch).getStoredFluid();
                        if (stored != null) {
                            tanks = stored.length;
                            addFluids(fluids, stored);
                        }
                    } else if (hatch instanceof MTEHatchInputME) {
                        addFluids(fluids, ((MTEHatchInputME) hatch).getStoredFluids());
                        tanks = fluids.size();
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
        }
        return new MachineSnapshot(machine.mMachine, machine.isInputSeparationEnabled(), ordered, shape.version, shape.members, ports);
    }

    private static boolean accessible(IGregTechTileEntity base, EntityPlayerMP player) {
        return !(base instanceof BaseMetaTileEntity) || !((BaseMetaTileEntity) base).privateAccess()
                || player.getUniqueID().equals(base.getOwnerUuid())
                || player.getCommandSenderName().equalsIgnoreCase(base.getOwnerName());
    }

    private static ChunkPosition port(IMetaTileEntity hatch, EntityPlayerMP player, Set<ChunkPosition> added, int count) {
        IGregTechTileEntity base = hatch.getBaseMetaTileEntity();
        if (base == null || count >= MachineProbeNetwork.MAX_PORTS || base.getMetaTileEntity() != hatch
                || !accessible(base, player) || !(base instanceof TileEntity) || ((TileEntity) base).isInvalid()) {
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
