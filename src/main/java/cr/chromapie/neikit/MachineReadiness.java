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
        if (machine.ordered) {
            return orderedInputs(step, machine.ports);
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
        Plan.Status status = best.hadShortfall
                ? best.shortfall == 0 ? Plan.Status.READY : Plan.Status.WAITING : step.status;
        return new Result(status, best.routes());
    }

    private static Result orderedInputs(Plan.Step step, List<MachineSnapshot.Port> ports) {
        Map<Demand, List<OrderedSlot>> slots = new LinkedHashMap<>();
        int itemIndex = 0, fluidIndex = 0;
        for (ItemStack ingredient : step.recipeInputs) {
            if (ingredient == null) {
                continue;
            }
            FluidStack fluid = StackInfo.isFluidDisplayItem(ingredient) ? StackInfo.getFluid(ingredient) : null;
            int kind = fluid == null ? MachineSnapshot.ITEM : MachineSnapshot.FLUID;
            int index = fluid == null ? itemIndex++ : fluidIndex++;
            for (Demand demand : step.machineDemands) {
                if (demand.requested > 0 && (fluid == null ? demand.matches(ingredient) : demand.matches(fluid))) {
                    MachineSnapshot.Port target = null;
                    for (MachineSnapshot.Port port : ports) {
                        if (port.kinds == kind && port.index == index) {
                            target = port;
                            break;
                        }
                    }
                    slots.computeIfAbsent(demand, key -> new ArrayList<>())
                            .add(new OrderedSlot(kind, target, Math.max(0, StackInfo.getAmount(ingredient))));
                    break;
                }
            }
        }
        Map<ChunkPosition, Integer> routes = new LinkedHashMap<>();
        boolean foundShortage = false;
        boolean waiting = false;
        for (Demand demand : step.machineDemands) {
            if (demand.requested == 0) {
                continue;
            }
            List<OrderedSlot> candidates = slots.getOrDefault(demand, Collections.emptyList());
            long recipeQuantity = 0;
            for (OrderedSlot slot : candidates) {
                recipeQuantity += slot.perCraft * step.crafts;
            }
            if (candidates.isEmpty() || (candidates.size() > 1 && recipeQuantity != demand.requested)) {
                return new Result(step.status, Collections.emptyMap());
            }
            long missing = 0;
            for (OrderedSlot slot : candidates) {
                if (slot.port == null) {
                    waiting = true;
                    continue;
                }
                long requested = candidates.size() == 1 ? demand.requested : slot.perCraft * step.crafts;
                long loaded = 0;
                if (slot.kind == MachineSnapshot.ITEM) {
                    for (ItemStack stack : slot.port.items) {
                        if (demand.matches(stack)) {
                            loaded += stack.stackSize;
                        }
                    }
                } else {
                    for (FluidStack fluid : slot.port.fluids) {
                        if (demand.matches(fluid)) {
                            loaded += fluid.amount;
                        }
                    }
                }
                if (loaded < requested) {
                    missing += requested - loaded;
                    routes.merge(slot.port.pos, slot.kind, (left, right) -> left | right);
                }
            }
            if (missing > demand.requested - demand.shortfall) {
                waiting = true;
            }
            foundShortage |= demand.shortfall > 0;
        }
        return new Result(waiting ? Plan.Status.WAITING : foundShortage ? Plan.Status.READY : step.status, routes);
    }

    private static final class OrderedSlot {
        final int kind;
        final MachineSnapshot.Port port;
        final long perCraft;

        OrderedSlot(int kind, MachineSnapshot.Port port, long perCraft) {
            this.kind = kind;
            this.port = port;
            this.perCraft = perCraft;
        }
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

        Demand(List<ItemStack> items, List<FluidStack> fluids, long requested, long shortfall) {
            this.items.addAll(items);
            this.fluids.addAll(fluids);
            this.requested = requested;
            this.shortfall = shortfall;
        }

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
        private Map<ChunkPosition, Integer> routes;

        Choice(List<Demand> demands, List<MachineSnapshot.Port> ports) {
            this.demands = demands;
            this.ports = ports;
            List<Supply> supplies = new ArrayList<>();
            for (MachineSnapshot.Port port : ports) {
                for (ItemStack stack : port.items) {
                    addSupply(supplies, new Supply(stack, null, stack.stackSize, port.networked));
                }
                for (FluidStack stack : port.fluids) {
                    addSupply(supplies, new Supply(null, stack, stack.amount, port.networked));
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
            if (shortfall != other.shortfall) {
                return shortfall < other.shortfall;
            }
            if (loading != other.loading) {
                return loading < other.loading;
            }
            return routes().size() > other.routes().size();
        }

        Map<ChunkPosition, Integer> routes() {
            if (routes != null) {
                return routes;
            }
            Map<ChunkPosition, Integer> routes = new LinkedHashMap<>();
            Map<ChunkPosition, List<FluidStack>> plannedFluids = new LinkedHashMap<>();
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
                        List<FluidStack> reserved = plannedFluids.getOrDefault(port.pos, Collections.emptyList());
                        candidate = port.fluids.stream().anyMatch(demand::matches) || reserved.stream().anyMatch(demand::matches)
                                ? 3 : port.fluidSlots > port.fluids.size() + reserved.size() ? 2 : 0;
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
                    if (kind == MachineSnapshot.FLUID && score == 2) {
                        plannedFluids.computeIfAbsent(best.pos, key -> new ArrayList<>()).add(demand.fluids.get(0));
                    }
                }
            }
            this.routes = routes;
            return this.routes;
        }
    }

    private static void addSupply(List<Supply> supplies, Supply stock) {
        if (stock.networked) {
            for (Supply other : supplies) {
                if (other.networked && (stock.fluid != null
                        ? other.fluid != null && stock.fluid.isFluidEqual(other.fluid)
                        : other.item != null && stock.item.isItemEqual(other.item)
                            && ItemStack.areItemStackTagsEqual(stock.item, other.item))) {
                    other.remaining = Math.max(other.remaining, stock.remaining);
                    return;
                }
            }
        }
        supplies.add(stock);
    }

    private static final class Supply {
        final ItemStack item;
        final FluidStack fluid;
        long remaining;
        final boolean networked;

        Supply(ItemStack item, FluidStack fluid, long remaining, boolean networked) {
            this.item = item;
            this.fluid = fluid;
            this.remaining = remaining;
            this.networked = networked;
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
