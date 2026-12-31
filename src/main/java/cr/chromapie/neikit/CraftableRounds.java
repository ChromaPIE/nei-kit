package cr.chromapie.neikit;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import net.minecraft.item.ItemStack;
import net.minecraftforge.fluids.FluidStack;

import codechicken.nei.NEIClientUtils;
import codechicken.nei.PositionedStack;
import codechicken.nei.bookmark.BookmarkItem;
import codechicken.nei.recipe.Recipe.RecipeId;
import codechicken.nei.recipe.StackInfo;
import cr.chromapie.neikit.MachineReadiness.OrderedInput;
import cr.chromapie.neikit.MachineSnapshot.Port;

final class CraftableRounds {
    private static final int ANY_LANE = -1;
    private final List<Supply> portable = new ArrayList<>();
    private final Map<RecipeId, List<BookmarkItem>> recipes;

    CraftableRounds(List<ItemStack> player, List<ItemStack> staged, List<FluidStack> stagedFluids,
            Map<RecipeId, List<BookmarkItem>> recipes) {
        this.recipes = recipes;
        for (ItemStack item : player) addPortable(item);
        for (ItemStack item : staged) addPortable(item);
        for (FluidStack fluid : stagedFluids) portable.add(new Supply(null, fluid, ANY_LANE, false, false, null));
        portable.sort(Comparator.comparingInt(supply -> supply.item == null ? -1 : supply.unit));
    }

    private void addPortable(ItemStack stack) {
        if (stack != null && stack.stackSize > 0 && !StackInfo.isFluidDisplayItem(stack)) {
            portable.add(new Supply(stack, null, ANY_LANE, true, false, null));
        }
    }

    Map<RecipeId, Long> count(Plan plan, Map<RecipeId, List<Machine>> live) {
        Map<RecipeId, Long> counts = new HashMap<>();
        Map<Object, Long> used = new HashMap<>();
        List<Plan.Step> steps = new ArrayList<>(plan.steps);
        steps.addAll(plan.blocked);
        for (Plan.Step step : steps) {
            if (step.recipe == null || step.crafts == 0) continue;
            Allocation best = null;
            List<Machine> machines = live.get(step.recipe);
            if (machines == null || machines.isEmpty()) machines = Collections.singletonList(Machine.NONE);
            for (Machine machine : machines) {
                Allocation candidate = count(step, machine, used);
                if (candidate != null && (best == null || candidate.rounds > best.rounds)) best = candidate;
                if (best != null && best.rounds == step.crafts) break;
            }
            if (best == null) continue;
            counts.put(step.recipe, best.rounds);
            best.used.forEach((stock, amount) -> used.merge(stock, amount, Long::sum));
        }
        return counts;
    }

    private Allocation count(Plan.Step step, Machine machine, Map<Object, Long> used) {
        List<BookmarkItem> bookmarks = recipes.getOrDefault(step.recipe, Collections.emptyList());
        List<Need> items = new ArrayList<>();
        List<Need> fluids = new ArrayList<>();
        if (machine.ordered && !step.orderedInputs.isEmpty()) {
            for (OrderedInput input : step.orderedInputs) {
                if (input.item != null && input.perCraft == 0
                        && bookmarks.stream().anyMatch(bookmark -> MaterialChain.setting(bookmark)
                                && RecipeForms.matchesItem(bookmark.itemStack, input.item))) continue;
                Need need = new Need(input);
                (input.item == null ? fluids : items).add(need);
            }
        } else {
            Set<Set<String>> setups = new HashSet<>();
            for (BookmarkItem input : bookmarks) {
                boolean fluid = StackInfo.isFluidDisplayItem(input.itemStack);
                if (input.emptyFactor() && (fluid || MaterialChain.setting(input) || !setups.add(input.permutations.keySet()))) continue;
                (fluid ? fluids : items).add(new Need(input, fluid));
            }
        }
        List<Supply> supplies = new ArrayList<>(machine.supplies);
        supplies.addAll(portable);
        long[] available = new long[supplies.size()];
        for (int i = 0; i < supplies.size(); i++) {
            Supply stock = supplies.get(i);
            available[i] = Math.max(0L, stock.amount - used.getOrDefault(stock.key, 0L));
        }
        long high = step.crafts;
        for (Need input : items) high = input.bound(supplies, available, high, false);
        for (Need input : fluids) high = input.bound(supplies, available, high, true);
        long low = 0;
        Allocation best = null;
        while (low < high) {
            long rounds = high - (high - low) / 2;
            Allocation attempt = allocate(rounds, items, fluids, supplies, available);
            if (attempt == null) high = rounds - 1;
            else {
                low = rounds;
                best = attempt;
            }
        }
        return best;
    }

    private static Allocation allocate(long rounds, List<Need> items, List<Need> fluids, List<Supply> supplies, long[] available) {
        StockAllocation solid = new StockAllocation(items.size(), supplies.size(), i -> available[i] / supplies.get(i).unit,
                (i, j) -> items.get(i).matches(supplies.get(j), false) ? available[j] / supplies.get(j).unit : 0);
        for (int i = 0; i < items.size(); i++) {
            long required = items.get(i).required(rounds);
            if (solid.satisfy(i, required) != required) return null;
        }
        long[] remainder = available.clone();
        for (int j = 0; j < supplies.size(); j++) {
            for (int i = 0; i < items.size(); i++) remainder[j] -= solid.assigned(i, j) * supplies.get(j).unit;
        }
        StockAllocation liquid = new StockAllocation(fluids.size(), supplies.size(), j -> supplies.get(j).volume(remainder[j]),
                (i, j) -> fluids.get(i).matches(supplies.get(j), true) ? supplies.get(j).volume(remainder[j]) : 0);
        for (int i = 0; i < fluids.size(); i++) {
            long required = fluids.get(i).required(rounds);
            if (liquid.satisfy(i, required) != required) return null;
        }
        Map<Object, Long> used = new HashMap<>();
        for (int j = 0; j < supplies.size(); j++) {
            Supply stock = supplies.get(j);
            long amount = 0;
            for (int i = 0; i < items.size(); i++) {
                if (items.get(i).perCraft > 0) amount += solid.assigned(i, j) * stock.unit;
            }
            long millibuckets = 0;
            for (int i = 0; i < fluids.size(); i++) millibuckets += liquid.assigned(i, j);
            if (millibuckets > 0) amount += stock.split ? millibuckets : (1 + (millibuckets - 1) / stock.unit) * stock.unit;
            if (amount > 0 && !stock.virtual) used.put(stock.key, amount);
        }
        return new Allocation(rounds, used);
    }

    private static final class Need {
        final BookmarkItem bookmark;
        final OrderedInput ordered;
        final List<FluidStack> fluids;
        final long perCraft;
        final int lane;

        Need(BookmarkItem input, boolean fluid) {
            bookmark = input;
            ordered = null;
            fluids = fluid ? input.permutations.values().stream().map(StackInfo::getFluid).collect(Collectors.toList())
                    : Collections.emptyList();
            perCraft = input.getStackSize(input.getAmount(1));
            lane = ANY_LANE;
        }

        Need(OrderedInput input) {
            bookmark = null;
            ordered = input;
            fluids = input.fluid == null ? Collections.emptyList() : Collections.singletonList(input.fluid);
            perCraft = input.perCraft;
            lane = input.index;
        }

        long required(long crafts) {
            if (perCraft == 0) return 1;
            return bookmark == null ? perCraft * crafts : bookmark.getStackSize(bookmark.getAmount(crafts));
        }

        long bound(List<Supply> supplies, long[] available, long maximum, boolean fluid) {
            long amount = 0;
            for (int i = 0; i < supplies.size(); i++) {
                Supply supply = supplies.get(i);
                if (matches(supply, fluid)) amount += fluid ? supply.volume(available[i]) : available[i] / supply.unit;
            }
            if (amount < required(1)) return 0;
            // Chance-bearing bookmarks have a rounded total, so test their requested count directly.
            if (perCraft == 0 || bookmark != null && bookmark.chance < PositionedStack.CHANCE_FULL) return maximum;
            return Math.min(maximum, amount / perCraft);
        }

        boolean matches(Supply stock, boolean fluid) {
            if (stock.lane != ANY_LANE && lane != stock.lane || stock.virtual && perCraft > 0) return false;
            if (fluid) return stock.content != null && fluids.stream().anyMatch(stock.content::isFluidEqual);
            if (stock.item == null) return false;
            if (ordered != null) {
                return RecipeForms.matchesItem(ordered.item, stock.item)
                        || ordered.alternatives.stream().anyMatch(choice -> RecipeForms.matchesItem(choice, stock.item));
            }
            if (RecipeForms.physicalIngredient(bookmark) || RecipeForms.filled(stock.item)) {
                return bookmark.permutations.values().stream().anyMatch(variant -> RecipeForms.matchesItem(variant, stock.item));
            }
            return bookmark.permutations.values().stream().anyMatch(variant -> NEIClientUtils.areStacksSameTypeCraftingWithNBT(variant, stock.item));
        }
    }

    static final class Machine {
        static final Machine NONE = new Machine(false, Collections.emptyList());
        final boolean ordered;
        final List<Supply> supplies;

        private Machine(boolean ordered, List<Supply> supplies) {
            this.ordered = ordered;
            this.supplies = supplies;
        }

        static Machine group(List<Port> ports, boolean ordered, List<ItemStack> virtualTools, Map<Port, List<Supply>> shared) {
            List<Supply> supplies = new ArrayList<>();
            Set<Object> added = new HashSet<>();
            for (Port port : ports) {
                if (port.networked || port.buffered && port.index != MachineSnapshot.DIRECT_DUAL_INPUT) continue;
                for (Supply supply : shared.computeIfAbsent(port, key -> {
                    List<Supply> stock = new ArrayList<>();
                    int lane = ordered ? port.index : ANY_LANE;
                    for (int i = 0; i < port.items.size(); i++) {
                        stock.add(new Supply(port.items.get(i), null, lane, false, false,
                                Arrays.asList(port.pos, Math.min(port.index, ANY_LANE), MachineSnapshot.ITEM, i)));
                    }
                    for (int i = 0; i < port.fluids.size(); i++) {
                        stock.add(new Supply(null, port.fluids.get(i), lane, false, false,
                                Arrays.asList(port.pos, Math.min(port.index, ANY_LANE), MachineSnapshot.FLUID, i)));
                    }
                    return stock;
                })) {
                    if (added.add(supply.key)) supplies.add(supply);
                }
            }
            if (!ordered) for (ItemStack tool : virtualTools) supplies.add(new Supply(tool, null, ANY_LANE, false, true, null));
            return new Machine(ordered, supplies);
        }
    }

    static final class Supply {
        final Object key;
        final ItemStack item;
        final FluidStack content;
        final int lane;
        final int unit;
        final long amount;
        final boolean virtual;
        final boolean split;

        Supply(ItemStack item, FluidStack fluid, int lane, boolean portable, boolean virtual, Object key) {
            this.key = key == null ? this : key;
            this.item = item;
            content = fluid != null ? fluid : portable && RecipeForms.filled(item) ? StackInfo.getFluid(item) : null;
            this.lane = lane;
            unit = item != null && content != null ? Math.max(1, content.amount) : 1;
            amount = item == null ? fluid.amount : (virtual ? 1L : item.stackSize) * unit;
            this.virtual = virtual;
            split = item == null || portable && content != null && RecipeForms.canShare(item);
        }

        long volume(long available) {
            return content == null ? 0 : available;
        }
    }

    private static final class Allocation {
        final long rounds;
        final Map<Object, Long> used;

        Allocation(long rounds, Map<Object, Long> used) {
            this.rounds = rounds;
            this.used = used;
        }
    }
}
