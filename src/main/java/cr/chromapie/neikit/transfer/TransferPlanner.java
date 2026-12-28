package cr.chromapie.neikit.transfer;

import static cr.chromapie.neikit.preparation.StockMoves.copyWithCount;
import static cr.chromapie.neikit.preparation.StockMoves.sameItem;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import net.minecraft.item.ItemStack;
import net.minecraftforge.fluids.FluidContainerRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.IFluidContainerItem;

import cr.chromapie.neikit.preparation.StockMoves;
import cr.chromapie.neikit.transfer.MachineRecipe.FluidInput;
import cr.chromapie.neikit.transfer.MachineRecipe.Ingredient;

final class TransferPlanner {
    interface Capacity {
        int limit(int slot, ItemStack stack);
        default int itemLane(int slot) { return -1; }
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
        ItemStack special;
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
        }

        Stock copy() {
            Stock copy = new Stock(inputs.clone(), outputs.clone(), staged.clone(), player.clone());
            copy.special = special;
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
    private final Ingredient special;
    private final List<ItemStack> returns = new ArrayList<>();
    private final long[] loaded;
    Failure failure = Failure.MISSING;

    TransferPlanner(MachineRecipe recipe, ItemStack virtualMold, Stock stock, Capacity capacity) {
        this.capacity = capacity;
        fluids = recipe.fluids;
        original = stock.copy();
        for (Ingredient input : recipe.inputs) {
            if (input.amount == 0 && input.accepts(virtualMold)) continue;
            addInput(input);
        }
        inputs.sort(Comparator.comparingInt(input -> input.choices.size()));
        special = recipe.special;
        if (special != null) inputs.add(special);
        loaded = new long[inputs.size()];
        for (int i = 0; i < original.inputs.length; i++) {
            ItemStack stack = original.inputs[i];
            if (stack == null) continue;
            int match = matchInput(i, stack);
            if (match >= 0) {
                loaded[match] += stack.stackSize;
            } else if (!capacity.keepUnrelated()) {
                returns.add(stack);
                original.inputs[i] = null;
            }
        }
        if (special != null && stock.special != null) {
            if (special.accepts(stock.special)) loaded[loaded.length - 1] = stock.special.stackSize;
            else {
                returns.add(stock.special);
                original.special = null;
            }
        }
    }

    private void addInput(Ingredient input) {
        for (int i = 0; i < inputs.size(); i++) {
            Ingredient first = inputs.get(i);
            if (first.lane == input.lane && (first.amount == 0) == (input.amount == 0) && first.sameChoices(input)) {
                int total = (int) Math.min(Integer.MAX_VALUE, (long) first.amount + input.amount);
                inputs.set(i, new Ingredient(first.choices, total, first.lane));
                return;
            }
        }
        inputs.add(input);
    }

    private int matchInput(int slot, ItemStack stack) {
        for (int i = 0; i < inputs.size(); i++) {
            Ingredient input = inputs.get(i);
            if (input != special && capacity.itemLane(slot) == input.lane && input.accepts(stack)) return i;
        }
        return -1;
    }

    int currentCrafts() {
        long count = Long.MAX_VALUE;
        for (FluidInput input : fluids) {
            count = Math.min(count, stored(input) / input.fluid.amount);
        }
        for (int i = 0; i < inputs.size(); i++) {
            if (loaded[i] == 0) return 0;
            int perCraft = inputs.get(i).amount;
            if (perCraft > 0) count = Math.min(count, loaded[i] / perCraft);
        }
        return count == Long.MAX_VALUE ? 1 : (int) Math.min(Integer.MAX_VALUE, count);
    }

    private int upperBound() {
        long bound = Long.MAX_VALUE;
        for (int i = 0; i < inputs.size(); i++) {
            Ingredient input = inputs.get(i);
            long total = loaded[i];
            for (ItemStack[] source : new ItemStack[][] {original.outputs, original.staged, original.player}) {
                for (ItemStack stack : source) {
                    if (input.accepts(stack)) total += stack.stackSize;
                }
            }
            if (total == 0) return 0;
            if (input.amount > 0) bound = Math.min(bound, total / input.amount);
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
        for (FluidInput input : fluids) {
            if (stored(input) == 0 && room(original, input) == 0) {
                if (original.tanks.length > 0) failure = Failure.OTHER_FLUID;
                return null;
            }
        }
        int current = currentCrafts();
        int target = upperBound();
        if (crafts > 0) target = (int) Math.min(target, automatic ? crafts : (long) current + crafts);
        if (target <= current) return automatic && current > 0 ? layout(current) : null;
        Stock best = layout(target);
        if (best != null) return best;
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

    private Stock layout(int crafts) {
        Stock next = original.copy();
        for (int i = 0; i < inputs.size(); i++) {
            Ingredient input = inputs.get(i);
            long missing = Math.max(1, (long) input.amount * crafts) - loaded[i];
            if (missing <= 0) continue;
            if (!supply(next, input, missing)) return null;
            next.moved += missing;
        }
        List<ItemStack> pending = new ArrayList<>(returns);
        for (FluidInput input : fluids) {
            if (!fillTanks(next, input, crafts, pending)) return null;
        }
        for (ItemStack stack : pending) {
            if (StockMoves.insert(next.player, stack, 64) > 0) {
                failure = Failure.NO_ROOM;
                return null;
            }
        }
        for (int i = 0; i < next.outputs.length; i++) {
            ItemStack output = next.outputs[i];
            if (output == null) continue;
            int remaining = StockMoves.insert(next.player, output, 64);
            next.outputs[i] = remaining == 0 ? null : copyWithCount(output, remaining);
        }
        next.crafts = crafts;
        return next;
    }

    private boolean supply(Stock next, Ingredient input, long missing) {
        ItemStack[][] sources = {next.outputs, next.staged, next.player};
        List<ItemStack> kinds = new ArrayList<>();
        for (ItemStack[] source : sources) {
            for (ItemStack stack : source) {
                if (!input.accepts(stack) || stack.stackSize <= 0) continue;
                ItemStack kind = find(kinds, stack);
                if (kind == null) kinds.add(stack.copy());
                else kind.stackSize = (int) Math.min(Integer.MAX_VALUE, (long) kind.stackSize + stack.stackSize);
            }
        }
        kinds.sort(Comparator.comparing((ItemStack kind) -> !installed(next, input, kind))
                .thenComparing(kind -> find(input.choices, kind) == null)
                .thenComparingInt(kind -> -kind.stackSize));
        for (ItemStack kind : kinds) {
            if (input == special && kind.stackSize < missing) continue;
            int placed = place(next, input, kind, (int) Math.min(missing, kind.stackSize));
            missing -= placed;
            for (ItemStack[] source : sources) {
                for (int i = 0; i < source.length && placed > 0; i++) {
                    ItemStack stack = source[i];
                    if (!sameItem(stack, kind)) continue;
                    int take = Math.min(placed, stack.stackSize);
                    source[i] = take == stack.stackSize ? null : copyWithCount(stack, stack.stackSize - take);
                    placed -= take;
                }
            }
            if (missing == 0) return true;
        }
        return false;
    }

    private static ItemStack find(List<ItemStack> kinds, ItemStack stack) {
        for (ItemStack kind : kinds) {
            if (sameItem(stack, kind)) return kind;
        }
        return null;
    }

    private boolean installed(Stock next, Ingredient input, ItemStack kind) {
        if (input == special) return sameItem(next.special, kind);
        for (ItemStack stack : next.inputs) {
            if (sameItem(stack, kind)) return true;
        }
        return false;
    }

    private int place(Stock next, Ingredient input, ItemStack kind, int amount) {
        if (input == special) {
            if (next.special != null && !sameItem(next.special, kind)) return 0;
            int total = amount + (next.special == null ? 0 : next.special.stackSize);
            if (total < 0 || capacity.limit(-1, kind) < total) return 0;
            next.special = copyWithCount(kind, total);
            return amount;
        }
        int left = amount;
        for (int pass = 0; pass < 2; pass++) {
            for (int i = 0; i < next.inputs.length && left > 0; i++) {
                if (capacity.itemLane(i) != input.lane) continue;
                ItemStack stack = next.inputs[i];
                if (pass == 0 ? !sameItem(stack, kind) : stack != null) continue;
                int held = stack == null ? 0 : stack.stackSize;
                int put = Math.min(left, capacity.limit(i, kind) - held);
                if (put <= 0) continue;
                next.inputs[i] = copyWithCount(kind, held + put);
                left -= put;
            }
        }
        return amount - left;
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
