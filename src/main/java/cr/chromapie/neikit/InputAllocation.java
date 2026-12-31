package cr.chromapie.neikit;

import java.awt.Color;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.item.ItemStack;
import net.minecraft.world.ChunkPosition;
import net.minecraftforge.fluids.FluidStack;

import codechicken.nei.NEIClientUtils;
import codechicken.nei.item.ItemFluidDisplay;
import codechicken.nei.recipe.StackInfo;
import cr.chromapie.neikit.MachineReadiness.Demand;
import cr.chromapie.neikit.MachineReadiness.OrderedInput;
import cr.chromapie.neikit.MachineReadiness.Supply;
import cr.chromapie.neikit.MachineSnapshot.Port;

/** Reserves physical stacks only after an entire step fits one compatible input group. */
public final class InputAllocation {
    final Map<ItemStack, List<Hint>> hints = new IdentityHashMap<>();
    private final Map<Object, Long> used = new IdentityHashMap<>();
    private final Map<ItemStack, FluidStack> contents = new IdentityHashMap<>();
    private final Set<Plan.Step> assigned = Collections.newSetFromMap(new IdentityHashMap<>());
    private final List<ItemStack> carried;
    private final ItemStack cursor;
    private final List<ItemStack> virtualMolds;

    InputAllocation(List<ItemStack> inventory, ItemStack cursor) {
        this(inventory, cursor, Collections.emptyList());
    }

    InputAllocation(List<ItemStack> inventory, ItemStack cursor, List<ItemStack> virtualMolds) {
        this.cursor = cursor;
        this.virtualMolds = virtualMolds;
        carried = new ArrayList<>(inventory.size() + 1);
        if (cursor != null) carried.add(cursor);
        carried.addAll(inventory);
        for (ItemStack stack : carried) {
            if (!StackInfo.isFluidContainer(stack) || StackInfo.isFluidDisplayItem(stack)) continue;
            FluidStack fluid = StackInfo.getFluid(stack);
            if (fluid != null && fluid.amount > 0) contents.put(stack, fluid);
        }
    }

    void allocate(MachineSnapshot machine, ChunkPosition openPort, List<Plan.Step> steps) {
        List<List<Port>> groups = machine.inputGroups(openPort);
        for (Plan.Step step : steps) {
            if (step.machineDemands.isEmpty() || assigned.contains(step)) continue;
            Trial best = null;
            for (List<Port> group : groups) {
                Trial trial = new Trial(group, openPort);
                if (trial.prepare(step, machine.ordered) && (best == null || trial.transfer < best.transfer)) {
                    best = trial;
                    if (trial.transfer == 0) break;
                }
            }
            if (best == null) continue;
            best.reserved.forEach((stack, amount) -> used.merge(stack, amount, Long::sum));
            // A shared hatch may report more than one controller for the same step.
            int color = step.recipeColor != 0 ? step.recipeColor : Color.HSBtoRGB((float) ((0.46 + assigned.size() * 0.61803398875) % 1), 0.78F, 1F);
            assigned.add(step);
            best.itemsToLoad.forEach((stack, amount) -> hints.computeIfAbsent(stack, key -> new ArrayList<>())
                    .add(new Hint(step, color, amount, null)));
            best.fluidsToLoad.forEach((stack, amount) -> hints.computeIfAbsent(stack, key -> new ArrayList<>())
                    .add(new Hint(step, color, amount, ItemFluidDisplay.createStack(contents.get(stack).getFluid(), amount))));
        }
    }

    public static final class Hint {
        public final ItemStack product;
        public final String name;
        public final int color;
        public final long amount;
        public final ItemStack fluidIcon;
        public final List<ItemStack> circuits;

        Hint(Plan.Step step, int color, long amount, ItemStack fluidIcon) {
            product = step.items.get(0).icon;
            name = step.items.get(0).name;
            this.color = color;
            this.amount = amount;
            this.fluidIcon = fluidIcon;
            circuits = step.circuits;
        }

        public String quantity() {
            return fluidIcon == null ? Long.toString(amount) : amount + " L";
        }
    }

    private final class Trial {
        final List<Port> ports;
        final ChunkPosition openPort;
        final Map<Object, Long> reserved = new IdentityHashMap<>();
        final Map<ItemStack, Long> itemsToLoad = new IdentityHashMap<>();
        final Map<ItemStack, Long> fluidsToLoad = new IdentityHashMap<>();
        final Map<Demand, Port> targets = new IdentityHashMap<>();
        long transfer;

        Trial(List<Port> ports, ChunkPosition openPort) {
            this.ports = ports;
            this.openPort = openPort;
        }

        boolean prepare(Plan.Step step, boolean ordered) {
            List<Demand> items = new ArrayList<>();
            List<Demand> fluids = new ArrayList<>();
            List<Demand> tools = new ArrayList<>();
            if (ordered) {
                if (step.orderedInputs.isEmpty()) return false;
                for (OrderedInput input : step.orderedInputs) {
                    Port target = ports.stream().filter(port -> physical(port) && port.canRoute(input.kind)
                            && port.index == input.index).findFirst().orElse(null);
                    if (input.perCraft == 0) {
                        if (input.item != null && target != null && target.items.isEmpty()) {
                            Demand tool = new Demand(input.alternatives, Collections.emptyList(), 0, 0);
                            targets.put(tool, target);
                            tools.add(tool);
                        }
                        continue;
                    }
                    if (target == null) return false;
                    Demand demand = orderedDemand(input, target, step.batchCrafts > 0 ? step.batchCrafts : step.crafts);
                    if (demand == null) return false;
                    targets.put(demand, target);
                    (input.item == null ? fluids : items).add(demand);
                }
            } else {
                for (Demand demand : step.machineDemands) {
                    if (demand.requested > 0) {
                        (demand.originalFluid == null ? items : fluids).add(demand);
                    } else if (demand.originalItem != null) {
                        tools.add(demand);
                    }
                }
            }
            if (!satisfy(items, false) || !satisfy(fluids, true)) return false;
            for (Demand tool : tools) {
                if (step.circuits.stream().noneMatch(tool::matches) && virtualMolds.stream().noneMatch(tool::matches)) {
                    suggestTool(tool);
                }
            }
            return true;
        }

        // A reusable tool can be suggested only from stock left after all consumed inputs are covered.
        private void suggestTool(Demand tool) {
            Port target = targets.get(tool);
            if (!accepts(target, false)) return;
            for (Port port : ports) {
                if (!physical(port) || target != null && port != target) continue;
                for (ItemStack stack : port.items) {
                    if (remaining(stack, stack.stackSize) > 0 && tool.matches(stack)) return;
                }
            }
            for (ItemStack stack : carried) {
                if (remainingItems(stack) <= 0 || !tool.matches(stack)) continue;
                if (stack != cursor) itemsToLoad.putIfAbsent(stack, 1L);
                return;
            }
        }

        private Demand orderedDemand(OrderedInput input, Port port, long crafts) {
            if (input.fluid != null) {
                return new Demand(Collections.emptyList(), Collections.singletonList(input.fluid), input.perCraft * crafts, 0);
            }
            ItemStack loaded = port.items.isEmpty() ? null : port.items.get(0);
            List<ItemStack> choices = new ArrayList<>();
            for (ItemStack variant : input.alternatives) {
                if (variant == null || variant.stackSize <= 0) continue;
                if (loaded != null && !NEIClientUtils.areStacksSameTypeCraftingWithNBT(variant, loaded)) continue;
                if (!choices.isEmpty() && choices.get(0).stackSize != variant.stackSize) continue;
                long amount = variant.stackSize * crafts;
                long available = loaded == null ? 0 : remaining(loaded, loaded.stackSize);
                for (ItemStack stack : carried) {
                    if (NEIClientUtils.areStacksSameTypeCraftingWithNBT(variant, stack)) {
                        available += remainingItems(stack);
                    }
                }
                if (available >= amount) choices.add(variant);
            }
            if (choices.isEmpty()) return null;
            long required = choices.get(0).stackSize * crafts;
            return new Demand(choices, Collections.emptyList(), required, 0);
        }

        private long remaining(Object stack, long amount) {
            return amount - used.getOrDefault(stack, 0L) - reserved.getOrDefault(stack, 0L);
        }

        private long remainingItems(ItemStack stack) {
            FluidStack fluid = contents.get(stack);
            long unit = fluid == null ? 1 : fluid.amount;
            return remaining(stack, stack.stackSize * unit) / unit;
        }

        private boolean satisfy(List<Demand> demands, boolean fluid) {
            if (demands.isEmpty()) return true;
            List<Supply> supplies = new ArrayList<>();
            List<Port> sources = new ArrayList<>();
            for (Port port : ports) {
                if (!physical(port)) continue;
                if (fluid) {
                    for (FluidStack tank : port.fluids) {
                        sources.add(port);
                        supplies.add(new Supply(null, tank, remaining(tank, tank.amount), false));
                    }
                } else {
                    for (ItemStack stack : port.items) {
                        sources.add(port);
                        supplies.add(new Supply(stack, null, remaining(stack, stack.stackSize), false));
                    }
                }
            }
            List<ItemStack> containers = new ArrayList<>();
            for (ItemStack stack : carried) {
                if (fluid) {
                    FluidStack content = contents.get(stack);
                    if (content == null) continue;
                    long volume = remaining(stack, (long) stack.stackSize * content.amount);
                    if (volume <= 0) continue;
                    containers.add(stack);
                    supplies.add(new Supply(null, content, volume, false));
                } else {
                    long count = remainingItems(stack);
                    if (count > 0 && !StackInfo.isFluidDisplayItem(stack)) supplies.add(new Supply(stack, null, count, false));
                }
            }
            StockAllocation allocation = new StockAllocation(demands.size(), supplies.size(),
                    j -> supplies.get(j).remaining, (i, j) -> {
                        Demand demand = demands.get(i);
                        Port target = targets.get(demand);
                        if (target != null && j < sources.size() && sources.get(j) != target) return 0;
                        Supply supply = supplies.get(j);
                        return (fluid ? demand.matches(supply.fluid) : demand.matches(supply.item)) ? supply.remaining : 0;
                    });
            long[] missing = new long[demands.size()];
            for (int i = 0; i < demands.size(); i++) {
                Demand demand = demands.get(i);
                long needed = demand.manual;
                missing[i] = sources.isEmpty() ? needed : needed - allocation.satisfy(i, needed, sources.size());
            }
            // Maximize the use of installed alternatives before considering anything in the player's hands.
            for (int i = 0; i < missing.length; i++) {
                if (allocation.satisfy(i, missing[i]) < missing[i]) return false;
            }
            for (int j = 0; j < supplies.size(); j++) {
                Supply supply = supplies.get(j);
                boolean inMachine = j < sources.size();
                long consumed = 0;
                long load = 0;
                for (int i = 0; i < demands.size(); i++) {
                    Demand demand = demands.get(i);
                    long count = allocation.assigned(i, j);
                    consumed += count;
                    if (!inMachine && count > 0) {
                        transfer += count;
                        if (accepts(targets.get(demand), fluid)) load += count;
                    }
                }
                Object source = fluid ? supply.fluid : supply.item;
                if (fluid && !inMachine) {
                    source = containers.get(j - sources.size());
                } else if (!inMachine && contents.containsKey(supply.item)) {
                    consumed *= contents.get(supply.item).amount;
                }
                if (consumed > 0) reserved.merge(source, consumed, Long::sum);
                if (load > 0 && source != cursor) {
                    (fluid ? fluidsToLoad : itemsToLoad).merge((ItemStack) source, load, Long::sum);
                }
            }
            return true;
        }

        private boolean accepts(Port target, boolean fluid) {
            if (openPort == null) return true;
            if (target != null) return target.pos.equals(openPort);
            int kind = fluid ? MachineSnapshot.FLUID : MachineSnapshot.ITEM;
            for (Port port : ports) {
                if (physical(port) && port.pos.equals(openPort) && port.canRoute(kind)) return true;
            }
            return false;
        }
    }

    private static boolean physical(Port port) {
        return !port.networked && (!port.buffered || port.index == MachineSnapshot.DIRECT_DUAL_INPUT);
    }
}
