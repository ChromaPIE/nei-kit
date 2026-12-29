package cr.chromapie.neikit.transfer;

import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.ChunkPosition;
import net.minecraft.world.World;
import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.FluidTankInfo;

import org.apache.logging.log4j.LogManager;

import com.cleanroommc.modularui.utils.item.IItemHandlerModifiable;
import com.cleanroommc.modularui.value.sync.IntSyncValue;

import cr.chromapie.neikit.MachineSnapshot;
import cr.chromapie.neikit.MachineSnapshot.Port;
import cr.chromapie.neikit.MachineWindow;
import cr.chromapie.neikit.NeiKit;
import cr.chromapie.neikit.preparation.Preparation;
import cr.chromapie.neikit.preparation.StockMoves;
import cr.chromapie.neikit.transfer.TransferPlanner.Stock;
import gregtech.api.interfaces.IConfigurationCircuitSupport;
import gregtech.api.interfaces.metatileentity.IMetaTileEntity;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.metatileentity.MetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEBasicMachine;
import gregtech.api.metatileentity.implementations.MTEBasicTank;
import gregtech.api.metatileentity.implementations.MTEHatchInputBus;
import gregtech.api.metatileentity.implementations.MTEHatchMultiInput;
import gregtech.api.metatileentity.implementations.MTEMultiBlockBase;
import gregtech.api.util.item.GhostCircuitItemStackHandler;
import gregtech.common.tileentities.machines.IDualInputHatch;
import gregtech.common.tileentities.machines.MTEHatchInputBusME;

final class MachinePorts implements TransferPlanner.Capacity {
    private final List<Input> inputs = new ArrayList<>();
    private final List<Tank> tanks = new ArrayList<>();
    private final List<MetaTileEntity> owners = new ArrayList<>();
    private final List<GhostCircuitItemStackHandler> circuits = new ArrayList<>();
    private final MTEBasicMachine basic;
    private final IInventory staged;
    private final EntityPlayerMP player;
    private final int mold;
    private final List<ItemStack> molds;
    private final Container container;
    final MetaTileEntity controller;
    private final MachineRecipe recipe;

    MachinePorts(EntityPlayerMP player, MachineRecipe recipe, MetaTileEntity controller, List<Port> group,
            ChunkPosition opened) {
        this.player = player;
        this.recipe = recipe;
        this.controller = controller;
        this.container = player.openContainer;
        basic = controller instanceof MTEBasicMachine ? (MTEBasicMachine) controller : null;
        staged = Preparation.subscribedItems(player);
        molds = MachineWindow.virtualMolds(container);
        mold = recipe.moldIndex(molds);
        if (basic != null) {
            for (int i = 0; i < basic.mInputSlotCount; i++) inputs.add(new Input(basic, basic.getInputSlot() + i, -1));
            if (basic.getCapacity() > 0) singleTank(basic, -1);
            register(basic);
        } else {
            for (Port port : group) if (port.pos.equals(opened)) addPort(port);
            for (Port port : group) if (!port.pos.equals(opened)) addPort(port);
        }
    }

    static MetaTileEntity machine(World world, ChunkPosition pos) {
        if (!world.blockExists(pos.chunkPosX, pos.chunkPosY, pos.chunkPosZ)) return null;
        TileEntity tile = world.getTileEntity(pos.chunkPosX, pos.chunkPosY, pos.chunkPosZ);
        if (!(tile instanceof IGregTechTileEntity) || tile.isInvalid()) return null;
        IMetaTileEntity machine = ((IGregTechTileEntity) tile).getMetaTileEntity();
        return machine instanceof MetaTileEntity ? (MetaTileEntity) machine : null;
    }

    private void register(MetaTileEntity owner) {
        if (owners.contains(owner)) return;
        owners.add(owner);
        if (!recipe.ordered && owner instanceof IConfigurationCircuitSupport && ((IConfigurationCircuitSupport) owner).allowSelectCircuit()) {
            int slot = ((IConfigurationCircuitSupport) owner).getCircuitSlot();
            if (slot < 0 || slot >= owner.getInventoryHandler().getSlots()) return;
            ItemStack current = owner.getInventoryHandler().getStackInSlot(slot);
            if (current == null || current.stackSize == 0) circuits.add(new GhostCircuitItemStackHandler(owner));
        }
    }

    private void addPort(Port port) {
        if (port.networked || port.kinds == 0) return;
        MetaTileEntity owner = machine(player.worldObj, port.pos);
        if (!(owner instanceof MTEBasicTank)) return;
        register(owner);
        int lane = recipe.ordered ? port.index : -1;
        if (port.canRoute(MachineSnapshot.ITEM)) {
            int first = inputs.size();
            int start = MachineWindow.hasManualMoldSlots(owner) ? ((MTEHatchInputBus) owner).getCircuitSlot() + 1 : 0;
            for (int i = start; i < owner.getInventoryHandler().getSlots(); i++) {
                if (!MachineWindow.GregTech.itemSlot(owner, i)) continue;
                inputs.add(new Input(owner, i, lane));
                if (recipe.ordered && owner.getInventoryHandler().getStackInSlot(i) != null) {
                    Input occupied = inputs.get(inputs.size() - 1);
                    inputs.subList(first, inputs.size()).clear();
                    inputs.add(occupied);
                    break;
                }
            }
            if (recipe.ordered && inputs.size() > first + 1) inputs.subList(first + 1, inputs.size()).clear();
        }
        if (!port.canRoute(MachineSnapshot.FLUID)) return;
        MTEBasicTank hatch = (MTEBasicTank) owner;
        if (owner instanceof MTEHatchInputBus && !(owner instanceof IDualInputHatch)) {
            hatch = ((MTEMultiBlockBase) controller).mInputHatches.stream()
                    .filter(input -> input.getBaseMetaTileEntity() == owner.getBaseMetaTileEntity()).findFirst().orElse(null);
            if (hatch == null) return;
        }
        if (hatch instanceof MTEHatchMultiInput || hatch instanceof IDualInputHatch) {
            indexedTanks(hatch, lane);
        } else if (hatch.getCapacity() > 0) singleTank(hatch, lane);
    }

    private void singleTank(MTEBasicTank owner, int lane) {
        tanks.add(new Tank(owner, lane, owner.getCapacity(), owner::getFillableStack, owner::setFillableStack));
    }

    private void indexedTanks(MTEBasicTank owner, int lane) {
        FluidTankInfo[] info = owner.getTankInfo(ForgeDirection.UNKNOWN);
        if (info == null) return;
        int first = tanks.size();
        for (int i = 0; i < info.length; i++) {
            if (info[i] == null || info[i].capacity <= 0) continue;
            int slot = i;
            Tank tank;
            if (owner instanceof MTEHatchMultiInput) {
                MTEHatchMultiInput multi = (MTEHatchMultiInput) owner;
                tank = new Tank(owner, lane, info[i].capacity, () -> multi.getFluid(slot), value -> multi.setFluid(value, slot));
            } else {
                try {
                    Method get = owner.getClass().getMethod("getFluid", int.class);
                    Method set = owner.getClass().getMethod("setFluid", FluidStack.class, int.class);
                    tank = new Tank(owner, lane, info[i].capacity, () -> (FluidStack) invoke(get, owner, slot),
                            value -> invoke(set, owner, value, slot));
                } catch (NoSuchMethodException e) {
                    return;
                }
            }
            if (recipe.ordered && tanks.size() > first) {
                if (info[i].fluid == null) continue;
                tanks.remove(first);
            }
            tanks.add(tank);
            if (recipe.ordered && info[i].fluid != null) break;
        }
    }

    private static Object invoke(Method method, Object target, Object... args) {
        try {
            return method.invoke(target, args);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override public int itemLane(int slot) { return inputs.get(slot).lane; }
    @Override public int tankLane(int slot) { return tanks.get(slot).lane; }
    @Override public boolean keepUnrelated() { return basic == null; }

    @Override
    public int limit(int slot, ItemStack stack) {
        if (slot < 0) {
            if (basic == null) return 0;
            slot = basic.getSpecialSlotIndex();
            return basic.inventoryHandler.isItemValid(slot, stack) ? basic.getStackSizeLimit(slot, stack) : 0;
        }
        Input target = inputs.get(slot);
        if (!target.handler.isItemValid(target.index, stack)) return 0;
        if (target.owner instanceof MTEHatchInputBus && !(target.owner instanceof IDualInputHatch)
                && !(target.owner instanceof MTEHatchInputBusME)) {
            MTEHatchInputBus bus = (MTEHatchInputBus) target.owner;
            IGregTechTileEntity base = bus.getBaseMetaTileEntity();
            if (!bus.allowPutStack(base, target.index, base.getFrontFacing(), stack)) return 0;
        }
        return target.owner.getStackSizeLimit(target.index, stack);
    }

    @Override
    public int tankLimit(int slot, FluidStack fluid, FluidStack[] contents) {
        Tank tank = tanks.get(slot);
        if (!tank.owner.canTankBeFilled() || !tank.owner.isFluidInputAllowed(fluid)) return 0;
        if (contents[slot] == null) {
            for (int i = 0; i < contents.length; i++) {
                if (i != slot && tanks.get(i).owner == tank.owner && fluid.isFluidEqual(contents[i])) return 0;
            }
        }
        return tank.capacity;
    }

    private static int playerSlot(int i, int length) {
        return (i + InventoryPlayer.getHotbarSize()) % length;
    }

    Stock snapshot(boolean includeInventory) {
        ItemStack[] items = new ItemStack[inputs.size()];
        for (int i = 0; i < items.length; i++) items[i] = inputs.get(i).get();
        ItemStack[] outputs = new ItemStack[basic == null ? 0 : basic.mOutputItems.length];
        ItemStack[] inventory = new ItemStack[includeInventory
                ? Math.min(StockMoves.PLAYER_STORAGE_SLOTS, player.inventory.mainInventory.length) : 0];
        ItemStack[] preparation = new ItemStack[includeInventory && staged != null ? staged.getSizeInventory() : 0];
        for (int i = 0; i < inventory.length; i++) inventory[i] = player.inventory.mainInventory[playerSlot(i, inventory.length)];
        for (int i = 0; i < preparation.length; i++) preparation[i] = staged.getStackInSlot(i);
        Stock state = new Stock(items, outputs, preparation, inventory);
        if (includeInventory && !recipe.fluids.isEmpty()) state.stagedFluids = Preparation.subscribedFluids(player).toArray(new FluidStack[0]);
        if (basic != null) {
            state.special = basic.inventoryHandler.getStackInSlot(basic.getSpecialSlotIndex());
            state.outputTank = basic.getDrainableStack();
            for (int i = 0; i < outputs.length; i++) outputs[i] = basic.inventoryHandler.getStackInSlot(basic.getOutputSlot() + i);
        }
        state.tanks = new FluidStack[tanks.size()];
        for (int i = 0; i < tanks.size(); i++) {
            FluidStack fluid = tanks.get(i).read.get();
            state.tanks[i] = fluid == null ? null : fluid.copy();
        }
        return state;
    }

    TransferPlanner planner(Stock stock) {
        return new TransferPlanner(recipe, mold < 0 ? null : molds.get(mold), stock, this);
    }

    boolean running() {
        return basic != null ? basic.mMaxProgresstime > 0 : ((MTEMultiBlockBase) controller).mMaxProgresstime > 0;
    }

    boolean canConfigure() {
        return recipe.circuit <= 0 || !circuits.isEmpty();
    }

    boolean apply(Stock before, Stock after) {
        FluidStack[] current = new FluidStack[tanks.size()];
        for (int i = 0; i < tanks.size(); i++) current[i] = tanks.get(i).read.get();
        for (int i = 0; i < tanks.size(); i++) {
            if (before.tanks[i] == after.tanks[i]) continue;
            FluidStack previous = before.tanks[i];
            FluidStack next = after.tanks[i];
            if (previous == null ? current[i] != null : !previous.isFluidStackIdentical(current[i])) return false;
            if (next == null || next.amount > tankLimit(i, next, current)) return false;
        }
        IntSyncValue selector = molds.isEmpty() ? null : MachineWindow.Modular.moldSelector(container);
        Deque<Runnable> undo = new ArrayDeque<>();
        try {
            if (selector != null) {
                selector.updateCacheFromSource(false);
                int previous = selector.getIntValue();
                if (previous != mold) {
                    if (basic != null && running()) return false;
                    undo.push(() -> selectMold(selector, previous, before));
                    if (!selectMold(selector, mold, before)) return false;
                }
            }
            configureCircuits(undo);
            for (int i = 0; i < after.tanks.length; i++) {
                if (before.tanks[i] == after.tanks[i]) continue;
                Tank tank = tanks.get(i);
                FluidStack stored = before.tanks[i];
                undo.push(() -> tank.write.accept(stored));
                tank.write.accept(after.tanks[i]);
                if (!after.tanks[i].isFluidStackIdentical(tank.read.get())) {
                    throw new IllegalStateException("Hatch rejected fluid");
                }
            }
            for (int i = 0; i < inputs.size(); i++) {
                Input input = inputs.get(i);
                set(undo, input.handler, input.index, before.inputs[i], after.inputs[i]);
            }
            if (basic != null) {
                for (int i = 0; i < after.outputs.length; i++) {
                    set(undo, basic.inventoryHandler, basic.getOutputSlot() + i, before.outputs[i], after.outputs[i]);
                }
                set(undo, basic.inventoryHandler, basic.getSpecialSlotIndex(), before.special, after.special);
                if (before.outputTank != after.outputTank) {
                    undo.push(() -> basic.setDrainableStack(before.outputTank));
                    basic.setDrainableStack(after.outputTank);
                }
            }
            for (int i = 0; i < after.staged.length; i++) {
                if (after.staged[i] == before.staged[i]) continue;
                int slot = i;
                undo.push(() -> staged.setInventorySlotContents(slot, before.staged[slot]));
                staged.setInventorySlotContents(i, after.staged[i]);
            }
            if (before.stagedFluids.length > 0
                    && !Preparation.consumeFluids(player, Arrays.asList(before.stagedFluids), Arrays.asList(after.stagedFluids))) {
                throw new IllegalStateException("Staged fluids changed before transfer");
            }
        } catch (RuntimeException error) {
            while (!undo.isEmpty()) {
                try {
                    undo.pop().run();
                } catch (RuntimeException rollback) {
                    error.addSuppressed(rollback);
                }
            }
            LogManager.getLogger(NeiKit.MOD_ID).warn("Machine rejected recipe transfer", error);
            return false;
        }
        for (int i = 0; i < after.player.length; i++) {
            if (after.player[i] != before.player[i]) player.inventory.mainInventory[playerSlot(i, after.player.length)] = after.player[i];
        }
        for (MetaTileEntity owner : owners) owner.getBaseMetaTileEntity().markInventoryBeenModified();
        if (basic == null) ((MTEMultiBlockBase) controller).scheduleRecipeCheckImmediate();
        player.inventory.markDirty();
        container.detectAndSendChanges();
        return true;
    }

    private static void set(Deque<Runnable> undo, IItemHandlerModifiable slots, int index, ItemStack before, ItemStack after) {
        if (after == before) return;
        undo.push(() -> slots.setStackInSlot(index, before));
        slots.setStackInSlot(index, after);
        if (!ItemStack.areItemStacksEqual(after, slots.getStackInSlot(index))) {
            throw new IllegalStateException("Machine rejected item");
        }
    }

    private void configureCircuits(Deque<Runnable> undo) {
        boolean configured = recipe.circuit <= 0;
        for (GhostCircuitItemStackHandler circuit : circuits) {
            if (circuit.getCircuitConfig() == recipe.circuit) configured = true;
        }
        for (GhostCircuitItemStackHandler circuit : circuits) {
            if (circuit.getCircuitConfig() == recipe.circuit || configured && !circuit.hasCircuit()) continue;
            ItemStack previous = circuit.getStackInSlot(0);
            undo.push(() -> circuit.setStackInSlot(0, previous));
            circuit.setCircuitConfig(configured ? -1 : recipe.circuit);
            configured = true;
        }
    }

    private boolean selectMold(IntSyncValue selector, int index, Stock before) {
        // GTNR only changes a singleblock mold with empty inputs. Hold the existing stock during selection.
        try {
            if (basic != null) {
                for (int i = 0; i < inputs.size(); i++) {
                    if (before.inputs[i] != null) basic.inventoryHandler.setStackInSlot(inputs.get(i).index, null);
                }
                if (before.tanks.length > 0 && before.tanks[0] != null) basic.setFillableStack(null);
            }
            selector.setIntValue(index, true, false);
            selector.notifyUpdate();
            return selector.getIntValue() == index;
        } finally {
            if (basic != null) {
                for (int i = 0; i < inputs.size(); i++) {
                    if (before.inputs[i] != null) basic.inventoryHandler.setStackInSlot(inputs.get(i).index, before.inputs[i]);
                }
                if (before.tanks.length > 0 && before.tanks[0] != null) basic.setFillableStack(before.tanks[0]);
            }
        }
    }

    private static final class Input {
        final MetaTileEntity owner;
        final IItemHandlerModifiable handler;
        final int index;
        final int lane;

        Input(MetaTileEntity owner, int index, int lane) {
            this.owner = owner;
            handler = owner.getInventoryHandler();
            this.index = index;
            this.lane = lane;
        }

        ItemStack get() {
            return handler.getStackInSlot(index);
        }
    }

    private static final class Tank {
        final MTEBasicTank owner;
        final int lane;
        final int capacity;
        final Supplier<FluidStack> read;
        final Consumer<FluidStack> write;

        Tank(MTEBasicTank owner, int lane, int capacity, Supplier<FluidStack> read, Consumer<FluidStack> write) {
            this.owner = owner;
            this.lane = lane;
            this.capacity = capacity;
            this.read = read;
            this.write = write;
        }
    }
}
