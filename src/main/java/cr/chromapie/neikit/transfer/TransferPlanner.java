package cr.chromapie.neikit.transfer;

import static cr.chromapie.neikit.preparation.StockMoves.copyWithCount;
import static cr.chromapie.neikit.preparation.StockMoves.sameItem;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.item.ItemStack;
import net.minecraftforge.fluids.FluidContainerRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.IFluidContainerItem;

import cr.chromapie.neikit.StockAllocation;
import cr.chromapie.neikit.preparation.StockMoves;
import cr.chromapie.neikit.transfer.MachineRecipe.FluidInput;
import cr.chromapie.neikit.transfer.MachineRecipe.Ingredient;

final class TransferPlanner {
    private static final int ROOM_TRIALS = 64;

    interface Capacity {
        int limit(int slot, ItemStack stack);
        default int limit(int slot, ItemStack stack, ItemStack[] contents) { return limit(slot, stack); }
        default int itemLane(int slot) { return -1; }
        default int coverLimit(int slot, ItemStack stack) { return 0; }
        default boolean reusableItem(int slot, ItemStack stack) { return false; }
        default int tankLane(int slot) { return -1; }
        default int tankLimit(int slot, FluidStack fluid, FluidStack[] tanks) { return 0; }
        default boolean keepUnrelated() { return false; }
    }

    enum Failure { MISSING, NO_ROOM, OTHER_FLUID }

    static final class Stock {
        final ItemStack[] inputs;
        final ItemStack[] outputs;
        final ItemStack[] staged;
        final ItemStack[] player;
        final boolean[] reusableInputs;
        ItemStack special;
        ItemStack[] cover = new ItemStack[0];
        FluidStack[] tanks = new FluidStack[0];
        FluidStack[] stagedFluids = new FluidStack[0];
        FluidStack outputTank;
        int crafts;
        long moved;

        Stock(ItemStack[] inputs, ItemStack[] outputs, ItemStack[] staged, ItemStack[] player) {
            this.inputs = inputs;
            this.outputs = outputs;
            this.staged = staged;
            this.player = player;
            reusableInputs = new boolean[inputs.length];
        }

        Stock copy() {
            Stock copy = new Stock(inputs.clone(), outputs.clone(), staged.clone(), player.clone());
            copy.special = special;
            copy.cover = cover.clone();
            copy.tanks = tanks.clone();
            copy.stagedFluids = stagedFluids.clone();
            copy.outputTank = outputTank;
            return copy;
        }
    }

    private final Stock original;
    private final Capacity capacity;
    private final List<FluidInput> fluids;
    private final List<Ingredient> inputs = new ArrayList<>();
    private final Map<Ingredient, Ingredient> sharedTools = new IdentityHashMap<>();
    private final List<Material> installed = new ArrayList<>();
    private final Ingredient special;
    private final List<ReturnedItem> returns = new ArrayList<>();
    Failure failure = Failure.MISSING;

    TransferPlanner(MachineRecipe recipe, ItemStack virtualMold, Stock stock, Capacity capacity) {
        this.capacity = capacity;
        fluids = recipe.fluids;
        original = stock.copy();
        special = recipe.special;
        for (Ingredient input : recipe.inputs) {
            if (input.reusable() && input.accepts(virtualMold)) continue;
            Ingredient same = input.reusable() ? inputs.stream()
                    .filter(existing -> existing.reusable() && existing.lane == input.lane && existing.sameChoices(input))
                    .findFirst().orElse(null) : null;
            if (same == null) inputs.add(input);
            else sharedTools.put(input, same);
        }
        inputs.sort(Comparator.comparingInt(input -> input.choices.size()));
        if (special != null) inputs.add(special);
        for (int slot = 0; slot < original.inputs.length; slot++) {
            ItemStack stack = original.inputs[slot];
            if (stack == null || stack.stackSize <= 0) continue;
            int lane = capacity.itemLane(slot);
            Material material = new Material(stack, slot, false);
            if (inputs.stream().anyMatch(input -> accepts(input, material))) {
                installed.add(material);
                continue;
            }
            boolean replace = capacity.reusableItem(slot, stack);
            if (replace || !capacity.keepUnrelated()) {
                returns.add(new ReturnedItem(stack, lane, false, replace));
                original.inputs[slot] = null;
            }
        }
        if (stock.special != null && stock.special.stackSize > 0) {
            if (special != null && special.accepts(stock.special)) {
                installed.add(new Material(stock.special, -1, true));
            } else {
                boolean replace = capacity.reusableItem(-1, stock.special) || special != null && special.reusable();
                if (replace || special != null) {
                    returns.add(new ReturnedItem(stock.special, special == null ? -1 : special.lane, true, replace));
                    original.special = null;
                }
            }
        }
    }

    private boolean accepts(Ingredient input, Material material) {
        if (material.special != (input == special)) return false;
        return (material.special || input.lane == capacity.itemLane(material.slot)) && input.accepts(material.stack);
    }

    int currentCrafts() {
        long bound = Long.MAX_VALUE;
        for (FluidInput input : fluids) bound = Math.min(bound, stored(input) / input.fluid.amount);
        boolean competing = false;
        long[] counts = new long[inputs.size()];
        for (Material material : installed) {
            int matches = 0;
            for (int i = 0; i < inputs.size(); i++) {
                if (!accepts(inputs.get(i), material)) continue;
                counts[i] += material.amount;
                matches++;
            }
            competing |= matches > 1;
        }
        for (int i = 0; i < inputs.size(); i++) {
            if (counts[i] == 0) return 0;
            int amount = inputs.get(i).amount;
            if (amount > 0) bound = Math.min(bound, counts[i] / amount);
        }
        int count = craftBound(bound);
        if (!competing || count == 0 || hasLoaded(count)) return count;
        int low = 0;
        int high = count - 1;
        while (low < high) {
            int middle = low + (high - low + 1) / 2;
            if (hasLoaded(middle)) low = middle;
            else high = middle - 1;
        }
        return low;
    }

    private boolean hasLoaded(int crafts) {
        StockAllocation allocation = installed(crafts);
        for (int i = 0; i < inputs.size(); i++) if (allocation.assigned(i) < inputs.get(i).required(crafts)) return false;
        return true;
    }

    private StockAllocation installed(int crafts) {
        StockAllocation allocation = new StockAllocation(inputs.size(), installed.size(), j -> installed.get(j).amount,
                (i, j) -> accepts(inputs.get(i), installed.get(j)) ? installed.get(j).amount : 0);
        for (int i = 0; i < inputs.size(); i++) {
            allocation.satisfy(i, inputs.get(i).required(crafts));
        }
        return allocation;
    }

    private int upperBound() {
        long bound = Long.MAX_VALUE;
        for (Ingredient input : inputs) {
            long total = 0;
            for (Material material : installed) if (accepts(input, material)) total += material.amount;
            for (ItemStack[] source : sources(original, input)) {
                for (ItemStack stack : source) {
                    if (input.accepts(stack)) total += stack.stackSize;
                }
            }
            if (total == 0) return 0;
            if (!input.reusable()) bound = Math.min(bound, total / input.amount);
        }
        for (FluidInput input : fluids) {
            long total = stored(input) + input.volume(original.outputTank);
            for (FluidStack staged : original.stagedFluids) total += input.volume(staged);
            for (ItemStack[] source : new ItemStack[][] {original.staged, original.player}) {
                for (ItemStack stack : source) {
                    if (stack != null) total += (long) input.volume(MachineRecipe.content(stack)) * stack.stackSize;
                }
            }
            bound = Math.min(bound, total / input.fluid.amount);
        }
        return craftBound(bound);
    }

    private static int craftBound(long bound) {
        return bound == Long.MAX_VALUE ? 1 : (int) Math.min(Integer.MAX_VALUE, bound);
    }

    private long stored(FluidInput input) {
        long amount = 0;
        for (int i = 0; i < original.tanks.length; i++) {
            if (capacity.tankLane(i) == input.lane) amount += input.volume(original.tanks[i]);
        }
        return amount;
    }

    Stock plan(int crafts, boolean automatic) {
        failure = Failure.MISSING;
        for (FluidInput input : fluids) {
            if (stored(input) == 0 && room(original, input) == 0) {
                if (original.tanks.length > 0) failure = Failure.OTHER_FLUID;
                return null;
            }
        }
        int current = currentCrafts();
        int target = upperBound();
        if (crafts > 0) target = (int) Math.min(target, automatic ? crafts : (long) current + crafts);
        if (target == 0 || !automatic && target <= current && returns.stream().noneMatch(item -> item.tool)) return null;
        Stock best = layout(target);
        if (best != null || target <= current) return best;
        int low = automatic && current > 0 ? current : current + 1;
        int high = target - 1;
        while (low <= high) {
            int count = low + (high - low) / 2;
            Stock attempt = layout(count);
            if (attempt == null) high = count - 1;
            else {
                best = attempt;
                low = count + 1;
            }
        }
        return best;
    }

    final class Assessment {
        final boolean[] items = new boolean[inputs.size()];
        final boolean[] liquid = new boolean[fluids.size()];
        boolean complete;

        boolean supplied(Ingredient input) {
            if (input == null || complete) return true;
            int i = inputs.indexOf(sharedTools.getOrDefault(input, input));
            return i < 0 || items[i];
        }

        boolean supplied(FluidStack fluid, int lane) {
            if (complete) return true;
            for (int i = 0; i < fluids.size(); i++) {
                FluidInput input = fluids.get(i);
                if (input.lane == lane && input.fluid.isFluidEqual(fluid)) return liquid[i];
            }
            return false;
        }
    }

    Assessment assess() {
        Assessment result = new Assessment();
        result.complete = layout(1) != null;
        if (!result.complete) {
            Attempt attempt = new Attempt();
            greedy(attempt, 1, result.items);
            for (int i = 0; i < fluids.size(); i++) {
                Stock copy = attempt.stock.copy();
                result.liquid[i] = fillTanks(copy, fluids.get(i), 1, new ArrayList<>());
                if (result.liquid[i]) attempt.stock = copy;
            }
        }
        return result;
    }

    private Stock layout(int crafts) {
        Attempt attempt = new Attempt();
        if (greedy(attempt, crafts, null) && fillFluids(attempt, crafts) && finish(attempt, crafts)) return attempt.stock;
        Attempt itemsFirst = allocate(new Attempt(), crafts, true);
        if (itemsFirst != null && fillFluids(itemsFirst, crafts)) {
            if (finish(itemsFirst, crafts)) return itemsFirst.stock;
            if (itemsFirst.picks.stream().anyMatch(pick -> pick.source == itemsFirst.stock.cover)) {
                Attempt alternate = allocate(new Attempt(), crafts, false);
                if (alternate != null && fillFluids(alternate, crafts) && finish(alternate, crafts)) return alternate.stock;
            }
        }
        if (fluids.isEmpty()) return null;
        Attempt fluidsFirst = new Attempt();
        if (!fillFluids(fluidsFirst, crafts)) return null;
        Attempt reserved = allocate(fluidsFirst, crafts, true);
        return reserved != null && finish(reserved, crafts) ? reserved.stock : null;
    }

    private final class Attempt {
        Stock stock;
        final List<ToolPick> picks = new ArrayList<>();
        final List<ItemStack> fluidReturns = new ArrayList<>();

        Attempt() {
            stock = original.copy();
        }

        Attempt(Attempt base) {
            stock = base.stock.copy();
            fluidReturns.addAll(base.fluidReturns);
            stock.moved = base.stock.moved;
        }
    }

    private boolean greedy(Attempt attempt, int crafts, boolean[] supplied) {
        StockAllocation allocation = installed(crafts);
        markReusableInputs(attempt.stock, allocation);
        for (int i = 0; i < inputs.size(); i++) {
            Ingredient input = inputs.get(i);
            long missing = input.required(crafts) - allocation.assigned(i);
            boolean full = missing == 0 || supply(attempt, input, missing);
            if (supplied != null) supplied[i] = full;
            else if (!full) return false;
        }
        return true;
    }

    private boolean supply(Attempt attempt, Ingredient input, long missing) {
        Stock stock = attempt.stock;
        ItemStack[][] routes = sources(stock, input);
        if (input.reusable()) {
            for (ItemStack tool : stock.cover) {
                if (input.accepts(tool) && tool.stackSize > 0 && place(stock, input, tool, 1) == 1) {
                    take(attempt, input, tool, 1, new ItemStack[][] {stock.cover});
                    return true;
                }
            }
        }
        List<ItemStack> kinds = new ArrayList<>();
        for (ItemStack[] source : routes) {
            if (source == stock.cover) continue;
            for (ItemStack stack : source) {
                if (!input.accepts(stack) || stack.stackSize <= 0) continue;
                ItemStack kind = find(kinds, stack);
                if (kind == null) kinds.add(stack.copy());
                else kind.stackSize = (int) Math.min(Integer.MAX_VALUE, (long) kind.stackSize + stack.stackSize);
            }
        }
        kinds.sort(Comparator.comparing((ItemStack kind) -> !isInstalled(stock, input, kind))
                .thenComparing(kind -> find(input.choices, kind) == null)
                .thenComparingInt(kind -> -kind.stackSize));
        for (ItemStack kind : kinds) {
            if (input == special && kind.stackSize < missing) continue;
            int placed = place(stock, input, kind, (int) Math.min(missing, kind.stackSize));
            missing -= placed;
            take(attempt, input, kind, placed, routes);
            if (missing == 0) return true;
        }
        return false;
    }

    private static ItemStack[][] sources(Stock stock, Ingredient input) {
        return input.reusable() ? new ItemStack[][] {stock.cover, stock.outputs, stock.staged, stock.player}
                : new ItemStack[][] {stock.outputs, stock.staged, stock.player};
    }

    private static void take(Attempt attempt, Ingredient input, ItemStack kind, int amount, ItemStack[][] sources) {
        int remaining = amount;
        for (ItemStack[] source : sources) {
            for (int slot = 0; slot < source.length && remaining > 0; slot++) {
                ItemStack stack = source[slot];
                if (!sameItem(stack, kind) || stack.stackSize <= 0) continue;
                int count = Math.min(remaining, stack.stackSize);
                source[slot] = count == stack.stackSize ? null : copyWithCount(stack, stack.stackSize - count);
                if (input.reusable() && source != attempt.stock.outputs) attempt.picks.add(new ToolPick(input, source, slot));
                remaining -= count;
            }
        }
        attempt.stock.moved += amount;
    }

    private List<Material> supplies(Stock stock, boolean useCover) {
        List<Material> supplies = new ArrayList<>(installed);
        for (ItemStack tool : useCover ? stock.cover : new ItemStack[0]) {
            if (tool != null && tool.stackSize > 0 && find(supplies.subList(installed.size(), supplies.size()), tool, true) == null) {
                supplies.add(new Material(tool, true, sum(tool, stock.cover)));
            }
        }
        for (ItemStack[] source : new ItemStack[][] {stock.outputs, stock.staged, stock.player}) {
            for (ItemStack stack : source) {
                if (stack == null || stack.stackSize <= 0 || find(supplies.subList(installed.size(), supplies.size()), stack, false) != null) continue;
                long amount = sum(stack, stock.outputs) + sum(stack, stock.staged) + sum(stack, stock.player);
                supplies.add(new Material(stack, false, amount));
            }
        }
        return supplies;
    }

    private static long sum(ItemStack kind, ItemStack[] source) {
        long total = 0;
        for (ItemStack stack : source) if (sameItem(stack, kind) && stack.stackSize > 0) total += stack.stackSize;
        return total;
    }

    private static Material find(List<Material> kinds, ItemStack stack, boolean tool) {
        for (Material kind : kinds) if (kind.tool == tool && sameItem(kind.stack, stack)) return kind;
        return null;
    }

    private static ItemStack find(List<ItemStack> kinds, ItemStack stack) {
        for (ItemStack kind : kinds) if (sameItem(stack, kind)) return kind;
        return null;
    }

    private Attempt allocate(Attempt base, int crafts, boolean useCover) {
        List<Material> supplies = supplies(base.stock, useCover);
        long[][] limits = new long[inputs.size()][supplies.size()];
        int[] options = new int[inputs.size()];
        for (int i = 0; i < inputs.size(); i++) {
            Ingredient input = inputs.get(i);
            for (int j = 0; j < supplies.size(); j++) {
                Material material = supplies.get(j);
                if (j < installed.size()) {
                    if (accepts(input, material)) limits[i][j] = material.amount;
                } else if ((!material.tool || input.reusable()) && input.accepts(material.stack)) {
                    limits[i][j] = Math.min(material.amount, itemRoom(base.stock, input, material.stack));
                    if (limits[i][j] > 0) options[i]++;
                }
            }
        }
        return allocate(base, crafts, supplies, limits, options, new int[] {ROOM_TRIALS});
    }

    private Attempt allocate(Attempt base, int crafts, List<Material> supplies, long[][] limits, int[] options, int[] trials) {
        if (trials[0]-- <= 0) return null;
        StockAllocation allocation = new StockAllocation(inputs.size(), supplies.size(), j -> supplies.get(j).amount,
                (i, j) -> limits[i][j]);
        for (int i = 0; i < inputs.size(); i++) allocation.satisfy(i, inputs.get(i).required(crafts), installed.size());
        for (int i = 0; i < inputs.size(); i++) {
            long needed = inputs.get(i).required(crafts) - allocation.assigned(i);
            if (allocation.satisfy(i, needed) < needed) return null;
        }
        List<Use> uses = new ArrayList<>();
        for (int i = 0; i < inputs.size(); i++) {
            for (int j = installed.size(); j < supplies.size(); j++) {
                long count = allocation.assigned(i, j);
                if (count <= 0) continue;
                Material material = supplies.get(j);
                long slack = itemRoom(base.stock, inputs.get(i), material.stack) - count;
                uses.add(new Use(i, j, count, slack));
            }
        }
        uses.sort(Comparator.comparingLong(use -> use.slack));
        Attempt attempt = new Attempt(base);
        markReusableInputs(attempt.stock, allocation);
        for (Use use : uses) {
            Ingredient input = inputs.get(use.demand);
            Material material = supplies.get(use.supply);
            int placed = place(attempt.stock, input, material.stack, (int) use.count);
            if (placed != use.count) {
                Attempt fitted = fitOneStackPerSlot(base, allocation, uses, supplies);
                if (fitted != null) return fitted;
                return reassignRoom(base, crafts, supplies, limits, options, trials, uses, use, placed);
            }
            take(attempt, input, material, placed);
        }
        return attempt;
    }

    private Attempt fitOneStackPerSlot(Attempt base, StockAllocation allocation, List<Use> uses, List<Material> supplies) {
        int slots = base.stock.inputs.length + 1;
        if (uses.size() > slots) return null;
        StockAllocation destinations = new StockAllocation(uses.size(), slots, slot -> 1, (i, j) -> {
            Use use = uses.get(i);
            Ingredient input = inputs.get(use.demand);
            int slot = j - 1;
            if (input == special ? slot >= 0 : slot < 0 || capacity.itemLane(slot) != input.lane) return 0;
            ItemStack stack = supplies.get(use.supply).stack;
            ItemStack current = slot < 0 ? base.stock.special : base.stock.inputs[slot];
            return itemRoom(current, stack, capacity.limit(slot, stack, base.stock.inputs)) >= use.count ? 1 : 0;
        });
        for (int i = 0; i < uses.size(); i++) if (destinations.satisfy(i, 1) == 0) return null;
        Attempt attempt = new Attempt(base);
        markReusableInputs(attempt.stock, allocation);
        for (int i = 0; i < uses.size(); i++) {
            Use use = uses.get(i);
            Ingredient input = inputs.get(use.demand);
            Material material = supplies.get(use.supply);
            int count = (int) use.count;
            for (int j = 0; j < slots; j++) {
                if (destinations.assigned(i, j) == 0) continue;
                int slot = j - 1;
                Stock stock = attempt.stock;
                ItemStack current = slot < 0 ? stock.special : stock.inputs[slot];
                if (itemRoom(current, material.stack, capacity.limit(slot, material.stack, stock.inputs)) < count) return null;
                put(stock, input, slot, material.stack, count);
                take(attempt, input, material, count);
                break;
            }
        }
        return attempt;
    }

    private static void take(Attempt attempt, Ingredient input, Material material, int amount) {
        Stock stock = attempt.stock;
        ItemStack[][] routes = material.tool ? new ItemStack[][] {stock.cover}
                : new ItemStack[][] {stock.outputs, stock.staged, stock.player};
        take(attempt, input, material.stack, amount, routes);
    }

    // A physical slot can hold just one item type. Give clashing allocations a chance to choose another stack.
    private Attempt reassignRoom(Attempt base, int crafts, List<Material> supplies, long[][] limits, int[] options,
            int[] trials, List<Use> uses, Use failed, int placed) {
        Ingredient target = inputs.get(failed.demand);
        for (Use use : uses) {
            Ingredient input = inputs.get(use.demand);
            if (options[use.demand] < 2 || (input == special) != (target == special) || input.lane != target.lane) continue;
            long old = limits[use.demand][use.supply];
            limits[use.demand][use.supply] = use == failed ? placed : 0;
            Attempt attempt = allocate(base, crafts, supplies, limits, options, trials);
            limits[use.demand][use.supply] = old;
            if (attempt != null) return attempt;
            if (use == failed) break;
        }
        return null;
    }

    private void markReusableInputs(Stock stock, StockAllocation allocation) {
        for (int i = 0; i < inputs.size(); i++) {
            if (!inputs.get(i).reusable() || inputs.get(i) == special) continue;
            for (int j = 0; j < installed.size(); j++) {
                int slot = installed.get(j).slot;
                if (slot >= 0 && allocation.assigned(i, j) > 0) stock.reusableInputs[slot] = true;
            }
        }
    }

    private boolean isInstalled(Stock stock, Ingredient input, ItemStack kind) {
        if (input == special) return sameItem(stock.special, kind);
        for (int i = 0; i < stock.inputs.length; i++) {
            if (capacity.itemLane(i) == input.lane && sameItem(stock.inputs[i], kind)) return true;
        }
        return false;
    }

    private long itemRoom(Stock stock, Ingredient input, ItemStack kind) {
        if (input == special) return itemRoom(stock.special, kind, capacity.limit(-1, kind, stock.inputs));
        long room = 0;
        for (int i = 0; i < stock.inputs.length; i++) {
            if (capacity.itemLane(i) == input.lane) room += itemRoom(stock.inputs[i], kind, capacity.limit(i, kind, stock.inputs));
        }
        return room;
    }

    private static int itemRoom(ItemStack held, ItemStack kind, int limit) {
        if (held == null) return Math.max(0, limit);
        return sameItem(held, kind) ? Math.max(0, limit - held.stackSize) : 0;
    }

    private int place(Stock next, Ingredient input, ItemStack kind, int amount) {
        if (input == special) {
            if (itemRoom(next.special, kind, capacity.limit(-1, kind, next.inputs)) < amount) return 0;
            put(next, input, -1, kind, amount);
            return amount;
        }
        int left = amount;
        for (int pass = 0; pass < 2; pass++) {
            for (int i = 0; i < next.inputs.length && left > 0; i++) {
                if (capacity.itemLane(i) != input.lane) continue;
                ItemStack stack = next.inputs[i];
                if (pass == 0 ? !sameItem(stack, kind) : stack != null) continue;
                int put = Math.min(left, itemRoom(stack, kind, capacity.limit(i, kind, next.inputs)));
                if (put <= 0) continue;
                put(next, input, i, kind, put);
                left -= put;
            }
        }
        return amount - left;
    }

    private static void put(Stock stock, Ingredient input, int slot, ItemStack kind, int amount) {
        ItemStack current = slot < 0 ? stock.special : stock.inputs[slot];
        ItemStack next = copyWithCount(kind, (current == null ? 0 : current.stackSize) + amount);
        if (slot < 0) stock.special = next;
        else {
            stock.inputs[slot] = next;
            if (input.reusable()) stock.reusableInputs[slot] = true;
        }
    }

    private boolean fillFluids(Attempt attempt, int crafts) {
        for (FluidInput input : fluids) if (!fillTanks(attempt.stock, input, crafts, attempt.fluidReturns)) return false;
        return true;
    }

    private boolean finish(Attempt attempt, int crafts) {
        Stock next = attempt.stock;
        for (ReturnedItem item : returns) {
            ItemStack stack = item.stack;
            int left = stack.stackSize;
            if (item.tool) {
                for (ToolPick pick : attempt.picks) {
                    if (pick.input.lane != item.lane || (pick.input == special) != item.special) continue;
                    int limit = pick.source == next.cover ? capacity.coverLimit(pick.slot, stack) : Math.min(64, stack.getMaxStackSize());
                    left -= store(pick.source, pick.slot, stack, left, limit);
                    if (left == 0) break;
                }
                for (int i = 0; i < next.cover.length && left > 0; i++) {
                    left -= store(next.cover, i, stack, left, capacity.coverLimit(i, stack));
                }
            }
            if (left > 0 && !returnToPlayer(next, copyWithCount(stack, left))) return false;
        }
        for (ItemStack remainder : attempt.fluidReturns) if (!returnToPlayer(next, remainder)) return false;
        for (int i = 0; i < next.outputs.length; i++) {
            ItemStack output = next.outputs[i];
            if (output == null) continue;
            int remaining = StockMoves.insert(next.player, output, 64);
            next.outputs[i] = remaining == 0 ? null : copyWithCount(output, remaining);
        }
        next.crafts = crafts;
        return true;
    }

    private boolean returnToPlayer(Stock stock, ItemStack stack) {
        if (StockMoves.insert(stock.player, stack, 64) == 0) return true;
        failure = Failure.NO_ROOM;
        return false;
    }

    private static int store(ItemStack[] source, int slot, ItemStack stack, int amount, int limit) {
        ItemStack current = source[slot];
        int put = Math.min(amount, itemRoom(current, stack, limit));
        if (put > 0) source[slot] = copyWithCount(stack, (current == null ? 0 : current.stackSize) + put);
        return put;
    }

    private static final class Material {
        final ItemStack stack;
        final long amount;
        final int slot;
        final boolean special;
        final boolean tool;

        Material(ItemStack stack, int slot, boolean special) {
            this.stack = stack;
            this.slot = slot;
            this.special = special;
            amount = stack.stackSize;
            tool = false;
        }

        Material(ItemStack stack, boolean tool, long amount) {
            this.stack = stack;
            this.tool = tool;
            this.amount = amount;
            slot = -1;
            special = false;
        }
    }

    private static final class Use {
        final int demand;
        final int supply;
        final long count;
        final long slack;

        Use(int demand, int supply, long count, long slack) {
            this.demand = demand;
            this.supply = supply;
            this.count = count;
            this.slack = slack;
        }
    }

    private static final class ReturnedItem {
        final ItemStack stack;
        final int lane;
        final boolean special;
        final boolean tool;

        ReturnedItem(ItemStack stack, int lane, boolean special, boolean tool) {
            this.stack = stack;
            this.lane = lane;
            this.special = special;
            this.tool = tool;
        }
    }

    private static final class ToolPick {
        final Ingredient input;
        final ItemStack[] source;
        final int slot;

        ToolPick(Ingredient input, ItemStack[] source, int slot) {
            this.input = input;
            this.source = source;
            this.slot = slot;
        }
    }

    private int free(Stock next, int i, FluidInput input) {
        if (capacity.tankLane(i) != input.lane) return 0;
        FluidStack stack = next.tanks[i];
        if (stack != null && stack.amount > 0 && !stack.isFluidEqual(input.fluid)) return 0;
        return Math.max(0, capacity.tankLimit(i, input.fluid, next.tanks) - input.volume(stack));
    }

    private long room(Stock next, FluidInput input) {
        long room = 0;
        for (int i = 0; i < next.tanks.length; i++) room += free(next, i, input);
        return room;
    }

    private boolean fillTanks(Stock next, FluidInput input, int crafts, List<ItemStack> pending) {
        long needed = (long) input.fluid.amount * crafts - stored(input);
        if (needed <= 0) return true;
        long room = room(next, input);
        if (room < needed) return false;
        int fromOutput = (int) Math.min(needed, input.volume(next.outputTank));
        if (fromOutput > 0) {
            int remaining = next.outputTank.amount - fromOutput;
            next.outputTank = remaining == 0 ? null : new FluidStack(next.outputTank, remaining);
        }
        long poured = fromOutput;
        for (int i = 0; i < next.stagedFluids.length && poured < needed; i++) {
            FluidStack staged = next.stagedFluids[i];
            int take = (int) Math.min(needed - poured, input.volume(staged));
            if (take == 0) continue;
            next.stagedFluids[i] = take == staged.amount ? null : new FluidStack(staged, staged.amount - take);
            poured += take;
        }
        if (poured < needed) {
            List<Cell> cells = new ArrayList<>();
            for (ItemStack[] source : new ItemStack[][] {next.staged, next.player}) {
                for (int i = 0; i < source.length; i++) {
                    int content = input.volume(MachineRecipe.content(source[i]));
                    if (content > 0) cells.add(new Cell(source, i, content));
                }
            }
            cells.sort(Comparator.comparingInt(cell -> cell.content));
            for (Cell cell : cells) {
                poured += cell.drain(input.fluid, needed - poured, room - poured, pending);
                if (poured >= needed) break;
            }
        }
        if (poured < needed) return false;
        next.moved += poured;
        for (int pass = 0; pass < 2; pass++) {
            for (int i = 0; i < next.tanks.length && poured > 0; i++) {
                int held = input.volume(next.tanks[i]);
                if ((held > 0) != (pass == 0)) continue;
                int put = (int) Math.min(poured, free(next, i, input));
                if (put <= 0) continue;
                next.tanks[i] = new FluidStack(input.fluid, held + put);
                poured -= put;
            }
        }
        return poured == 0;
    }

    private static final class Cell {
        final ItemStack[] source;
        final int slot;
        final int content;

        Cell(ItemStack[] source, int slot, int content) {
            this.source = source;
            this.slot = slot;
            this.content = content;
        }

        long drain(FluidStack fluid, long needed, long room, List<ItemStack> pending) {
            ItemStack stack = source[slot];
            long poured = 0;
            int left = stack.stackSize;
            while (left > 0 && poured < needed) {
                ItemStack single = copyWithCount(stack, 1);
                int amount = (int) Math.min(needed - poured, content);
                ItemStack remainder;
                FluidStack drained = null;
                if (single.getItem() instanceof IFluidContainerItem
                        && ((IFluidContainerItem) single.getItem()).getCapacity(single) > 0) {
                    IFluidContainerItem item = (IFluidContainerItem) single.getItem();
                    drained = item.drain(single, amount, true);
                    if ((drained == null || drained.amount == 0) && amount < content && content <= room - poured) {
                        single = copyWithCount(stack, 1);
                        drained = item.drain(single, content, true);
                    }
                }
                if (drained != null && drained.amount != 0) {
                    if (!fluid.isFluidEqual(drained) || drained.amount < amount || drained.amount > content
                            || drained.amount > room - poured) break;
                    amount = drained.amount;
                    remainder = single.stackSize > 0 ? single : null;
                } else {
                    FluidStack registered = FluidContainerRegistry.getFluidForFilledItem(stack);
                    if (content > room - poured || !fluid.isFluidEqual(registered) || registered.amount != content) break;
                    amount = content;
                    remainder = FluidContainerRegistry.drainFluidContainer(stack);
                }
                poured += amount;
                left--;
                if (left == 0) source[slot] = remainder;
                else if (remainder != null) pending.add(remainder);
            }
            if (left > 0 && left != stack.stackSize) source[slot] = copyWithCount(stack, left);
            return poured;
        }
    }
}
