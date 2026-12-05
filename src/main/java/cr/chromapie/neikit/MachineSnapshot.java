package cr.chromapie.neikit;

import java.util.List;

import net.minecraft.item.ItemStack;
import net.minecraft.world.ChunkPosition;
import net.minecraftforge.fluids.FluidStack;

final class MachineSnapshot {
    static final int ITEM = 1;
    static final int FLUID = 2;

    final boolean formed;
    final boolean separated;
    final List<ChunkPosition> structure;
    final List<Port> ports;

    MachineSnapshot(boolean formed, boolean separated, List<ChunkPosition> structure, List<Port> ports) {
        this.formed = formed;
        this.separated = separated;
        this.structure = structure;
        this.ports = ports;
    }

    static final class Port {
        final ChunkPosition pos;
        final int kinds;
        final int color;
        final boolean buffered;
        final List<ItemStack> items;
        final List<FluidStack> fluids;

        Port(ChunkPosition pos, int kinds, int color, boolean buffered, List<ItemStack> items, List<FluidStack> fluids) {
            this.pos = pos;
            this.kinds = kinds;
            this.color = color;
            this.buffered = buffered;
            this.items = items;
            this.fluids = fluids;
        }
    }
}
