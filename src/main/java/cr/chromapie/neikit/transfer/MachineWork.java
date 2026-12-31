package cr.chromapie.neikit.transfer;

import java.io.IOException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.PacketBuffer;
import net.minecraftforge.fluids.FluidStack;

import cr.chromapie.neikit.preparation.StockMoves;
import cr.chromapie.neikit.transfer.TransferPlanner.Stock;
import gregtech.api.metatileentity.MetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEBasicMachine;
import gregtech.api.metatileentity.implementations.MTEMultiBlockBase;
import gregtech.api.recipe.RecipeMap;
import gregtech.api.util.GTOreDictUnificator;

final class MachineWork {
    private static final int START_TIMEOUT = 20;
    private static final int NEXT_CYCLE_TIMEOUT = 3;
    private static final int STALL_TIMEOUT = 300;
    private static final ItemStack[] NO_ITEMS = new ItemStack[0];
    private static final FluidStack[] NO_FLUIDS = new FluidStack[0];

    final int submitted;
    private final MachinePorts ports;
    private final MachineRecipe consumables;
    private final Expected expected;
    private final String map;
    private Stock installed;
    private State previous;
    private int idle;
    private int active;
    int completed;
    int progress;
    int duration;
    boolean running;

    MachineWork(MachinePorts ports, MachineRecipe recipe, Expected expected, String map, int submitted, Stock installed) {
        this.ports = ports;
        this.submitted = submitted;
        this.expected = expected;
        this.map = map;
        consumables = new MachineRecipe();
        for (MachineRecipe.Ingredient input : recipe.inputs) if (input.amount > 0) consumables.inputs.add(input);
        if (recipe.special != null && recipe.special.amount > 0) consumables.special = recipe.special;
        consumables.fluids.addAll(recipe.fluids);
        this.installed = stock(installed);
        previous = new State(ports.controller);
    }

    int active() {
        return active;
    }

    boolean tick() {
        MetaTileEntity controller = ports.controller;
        if (!controller.isValid()) return true;
        State current = new State(controller);
        boolean sameMap = sameMap(controller);
        boolean cycleDone = (sameMap || current.recipesDone >= 0) && previous.finished(current);
        boolean started = current.duration > 0 && (previous.duration == 0 || cycleDone);
        if (cycleDone) {
            completed += active;
            active = 0;
        }
        if (completed >= submitted || !sameMap) return true;
        if (started) {
            Stock remaining = stock(ports.snapshot(false));
            int consumed = consumed(consumables, ports, installed, remaining);
            if (expected != null && !expected.matches(controller)) return true;
            active = Math.min(submitted - completed, consumed);
            if (active == 0) return true;
            installed = remaining;
        }
        if (!started && !cycleDone && active > 0 && (current.duration != previous.duration
                || current.progress >= 0 && current.progress < previous.progress)) return true;
        if (cycleDone && !started && !hasInputs()) return true;

        progress = current.progress;
        duration = current.duration;
        running = active > 0 && progress > 0 && progress > previous.progress && !current.stalled;
        previous = current;
        if (started || running || cycleDone) idle = 0;
        else idle++;
        if (current.duration > 0) return active == 0 && idle >= STALL_TIMEOUT;
        if (controller instanceof MTEBasicMachine && completed > 0 && ((MTEBasicMachine) controller).mOutputBlocked > 0) {
            return true;
        }
        return idle >= (completed > 0 ? NEXT_CYCLE_TIMEOUT : START_TIMEOUT);
    }

    private boolean hasInputs() {
        return new TransferPlanner(consumables, null, installed, ports).currentCrafts() > 0;
    }

    private boolean sameMap(MetaTileEntity controller) {
        RecipeMap<?> current = controller instanceof MTEBasicMachine ? ((MTEBasicMachine) controller).getRecipeMap()
                : ((MTEMultiBlockBase) controller).getRecipeMap();
        return Objects.equals(map, current == null ? null : current.unlocalizedName);
    }

    private static Stock stock(Stock source) {
        ItemStack[] items = new ItemStack[source.inputs.length];
        for (int i = 0; i < items.length; i++) if (source.inputs[i] != null) items[i] = source.inputs[i].copy();
        Stock result = new Stock(items, NO_ITEMS, NO_ITEMS, NO_ITEMS);
        result.special = source.special == null ? null : source.special.copy();
        result.tanks = new FluidStack[source.tanks.length];
        for (int i = 0; i < result.tanks.length; i++) if (source.tanks[i] != null) result.tanks[i] = source.tanks[i].copy();
        return result;
    }

    static int consumed(MachineRecipe recipe, TransferPlanner.Capacity ports, Stock before, Stock after) {
        if (recipe.inputs.isEmpty() && recipe.special == null && recipe.fluids.isEmpty()) return 0;
        ItemStack[] items = new ItemStack[before.inputs.length];
        Stock removed = new Stock(items, NO_ITEMS, NO_ITEMS, NO_ITEMS);
        Map<Resource, Long> remaining = new HashMap<>();
        for (int i = 0; i < after.inputs.length; i++) {
            ItemStack stack = after.inputs[i];
            if (stack != null && stack.stackSize > 0) remaining.merge(Resource.item(ports.itemLane(i), stack), (long) stack.stackSize, Long::sum);
        }
        for (int i = 0; i < items.length; i++) {
            ItemStack stack = before.inputs[i];
            if (stack == null || stack.stackSize <= 0) continue;
            int consumed = removed(remaining, Resource.item(ports.itemLane(i), stack), stack.stackSize);
            if (consumed > 0) items[i] = StockMoves.copyWithCount(stack, consumed);
        }
        if (before.special != null) {
            int left = StockMoves.sameItem(before.special, after.special) ? after.special.stackSize : 0;
            if (before.special.stackSize > left) removed.special = StockMoves.copyWithCount(before.special, before.special.stackSize - left);
        }
        remaining.clear();
        removed.tanks = new FluidStack[before.tanks.length];
        for (int i = 0; i < after.tanks.length; i++) {
            FluidStack fluid = after.tanks[i];
            if (fluid != null && fluid.amount > 0) remaining.merge(Resource.fluid(ports.tankLane(i), fluid), (long) fluid.amount, Long::sum);
        }
        for (int i = 0; i < before.tanks.length; i++) {
            FluidStack fluid = before.tanks[i];
            if (fluid == null || fluid.amount <= 0) continue;
            int consumed = removed(remaining, Resource.fluid(ports.tankLane(i), fluid), fluid.amount);
            if (consumed > 0) removed.tanks[i] = new FluidStack(fluid, consumed);
        }
        return new TransferPlanner(recipe, null, removed, ports).currentCrafts();
    }

    private static int removed(Map<Resource, Long> remaining, Resource key, int amount) {
        long available = remaining.getOrDefault(key, 0L);
        if (available == 0) return amount;
        int kept = (int) Math.min(amount, available);
        remaining.put(key, available - kept);
        return amount - kept;
    }

    private static final class Resource {
        final int lane;
        final Object type;
        final int damage;
        final NBTTagCompound tag;

        Resource(int lane, Object type, int damage, NBTTagCompound tag) {
            this.lane = lane;
            this.type = type;
            this.damage = damage;
            this.tag = tag;
        }

        static Resource item(int lane, ItemStack stack) {
            return new Resource(lane, stack.getItem(), stack.getItemDamage(), stack.getTagCompound());
        }

        static Resource fluid(int lane, FluidStack stack) {
            return new Resource(lane, stack.getFluid(), 0, stack.tag);
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof Resource)) return false;
            Resource resource = (Resource) other;
            return lane == resource.lane && type == resource.type && damage == resource.damage && Objects.equals(tag, resource.tag);
        }

        @Override
        public int hashCode() {
            return Objects.hash(lane, type, damage, tag);
        }
    }

    private static final class State {
        final int progress;
        final int duration;
        final long recipesDone;
        final boolean stalled;

        State(MetaTileEntity controller) {
            if (controller instanceof MTEBasicMachine) {
                MTEBasicMachine machine = (MTEBasicMachine) controller;
                progress = machine.mProgresstime;
                duration = Math.max(0, machine.mMaxProgresstime);
                stalled = machine.mStuttering && progress <= 0;
                recipesDone = -1;
            } else {
                MTEMultiBlockBase machine = (MTEMultiBlockBase) controller;
                progress = machine.mProgresstime;
                duration = Math.max(0, machine.mMaxProgresstime);
                stalled = false;
                recipesDone = machine.recipesDone;
            }
        }

        boolean finished(State next) {
            if (duration <= 0) return false;
            if (recipesDone >= 0) return next.recipesDone > recipesDone;
            // Basic machines reset progress to zero before attempting the next recipe.
            return progress >= duration - 1 && next.progress == 0 && !next.stalled;
        }
    }

    static final class Expected {
        private static final int MAX_OUTPUTS = 64;
        final ItemStack[] items;
        final FluidStack[] fluids;

        Expected(ItemStack[] items, FluidStack[] fluids) {
            this.items = items == null ? NO_ITEMS : items;
            this.fluids = fluids == null ? NO_FLUIDS : fluids;
        }

        void write(PacketBuffer buffer) throws IOException {
            if (items.length > MAX_OUTPUTS || fluids.length > MAX_OUTPUTS) throw new IOException("Too many recipe outputs");
            buffer.writeByte(items.length);
            for (ItemStack output : items) buffer.writeItemStackToBuffer(output);
            buffer.writeByte(fluids.length);
            for (FluidStack output : fluids) {
                buffer.writeNBTTagCompoundToBuffer(output == null ? null : output.writeToNBT(new NBTTagCompound()));
            }
        }

        static Expected read(PacketBuffer buffer) throws IOException {
            int count = buffer.readUnsignedByte();
            if (count > MAX_OUTPUTS) throw new IOException("Too many item outputs");
            ItemStack[] items = new ItemStack[count];
            for (int i = 0; i < count; i++) items[i] = buffer.readItemStackFromBuffer();
            count = buffer.readUnsignedByte();
            if (count > MAX_OUTPUTS) throw new IOException("Too many fluid outputs");
            FluidStack[] fluids = new FluidStack[count];
            for (int i = 0; i < count; i++) fluids[i] = FluidStack.loadFluidStackFromNBT(buffer.readNBTTagCompoundFromBuffer());
            return new Expected(items, fluids);
        }

        boolean matches(MetaTileEntity controller) {
            if (controller instanceof MTEBasicMachine) {
                MTEBasicMachine basic = (MTEBasicMachine) controller;
                return itemsMatch(basic.mOutputItems) && (basic.mOutputFluid == null || fluidMatches(basic.mOutputFluid));
            }
            MTEMultiBlockBase multi = (MTEMultiBlockBase) controller;
            return itemsMatch(multi.mOutputItems) && (multi.mOutputFluids == null
                    || Arrays.stream(multi.mOutputFluids).allMatch(this::fluidMatches));
        }

        private boolean itemsMatch(ItemStack[] outputs) {
            if (outputs == null) return true;
            for (ItemStack output : outputs) {
                if (output != null && Arrays.stream(items).noneMatch(expected -> sameOutput(expected, output))) return false;
            }
            return true;
        }

        private static boolean sameOutput(ItemStack expected, ItemStack actual) {
            if (expected == null) return false;
            if (StockMoves.sameItem(expected, actual)) return true;
            return StockMoves.sameItem(GTOreDictUnificator.get(expected), actual);
        }

        private boolean fluidMatches(FluidStack output) {
            return output == null || Arrays.stream(fluids).anyMatch(output::isFluidEqual);
        }
    }
}
