package cr.chromapie.neikit;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import net.minecraft.item.ItemStack;
import net.minecraft.world.ChunkPosition;
import net.minecraftforge.fluids.FluidStack;

public final class MachineSnapshot {
    public static final int ITEM = 1;
    public static final int FLUID = 2;
    public static final int BOTH = ITEM | FLUID;
    public static final int STOCKING_LOCAL_SLOTS = -2;
    public static final int CONTROLLER_SLOT = -3;
    public static final int DIRECT_DUAL_INPUT = -4;

    public final boolean formed;
    public final boolean separated;
    public final boolean ordered;
    final int structureVersion;
    final List<ChunkPosition> structure;
    public final List<Port> ports;
    public final String recipeMap;
    final Process process;

    MachineSnapshot(boolean formed, boolean separated, List<ChunkPosition> structure, List<Port> ports) {
        this(formed, separated, false, structure, ports);
    }

    MachineSnapshot(boolean formed, boolean separated, boolean ordered, List<ChunkPosition> structure, List<Port> ports) {
        this(formed, separated, ordered, 0, structure, ports);
    }

    MachineSnapshot(boolean formed, boolean separated, boolean ordered, int structureVersion,
            List<ChunkPosition> structure, List<Port> ports) {
        this(formed, separated, ordered, structureVersion, structure, ports, null);
    }

    MachineSnapshot(boolean formed, boolean separated, boolean ordered, int structureVersion,
            List<ChunkPosition> structure, List<Port> ports, String recipeMap) {
        this(formed, separated, ordered, structureVersion, structure, ports, recipeMap, null);
    }

    MachineSnapshot(boolean formed, boolean separated, boolean ordered, int structureVersion,
            List<ChunkPosition> structure, List<Port> ports, String recipeMap, Process process) {
        this.recipeMap = recipeMap;
        this.process = process;
        this.formed = formed;
        this.separated = separated;
        this.ordered = ordered;
        this.structureVersion = structureVersion;
        this.structure = structure;
        this.ports = ports;
    }

    MachineSnapshot withStructure(List<ChunkPosition> members) {
        return new MachineSnapshot(formed, separated, ordered, structureVersion, members, ports, recipeMap, process);
    }

    MachineSnapshot withOpenItems(ChunkPosition opened, List<ItemStack> items) {
        List<Port> updated = new ArrayList<>(ports.size());
        for (Port port : ports) {
            boolean sharedSlots = port.index == DIRECT_DUAL_INPUT && !port.items.isEmpty();
            if (port.pos.equals(opened) && !sharedSlots && !port.networked && (port.canRoute(ITEM) || port.index == CONTROLLER_SLOT)) {
                List<ItemStack> local = ordered && !items.isEmpty() ? Collections.singletonList(items.get(0)) : items;
                port = new Port(port.pos, port.kinds, port.color, port.buffered, false, port.index, port.fluidSlots,
                        local, port.fluids);
            }
            updated.add(port);
        }
        return new MachineSnapshot(formed, separated, ordered, structureVersion, structure, updated, recipeMap, process);
    }

    boolean sameContents(MachineSnapshot other) {
        if (formed != other.formed || separated != other.separated || ordered != other.ordered
                || !Objects.equals(recipeMap, other.recipeMap)
                || (process == null ? other.process != null : !process.sameContents(other.process))
                || structureVersion != other.structureVersion || ports.size() != other.ports.size()) {
            return false;
        }
        for (int i = 0; i < ports.size(); i++) {
            if (!ports.get(i).sameContents(other.ports.get(i))) {
                return false;
            }
        }
        return true;
    }

    public List<List<Port>> inputGroups(ChunkPosition opened) {
        if (!formed) return Collections.emptyList();
        List<List<Port>> groups = ordered ? Collections.singletonList(ports) : groups();
        if (opened == null) return groups;
        List<List<Port>> matches = new ArrayList<>();
        for (List<Port> group : groups) {
            if (group.stream().anyMatch(port -> port.pos.equals(opened))) matches.add(group);
        }
        return matches;
    }

    private List<List<Port>> groups() {
        List<List<Port>> groups = new ArrayList<>();
        List<Port> standard = new ArrayList<>();
        Set<Integer> colors = new LinkedHashSet<>();
        for (Port port : ports) {
            if (port.buffered) {
                groups.add(Collections.singletonList(port));
            } else {
                standard.add(port);
                if (port.color != -1) {
                    colors.add(port.color);
                }
            }
        }
        if (colors.isEmpty()) {
            colors.add(-1);
        }
        for (int color : colors) {
            List<Port> shared = new ArrayList<>();
            List<Port> itemBuses = new ArrayList<>();
            for (Port port : standard) {
                if (port.color != -1 && port.color != color) {
                    continue;
                }
                if (separated && port.kinds == 0 && port.index == STOCKING_LOCAL_SLOTS) {
                    continue;
                }
                if (separated && port.canRoute(ITEM)) {
                    itemBuses.add(port);
                } else {
                    shared.add(port);
                }
            }
            if (itemBuses.isEmpty()) {
                groups.add(shared);
            } else {
                for (Port itemBus : itemBuses) {
                    List<Port> group = new ArrayList<>(shared);
                    group.add(itemBus);
                    for (Port port : standard) {
                        if (port.index == STOCKING_LOCAL_SLOTS && itemBus.pos.equals(port.pos)) {
                            group.add(port);
                        }
                    }
                    groups.add(group);
                }
            }
        }
        return groups;
    }

    static final class Process {
        final int elapsed;
        final int duration;
        final boolean running;
        final List<ItemStack> items;
        final List<FluidStack> fluids;

        Process(int elapsed, int duration, boolean running, List<ItemStack> items, List<FluidStack> fluids) {
            this.elapsed = elapsed;
            this.duration = duration;
            this.running = running;
            this.items = items;
            this.fluids = fluids;
        }

        double fraction() {
            return (double) elapsed / duration;
        }

        boolean sameContents(Process other) {
            return other != null && elapsed == other.elapsed && duration == other.duration
                    && running == other.running && sameOutputs(other);
        }

        boolean sameOutputs(Process other) {
            return sameStacks(items, fluids, other.items, other.fluids);
        }
    }

    public static final class Port {
        public final ChunkPosition pos;
        public final int kinds;
        public final int color;
        public final boolean buffered;
        public final boolean networked;
        public final int index;
        public final int fluidSlots;
        public final List<ItemStack> items;
        public final List<FluidStack> fluids;

        Port(ChunkPosition pos, int kinds, int color, boolean buffered, List<ItemStack> items, List<FluidStack> fluids) {
            this(pos, kinds, color, buffered, false, -1, 1, items, fluids);
        }

        Port(ChunkPosition pos, int kinds, int color, boolean buffered, boolean networked, int index,
                int fluidSlots, List<ItemStack> items, List<FluidStack> fluids) {
            this.pos = pos;
            this.kinds = kinds;
            this.color = color;
            this.buffered = buffered;
            this.networked = networked;
            this.index = index;
            this.fluidSlots = fluidSlots;
            this.items = items;
            this.fluids = fluids;
        }

        public boolean canRoute(int kind) {
            return (kinds & kind) != 0 && (!buffered || index == DIRECT_DUAL_INPUT);
        }

        private boolean sameContents(Port other) {
            if (!pos.equals(other.pos) || kinds != other.kinds || color != other.color || buffered != other.buffered
                    || networked != other.networked || index != other.index || fluidSlots != other.fluidSlots) {
                return false;
            }
            return sameStacks(items, fluids, other.items, other.fluids);
        }
    }

    private static boolean sameStacks(List<ItemStack> items, List<FluidStack> fluids,
            List<ItemStack> otherItems, List<FluidStack> otherFluids) {
        if (items.size() != otherItems.size() || fluids.size() != otherFluids.size()) return false;
        for (int i = 0; i < items.size(); i++) {
            if (!ItemStack.areItemStacksEqual(items.get(i), otherItems.get(i))) return false;
        }
        for (int i = 0; i < fluids.size(); i++) {
            FluidStack fluid = fluids.get(i);
            FluidStack comparison = otherFluids.get(i);
            if (fluid.amount != comparison.amount || !fluid.isFluidEqual(comparison)) return false;
        }
        return true;
    }
}
