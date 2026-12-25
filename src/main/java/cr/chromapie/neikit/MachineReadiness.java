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
        Plan.Status status = best.hadShortfall || step.status == Plan.Status.STAGED
                ? readiness(best.shortfall > 0, best.staged > 0) : step.status;
        return new Result(status, best.routes());
    }

    private static Result orderedInputs(Plan.Step step, List<MachineSnapshot.Port> ports) {
        if (step.orderedInputs.isEmpty()) {
            return new Result(step.status, Collections.emptyMap());
        }
        Map<ChunkPosition, Integer> routes = new LinkedHashMap<>();
        Map<Demand, Long> missing = new LinkedHashMap<>();
        List<Supply> networkUsed = new ArrayList<>();
        boolean waiting = false;
        for (OrderedInput input : step.orderedInputs) {
            MachineSnapshot.Port port = ports.stream().filter(p -> p.canRoute(input.kind) && p.index == input.index)
                    .findFirst().orElse(null);
            long requested = input.perCraft == 0 ? 1 : input.perCraft * step.crafts;
            long loaded = port == null ? 0 : input.loaded(port, requested, networkUsed);
            if (loaded < requested) {
                if (port == null) {
                    waiting = true;
                } else {
                    routes.merge(port.pos, input.kind, (left, right) -> left | right);
                }
                Demand demand = step.machineDemands.stream().filter(input::isOriginal).findFirst()
                        .orElseGet(() -> step.machineDemands.stream().filter(input::matches).findFirst().orElse(null));
                if (input.perCraft == 0 || demand == null) {
                    waiting = true;
                } else {
                    missing.merge(demand, requested - loaded, Long::sum);
                }
            }
        }
        boolean staged = false;
        for (Map.Entry<Demand, Long> shortage : missing.entrySet()) {
            Demand demand = shortage.getKey();
            if (shortage.getValue() > demand.requested - demand.shortfall) {
                waiting = true;
            }
            if (shortage.getValue() > demand.requested - demand.shortfall - demand.staged) staged = true;
        }
        return new Result(readiness(waiting, staged), routes);
    }

    private static Plan.Status readiness(boolean waiting, boolean staged) {
        if (waiting) return Plan.Status.WAITING;
        return staged ? Plan.Status.STAGED : Plan.Status.READY;
    }

    static final class OrderedInput {
        final int kind;
        final int index;
        final long perCraft;
        final ItemStack item;
        final FluidStack fluid;
        final List<ItemStack> alternatives;

        OrderedInput(int index, ItemStack item, List<ItemStack> alternatives) {
            kind = MachineSnapshot.ITEM;
            this.index = index;
            this.item = item;
            fluid = null;
            this.alternatives = alternatives;
            perCraft = item.stackSize;
        }

        OrderedInput(int index, FluidStack fluid) {
            kind = MachineSnapshot.FLUID;
            this.index = index;
            item = null;
            this.fluid = fluid;
            alternatives = Collections.emptyList();
            perCraft = fluid.amount;
        }

        boolean isOriginal(Demand demand) {
            return item == null ? demand.originalFluid != null && fluid.isFluidEqual(demand.originalFluid)
                    : demand.originalItem != null && item.isItemEqual(demand.originalItem)
                            && ItemStack.areItemStackTagsEqual(item, demand.originalItem);
        }

        boolean matches(Demand demand) {
            return item == null ? demand.matches(fluid) : demand.matches(item) || alternatives.stream().anyMatch(demand::matches);
        }

        long loaded(MachineSnapshot.Port port, long requested, List<Supply> networkUsed) {
            if (item == null && !port.fluids.isEmpty() && fluid.isFluidEqual(port.fluids.get(0))) {
                FluidStack stock = port.fluids.get(0);
                return used(port, new Supply(null, stock, stock.amount, port.networked), requested, networkUsed);
            }
            if (item != null && !port.items.isEmpty()) {
                ItemStack stock = port.items.get(0);
                for (ItemStack variant : alternatives) {
                    if (variant != null && NEIClientUtils.areStacksSameTypeCraftingWithNBT(variant, stock)) {
                        if (variant.stackSize == 0) {
                            return requested;
                        }
                        long consumed = used(port, new Supply(stock, null, stock.stackSize, port.networked),
                                perCraft == 0 ? 1 : requested / perCraft * variant.stackSize, networkUsed);
                        return perCraft == 0 ? consumed : consumed / variant.stackSize * perCraft
                                + consumed % variant.stackSize * perCraft / variant.stackSize;
                    }
                }
            }
            return 0;
        }

        private static long used(MachineSnapshot.Port port, Supply stock, long requested, List<Supply> networkUsed) {
            if (!port.networked) {
                return Math.min(requested, stock.remaining);
            }
            for (Supply existing : networkUsed) {
                if (stock.sameResource(existing)) {
                    long consumed = Math.min(requested, Math.max(0, stock.remaining - existing.remaining));
                    existing.remaining += consumed;
                    return consumed;
                }
            }
            stock.remaining = Math.min(requested, stock.remaining);
            networkUsed.add(stock);
            return stock.remaining;
        }
    }

    static List<List<MachineSnapshot.Port>> groups(MachineSnapshot machine) {
        List<List<MachineSnapshot.Port>> groups = new ArrayList<>();
        List<MachineSnapshot.Port> standard = new ArrayList<>();
        Set<Integer> colors = new LinkedHashSet<>();
        for (MachineSnapshot.Port port : machine.ports) {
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
            List<MachineSnapshot.Port> shared = new ArrayList<>();
            List<MachineSnapshot.Port> itemBuses = new ArrayList<>();
            for (MachineSnapshot.Port port : standard) {
                if (port.color != -1 && port.color != color) {
                    continue;
                }
                if (machine.separated && port.kinds == 0 && port.index == MachineSnapshot.STOCKING_LOCAL_SLOTS) {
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
                    for (MachineSnapshot.Port port : standard) {
                        if (port.index == MachineSnapshot.STOCKING_LOCAL_SLOTS && itemBus.pos.equals(port.pos)) {
                            group.add(port);
                        }
                    }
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
        final long staged;
        final ItemStack originalItem;
        final FluidStack originalFluid;

        Demand(List<ItemStack> items, List<FluidStack> fluids, long requested, long shortfall) {
            this.items.addAll(items);
            this.fluids.addAll(fluids);
            originalItem = items.isEmpty() ? null : items.get(0);
            originalFluid = fluids.isEmpty() ? null : fluids.get(0);
            this.requested = requested;
            this.shortfall = shortfall;
            this.staged = 0;
        }

        Demand(BookmarkItem ingredient, long requested, long shortfall, long staged) {
            this.requested = ingredient.getStackSize(requested);
            this.shortfall = ingredient.getStackSize(shortfall);
            this.staged = Math.max(0, Math.min(this.requested - this.shortfall, ingredient.getStackSize(staged)));
            originalFluid = StackInfo.isFluidDisplayItem(ingredient.itemStack) ? StackInfo.getFluid(ingredient.itemStack) : null;
            originalItem = originalFluid == null ? ingredient.itemStack : null;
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
            return stack != null && items.stream().anyMatch(item -> NEIClientUtils.areStacksSameTypeCraftingWithNBT(item, stack));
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
        private int routedDemands;
        private final double shortfall;
        private final double staged;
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
            double stored = 0;
            for (int i = 0; i < demands.size(); i++) {
                long required = demands.get(i).staged;
                if (required > 0) stored += (double) (required - allocation.satisfy(i, required)) / required;
            }
            staged = stored;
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
            if (staged != other.staged) {
                return staged < other.staged;
            }
            if (loading != other.loading) {
                return loading < other.loading;
            }
            routes();
            other.routes();
            return routedDemands > other.routedDemands;
        }

        Map<ChunkPosition, Integer> routes() {
            if (routes != null) {
                return routes;
            }
            Map<ChunkPosition, Integer> byPosition = new LinkedHashMap<>();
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
                    if (!port.canRoute(kind)) {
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
                    routedDemands++;
                    byPosition.merge(best.pos, kind, (left, right) -> left | right);
                    if (kind == MachineSnapshot.FLUID && score == 2) {
                        plannedFluids.computeIfAbsent(best.pos, key -> new ArrayList<>()).add(demand.fluids.get(0));
                    }
                }
            }
            routes = byPosition;
            return routes;
        }
    }

    private static void addSupply(List<Supply> supplies, Supply stock) {
        if (stock.networked) {
            for (Supply other : supplies) {
                if (other.networked && stock.sameResource(other)) {
                    other.remaining = Math.max(other.remaining, stock.remaining);
                    return;
                }
            }
        }
        supplies.add(stock);
    }

    static final class Supply {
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

        boolean sameResource(Supply other) {
            return fluid != null ? other.fluid != null && fluid.isFluidEqual(other.fluid)
                    : other.item != null && item.isItemEqual(other.item) && ItemStack.areItemStackTagsEqual(item, other.item);
        }
    }

    static final class Allocation {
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
            return satisfy(demand, required, supplies.size());
        }

        long satisfy(int demand, long required, int supplyLimit) {
            long allocated = 0;
            while (allocated < required) {
                long moved = move(demand, required - allocated, new boolean[supplyLimit]);
                if (moved == 0) {
                    break;
                }
                allocated += moved;
            }
            return allocated;
        }

        // Reassign a shared alternative when another slot needs the only compatible stack.
        private long move(int demand, long amount, boolean[] visited) {
            for (int stock = 0; stock < visited.length; stock++) {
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
