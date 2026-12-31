package cr.chromapie.neikit;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import net.minecraft.world.ChunkPosition;
import net.minecraftforge.fluids.FluidStack;

import codechicken.nei.bookmark.BookmarkItem;
import codechicken.nei.recipe.Recipe.RecipeId;
import codechicken.nei.recipe.StackInfo;
import cr.chromapie.neikit.MachineReadiness.Demand;
import cr.chromapie.neikit.MachineReadiness.OrderedInput;
import cr.chromapie.neikit.MachineReadiness.Supply;
import cr.chromapie.neikit.MachineSnapshot.Port;

public final class MachineFluids {
    public static final MachineFluids EMPTY = new MachineFluids(Collections.emptyMap());
    final Map<String, List<MachineSnapshot>> machines;
    private final Map<RecipeId, List<OrderedInput>> ordered = new HashMap<>();

    MachineFluids(Map<String, List<MachineSnapshot>> machines) {
        this.machines = machines;
    }

    Claim choose(RecipeId recipe, List<BookmarkItem> inputs, long crafts, List<Withdrawal> reserved,
            List<BookmarkItem> stock, Map<BookmarkItem, Long> used) {
        List<MachineSnapshot> candidates = machines.get(recipe.getHandlerName());
        if (candidates == null) return null;
        List<BookmarkItem> ingredients = new ArrayList<>();
        List<Demand> demands = new ArrayList<>();
        for (BookmarkItem input : inputs) {
            if (input.emptyFactor() || !StackInfo.isFluidDisplayItem(input.itemStack)) continue;
            long requested = input.getAmount(crafts);
            long missing = requested;
            for (BookmarkItem item : stock) {
                if (item.containsItems(input)) missing -= item.getAmount() - used.getOrDefault(item, 0L);
                if (missing <= 0) break;
            }
            ingredients.add(input);
            demands.add(new Demand(input, requested, Math.max(0, missing), 0, 0));
        }
        if (demands.isEmpty()) return null;
        Claim best = null;
        for (MachineSnapshot machine : candidates) {
            if (!machine.formed) continue;
            List<List<Port>> groups = machine.inputGroups(null);
            List<OrderedInput> slots = machine.ordered ? ordered.computeIfAbsent(recipe, GregTechRecipes::orderedInputs) : null;
            for (List<Port> group : groups) {
                Claim claim = new Claim();
                for (Port port : group) {
                    if (!port.canRoute(MachineSnapshot.FLUID) || port.fluids.isEmpty()) continue;
                    if (slots == null) {
                        for (FluidStack fluid : port.fluids) claim.offer(port, fluid, fluid.amount);
                    } else {
                        FluidStack fluid = port.fluids.get(0);
                        for (OrderedInput slot : slots) {
                            if (slot.index == port.index && slot.fluid != null && slot.fluid.isFluidEqual(fluid)) {
                                claim.offer(port, fluid, Math.min(fluid.amount, slot.perCraft * crafts));
                            }
                        }
                    }
                }
                if (claim.withdrawals.isEmpty()) continue;
                claim.allocate(ingredients, demands, reserved);
                if (claim.supplied > 0 && (best == null || claim.missing < best.missing
                        || claim.missing == best.missing && claim.supplied > best.supplied)) best = claim;
            }
        }
        return best;
    }

    static final class Claim {
        final Map<BookmarkItem, Long> loaded = new IdentityHashMap<>();
        final List<Withdrawal> withdrawals = new ArrayList<>();
        private long missing;
        private long supplied;

        private void offer(Port port, FluidStack fluid, long amount) {
            ChunkPosition source = port.networked ? null : port.pos;
            for (Withdrawal entry : withdrawals) {
                if (entry.matches(source, fluid)) {
                    entry.amount = port.networked ? Math.max(entry.amount, amount) : entry.amount + amount;
                    return;
                }
            }
            withdrawals.add(new Withdrawal(source, fluid, amount));
        }

        private void allocate(List<BookmarkItem> ingredients, List<Demand> demands, List<Withdrawal> reserved) {
            List<Supply> supplies = new ArrayList<>();
            for (Withdrawal entry : withdrawals) {
                for (Withdrawal prior : reserved) {
                    if (prior.matches(entry.source, entry.fluid)) entry.amount -= prior.amount;
                }
                entry.amount = Math.max(0, entry.amount);
                supplies.add(new Supply(null, entry.fluid, entry.amount, entry.source == null));
            }
            StockAllocation allocation = new StockAllocation(demands.size(), supplies.size(),
                    j -> supplies.get(j).remaining, (i, j) -> demands.get(i).matches(supplies.get(j).fluid)
                            ? supplies.get(j).remaining : 0);
            for (int i = 0; i < demands.size(); i++) {
                long needed = demands.get(i).shortfall;
                missing += needed - allocation.satisfy(i, needed);
            }
            for (int i = 0; i < demands.size(); i++) {
                long amount = allocation.assigned(i);
                amount += allocation.satisfy(i, demands.get(i).requested - amount);
                if (amount > 0) loaded.put(ingredients.get(i), amount);
                supplied += amount;
            }
            for (int j = 0; j < supplies.size(); j++) {
                long amount = 0;
                for (int i = 0; i < demands.size(); i++) amount += allocation.assigned(i, j);
                withdrawals.get(j).amount = amount;
            }
            withdrawals.removeIf(entry -> entry.amount == 0);
        }
    }

    static final class Withdrawal {
        final ChunkPosition source;
        final FluidStack fluid;
        long amount;

        Withdrawal(ChunkPosition source, FluidStack fluid, long amount) {
            this.source = source;
            this.fluid = fluid;
            this.amount = amount;
        }

        boolean matches(ChunkPosition pos, FluidStack stack) {
            return Objects.equals(source, pos) && fluid.isFluidEqual(stack);
        }
    }
}
