package cr.chromapie.neikit;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.item.ItemStack;
import net.minecraft.world.ChunkPosition;
import net.minecraftforge.fluids.FluidStack;

import codechicken.nei.NEIClientUtils;
import codechicken.nei.bookmark.BookmarkItem;
import codechicken.nei.recipe.StackInfo;

final class MachineReadiness {
    private MachineReadiness() {}

    static Result evaluate(Plan.Step step, MachineSnapshot machine) {
        if (machine == null || step.machineDemands.isEmpty()) {
            return new Result(machine != null && !machine.formed ? Plan.Status.WAITING : step.status, Collections.emptyMap());
        }
        if (!machine.formed) {
            return new Result(Plan.Status.WAITING, Collections.emptyMap());
        }
        Choice best = null;
        for (List<MachineSnapshot.Port> group : groups(machine)) {
            Choice choice = new Choice(step.machineDemands, group);
            if (best == null || choice.betterThan(best)) {
                best = choice;
            }
        }
        if (best == null) {
            return new Result(step.status, Collections.emptyMap());
        }
        Plan.Status status = best.shortfall >= 0 && best.hadShortfall
                ? best.shortfall == 0 ? Plan.Status.READY : Plan.Status.WAITING : step.status;
        return new Result(status, best.routes());
    }

    private static List<List<MachineSnapshot.Port>> groups(MachineSnapshot machine) {
        List<List<MachineSnapshot.Port>> groups = new ArrayList<>();
        List<MachineSnapshot.Port> standard = new ArrayList<>();
        Set<Integer> colors = new LinkedHashSet<>();
        for (MachineSnapshot.Port port : machine.ports) {
            if (port.buffered) {
                groups.add(Collections.singletonList(port));
            } else {
                standard.add(port);
                colors.add(port.color);
            }
        }
        for (int color : colors) {
            List<MachineSnapshot.Port> shared = new ArrayList<>();
            List<MachineSnapshot.Port> itemBuses = new ArrayList<>();
            for (MachineSnapshot.Port port : standard) {
                if (port.color != -1 && port.color != color) {
                    continue;
                }
                if (machine.separated && (port.kinds & MachineSnapshot.ITEM) != 0) {
                    itemBuses.add(port);
                } else {
                    shared.add(port);
                }
            }
            if (itemBuses.isEmpty()) {
                groups.add(shared);
            } else {
                for (MachineSnapshot.Port itemBus : itemBuses) {
                    List<MachineSnapshot.Port> group = new ArrayList<>(shared);
                    group.add(itemBus);
                    groups.add(group);
                }
            }
        }
        return groups;
    }

    static final class Demand {
        final List<ItemStack> items = new ArrayList<>();
        final List<FluidStack> fluids = new ArrayList<>();
        final long requested;
        final long shortfall;

        Demand(BookmarkItem ingredient, long requested, long shortfall) {
            this.requested = ingredient.getStackSize(requested);
            this.shortfall = ingredient.getStackSize(shortfall);
            for (ItemStack variant : ingredient.permutations.values()) {
                FluidStack fluid = StackInfo.isFluidDisplayItem(variant) ? StackInfo.getFluid(variant) : null;
                if (fluid == null) {
                    items.add(variant);
                } else {
                    fluids.add(fluid);
                }
            }
        }

        boolean matches(ItemStack stack) {
            return items.stream().anyMatch(item -> NEIClientUtils.areStacksSameTypeCraftingWithNBT(item, stack));
        }

        boolean matches(FluidStack stack) {
            return fluids.stream().anyMatch(fluid -> fluid.isFluidEqual(stack));
        }
    }

    static final class Result {
        final Plan.Status status;
        final Map<ChunkPosition, Integer> routes;

        Result(Plan.Status status, Map<ChunkPosition, Integer> routes) {
            this.status = status;
            this.routes = routes;
        }
    }

    private static final class Choice {
        private final List<Demand> demands;
        private final List<MachineSnapshot.Port> ports;
        private final long[] missing;
        private final double shortfall;
        private final double loading;
        private final boolean hadShortfall;

        Choice(List<Demand> demands, List<MachineSnapshot.Port> ports) {
            this.demands = demands;
            this.ports = ports;
            List<Supply> supplies = new ArrayList<>();
            for (MachineSnapshot.Port port : ports) {
                for (ItemStack stack : port.items) {
                    supplies.add(new Supply(stack, null, stack.stackSize));
                }
                for (FluidStack stack : port.fluids) {
                    supplies.add(new Supply(null, stack, stack.amount));
                }
            }
            Allocation allocation = new Allocation(demands, supplies);
            double unmet = 0;
            boolean hadShortage = false;
            for (int i = 0; i < demands.size(); i++) {
                long required = demands.get(i).shortfall;
                if (required > 0) {
                    hadShortage = true;
                    unmet += (double) (required - allocation.satisfy(i, required)) / required;
                }
            }
            shortfall = unmet;
            hadShortfall = hadShortage;
            missing = new long[demands.size()];
            double handling = 0;
            for (int i = 0; i < demands.size(); i++) {
                long needed = demands.get(i).requested;
                long existing = 0;
                for (long assignment : allocation.assigned[i]) {
                    existing += assignment;
                }
                missing[i] = Math.max(0, needed - existing - allocation.satisfy(i, Math.max(0, needed - existing)));
                if (needed > 0) {
                    handling += (double) missing[i] / needed;
                }
            }
            loading = handling;
        }

        boolean betterThan(Choice other) {
            return shortfall < other.shortfall || (shortfall == other.shortfall && loading < other.loading);
        }

        Map<ChunkPosition, Integer> routes() {
            Map<ChunkPosition, Integer> routes = new LinkedHashMap<>();
            for (int i = 0; i < missing.length; i++) {
                if (missing[i] <= 0) {
                    continue;
                }
                Demand demand = demands.get(i);
                int kind = demand.fluids.isEmpty() ? MachineSnapshot.ITEM : MachineSnapshot.FLUID;
                MachineSnapshot.Port best = null;
                int score = 0;
                for (MachineSnapshot.Port port : ports) {
                    if (port.buffered || (port.kinds & kind) == 0) {
                        continue;
                    }
                    int candidate;
                    if (kind == MachineSnapshot.FLUID) {
                        candidate = port.fluids.stream().anyMatch(demand::matches) ? 3 : port.fluids.isEmpty() ? 2 : 0;
                    } else {
                        candidate = port.items.stream().anyMatch(demand::matches) ? 3 : port.items.isEmpty() ? 2 : 1;
                    }
                    if (candidate > score) {
                        best = port;
                        score = candidate;
                    }
                }
                if (best != null) {
                    routes.merge(best.pos, kind, (left, right) -> left | right);
                }
            }
            return routes;
        }
    }

    private static final class Supply {
        final ItemStack item;
        final FluidStack fluid;
        long remaining;

        Supply(ItemStack item, FluidStack fluid, long remaining) {
            this.item = item;
            this.fluid = fluid;
            this.remaining = remaining;
        }
    }

    private static final class Allocation {
        final List<Supply> supplies;
        final long[][] assigned;
        final boolean[][] matches;

        Allocation(List<Demand> demands, List<Supply> supplies) {
            this.supplies = supplies;
            assigned = new long[demands.size()][supplies.size()];
            matches = new boolean[demands.size()][supplies.size()];
            for (int i = 0; i < demands.size(); i++) {
                Demand demand = demands.get(i);
                for (int j = 0; j < supplies.size(); j++) {
                    Supply supply = supplies.get(j);
                    matches[i][j] = supply.item == null ? demand.matches(supply.fluid) : demand.matches(supply.item);
                }
            }
        }

        long satisfy(int demand, long required) {
            long allocated = 0;
            while (allocated < required) {
                long moved = move(demand, required - allocated, new boolean[supplies.size()]);
                if (moved == 0) {
                    break;
                }
                allocated += moved;
            }
            return allocated;
        }

        // Reassign a shared alternative when another slot needs the only compatible stack.
        private long move(int demand, long amount, boolean[] visited) {
            for (int stock = 0; stock < supplies.size(); stock++) {
                if (!matches[demand][stock] || visited[stock]) {
                    continue;
                }
                visited[stock] = true;
                Supply supply = supplies.get(stock);
                long available = Math.min(amount, supply.remaining);
                if (available > 0) {
                    assigned[demand][stock] += available;
                    supply.remaining -= available;
                    return available;
                }
                for (int other = 0; other < assigned.length; other++) {
                    if (other != demand && assigned[other][stock] > 0) {
                        long moved = move(other, Math.min(amount, assigned[other][stock]), visited);
                        if (moved > 0) {
                            assigned[other][stock] -= moved;
                            assigned[demand][stock] += moved;
                            return moved;
                        }
                    }
                }
            }
            return 0;
        }
    }
}
