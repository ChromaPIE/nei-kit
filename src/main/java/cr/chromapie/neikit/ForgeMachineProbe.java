package cr.chromapie.neikit;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.ISidedInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityFurnace;
import net.minecraft.world.ChunkPosition;
import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.FluidTankInfo;
import net.minecraftforge.fluids.IFluidHandler;

final class ForgeMachineProbe {
    private ForgeMachineProbe() {}

    static MachineSnapshot window(IFluidHandler tanks, ChunkPosition pos) {
        return snapshot(pos, MachineSnapshot.BOTH, Collections.emptyList(), fluids(tanks));
    }

    static MachineSnapshot read(TileEntity tile, EntityPlayerMP player, ChunkPosition pos) {
        if (tile instanceof TileEntityFurnace) {
            ItemStack input = ((TileEntityFurnace) tile).getStackInSlot(0);
            List<ItemStack> items = input == null ? Collections.emptyList() : Collections.singletonList(input.copy());
            return snapshot(pos, MachineSnapshot.ITEM, items, Collections.emptyList());
        }
        if (!(tile instanceof ISidedInventory)) {
            return tile instanceof IFluidHandler
                    ? snapshot(pos, MachineSnapshot.FLUID, Collections.emptyList(), fluids((IFluidHandler) tile)) : null;
        }
        ISidedInventory inventory = (ISidedInventory) tile;
        if (!inventory.isUseableByPlayer(player)) {
            return null;
        }
        List<ItemStack> items = new ArrayList<>();
        Set<Integer> added = new HashSet<>();
        for (ForgeDirection side : ForgeDirection.VALID_DIRECTIONS) {
            int[] slots = inventory.getAccessibleSlotsFromSide(side.ordinal());
            if (slots == null) {
                continue;
            }
            for (int slot : slots) {
                if (slot < 0 || slot >= inventory.getSizeInventory() || added.contains(slot)
                        || items.size() >= MachineProbeNetwork.MAX_STACKS) {
                    continue;
                }
                ItemStack stack = inventory.getStackInSlot(slot);
                if (stack != null && inventory.canInsertItem(slot, stack, side.ordinal())) {
                    items.add(stack.copy());
                    added.add(slot);
                }
            }
        }
        if (!(tile instanceof IFluidHandler)) {
            return snapshot(pos, MachineSnapshot.ITEM, items, Collections.emptyList());
        }
        return snapshot(pos, MachineSnapshot.ITEM | MachineSnapshot.FLUID, items, fluids((IFluidHandler) tile));
    }

    private static List<FluidStack> fluids(IFluidHandler tanks) {
        Map<FluidStack, FluidStack> amounts = new HashMap<>();
        for (ForgeDirection side : ForgeDirection.VALID_DIRECTIONS) {
            FluidTankInfo[] info = tanks.getTankInfo(side);
            if (info == null) {
                continue;
            }
            Map<FluidStack, FluidStack> sideAmounts = new HashMap<>();
            for (FluidTankInfo tank : info) {
                if (tank != null && tank.fluid != null && tanks.canFill(side, tank.fluid.getFluid())
                        && sideAmounts.size() < MachineProbeNetwork.MAX_STACKS) {
                    sideAmounts.merge(tank.fluid, tank.fluid.copy(), (first, second) -> {
                        first.amount = (int) Math.min(Integer.MAX_VALUE, (long) first.amount + second.amount);
                        return first;
                    });
                }
            }
            // A tank can be exposed on several faces. A face is not another supply.
            sideAmounts.forEach((fluid, amount) -> {
                if (amounts.size() < MachineProbeNetwork.MAX_STACKS || amounts.containsKey(fluid)) {
                    amounts.merge(fluid, amount, (a, b) -> a.amount >= b.amount ? a : b);
                }
            });
        }
        return new ArrayList<>(amounts.values());
    }

    private static MachineSnapshot snapshot(ChunkPosition pos, int kinds, List<ItemStack> items, List<FluidStack> fluids) {
        MachineSnapshot.Port port = new MachineSnapshot.Port(pos, kinds, -1, false, items, fluids);
        return new MachineSnapshot(true, false, Collections.emptyList(), Collections.singletonList(port));
    }
}
