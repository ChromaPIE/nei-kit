package cr.chromapie.neikit.transfer;

import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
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
import gregtech.api.interfaces.metatileentity.IMetaTileEntity;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.metatileentity.MetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEBasicMachine;
import gregtech.api.metatileentity.implementations.MTEBasicTank;
import gregtech.api.metatileentity.implementations.MTEHatchInputBus;
import gregtech.api.metatileentity.implementations.MTEHatchMultiInput;
import gregtech.api.metatileentity.implementations.MTEMultiBlockBase;
import gregtech.api.objects.ItemData;
import gregtech.api.recipe.RecipeMap;
import gregtech.api.util.GTOreDictUnificator;
import gregtech.api.util.GTRecipe;
import gregtech.api.util.GTRecipe.RecipeItemInput;
import gregtech.api.util.GTUtility;
import gregtech.api.util.GTUtility.ItemId;
import gregtech.api.util.item.GhostCircuitItemStackHandler;
import gregtech.common.tileentities.machines.IDualInputHatch;
import gregtech.common.tileentities.machines.MTEHatchInputBusME;

final class MachinePorts implements TransferPlanner.Capacity {
    private static final Map<MetaTileEntity, Map<MetaTileEntity, Set<ItemStack>>> INSTALLED_TOOLS = new WeakHashMap<>();

    private final List<Input> inputs = new ArrayList<>();
    private final List<Input> coverSlots = new ArrayList<>();
    private final List<IItemHandlerModifiable> covers;
    private final Map<ItemId, Boolean> knownTools = new HashMap<>();
    private final List<Tank> tanks = new ArrayList<>();
    private final List<MetaTileEntity> owners = new ArrayList<>();
    private final List<GhostCircuitItemStackHandler> circuits = new ArrayList<>();
    private final MTEBasicMachine basic;
    private final IInventory staged;
    private final EntityPlayerMP player;
    private final int mold;
    private final List<ItemStack> molds;
    private final Container container;
    private final MetaTileEntity openedOwner;
    private final ChunkPosition opened;
    private final IntSyncValue selector;
    final MetaTileEntity controller;
    private final MachineRecipe recipe;

    MachinePorts(EntityPlayerMP player, MachineRecipe recipe, MetaTileEntity controller, List<Port> group,
            ChunkPosition opened) {
        this.player = player;
        this.recipe = recipe;
        this.controller = controller;
        this.container = player.openContainer;
        this.opened = opened;
        openedOwner = machine(player.worldObj, opened);
        basic = controller instanceof MTEBasicMachine ? (MTEBasicMachine) controller : null;
        staged = Preparation.subscribedItems(player);
        molds = recipe.ordered ? Collections.emptyList() : MachineWindow.virtualMolds(container);
        selector = molds.isEmpty() ? null : MachineWindow.Modular.moldSelector(container);
        mold = recipe.moldIndex(molds);
        covers = MachineWindow.coverInventories(container, openedOwner);
        for (IItemHandlerModifiable cover : covers) {
            for (int i = 0; i < cover.getSlots(); i++) coverSlots.add(new Input(openedOwner, cover, i, -1));
        }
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
        if (!recipe.ordered && MachineWindow.GregTech.canConfigureCircuit(owner)) {
            circuits.add(new GhostCircuitItemStackHandler(owner));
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
    public int coverLimit(int slot, ItemStack stack) {
        Input target = coverSlots.get(slot);
        return target.handler.isItemValid(target.index, stack)
                ? Math.min(target.handler.getSlotLimit(target.index), stack.getMaxStackSize()) : 0;
    }

    @Override
    public boolean reusableItem(int slot, ItemStack stack) {
        if (stack == null || stack.stackSize != 1) return false;
        Map<MetaTileEntity, Set<ItemStack>> tools = INSTALLED_TOOLS.get(controller);
        MetaTileEntity owner = slot < 0 ? basic : inputs.get(slot).owner;
        Set<ItemStack> ownerTools = tools == null ? null : tools.get(owner);
        if (ownerTools != null && ownerTools.contains(stack)) return true;
        return basic != null && slot >= 0 && knownTools.computeIfAbsent(ItemId.create(stack), id -> exclusivelyReusable(stack));
    }

    private boolean exclusivelyReusable(ItemStack stack) {
        RecipeMap<?> map = basic.getRecipeMap();
        if (!registeredTool(map, stack)) return false;
        ItemData association = GTOreDictUnificator.getAssociation(stack);
        for (GTRecipe candidate : map.getAllRecipes()) {
            for (RecipeItemInput input : candidate.getCachedCombinedItemInputs()) {
                if (input.inputAmount > 0 && input.matchesRecipe(association, stack)) return false;
            }
        }
        return true;
    }

    private static boolean registeredTool(RecipeMap<?> map, ItemStack stack) {
        if (map == null || GTUtility.isAnyIntegratedCircuit(stack)) return false;
        Set<ItemId> reusable = map.getNonConsumedInputItemIds();
        return reusable.contains(ItemId.create(stack)) || reusable.contains(ItemId.createAsWildcardWithNBT(stack))
                || stack.hasTagCompound() && MachineRecipe.content(stack) == null
                        && (reusable.contains(ItemId.createWithoutNBT(stack)) || reusable.contains(ItemId.createAsWildcard(stack)));
    }

    @Override
    public int limit(int slot, ItemStack stack) {
        return limit(slot, stack, null);
    }

    @Override
    public int limit(int slot, ItemStack stack, ItemStack[] contents) {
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
            boolean allowed = contents != null && bus.getClass() == MTEHatchInputBus.class && !bus.disableLimited
                    ? limitedBusInput(bus, target.index, stack, contents)
                    : bus.allowPutStack(base, target.index, base.getFrontFacing(), stack);
            if (!allowed) return 0;
        }
        return target.owner.getStackSizeLimit(target.index, stack);
    }

    private boolean limitedBusInput(MTEHatchInputBus bus, int target, ItemStack stack, ItemStack[] contents) {
        if (!bus.disableFilter && bus.mRecipeMap != null && !bus.mRecipeMap.containsInput(stack)) return false;
        // Evaluate GT's one-stack rule with removals and additions already selected by the planner.
        ItemStack[] current = new ItemStack[bus.getSizeInventory()];
        for (int i = 0; i < current.length; i++) current[i] = bus.getStackInSlot(i);
        for (int i = 0; i < inputs.size(); i++) {
            Input input = inputs.get(i);
            if (input.owner == bus) current[input.index] = contents[i];
        }
        ItemStack unified = GTOreDictUnificator.get_nocopy(stack);
        for (int i = 0; i < current.length; i++) {
            if (GTUtility.areStacksEqual(unified, current[i])) return i == target;
        }
        return current[target] == null;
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
        if (includeInventory) {
            state.cover = new ItemStack[coverSlots.size()];
            for (int i = 0; i < state.cover.length; i++) {
                ItemStack stack = coverSlots.get(i).get();
                state.cover[i] = stack == null ? null : stack.copy();
            }
            if (!recipe.fluids.isEmpty()) state.stagedFluids = Preparation.subscribedFluids(player).toArray(new FluidStack[0]);
        }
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
        if (recipe.circuit > 0 && circuits.isEmpty()) return false;
        return selector == null || basic == null || !running() || currentMold(selector) == mold;
    }

    boolean apply(Stock before, Stock after) {
        if (player.openContainer != container || !controller.isValid() || openedOwner == null
                || machine(player.worldObj, opened) != openedOwner || MachineWindow.tile(container) != openedOwner.getBaseMetaTileEntity()
                || !container.canInteractWith(player) || player.inventory.getItemStack() != null) return false;
        if (selector != null && MachineWindow.Modular.moldSelector(container) != selector) return false;
        boolean coverChanged = false;
        for (int i = 0; i < after.cover.length; i++) coverChanged |= before.cover[i] != after.cover[i];
        if (coverChanged && !sameCovers()) return false;
        for (int i = 0; i < after.cover.length; i++) {
            ItemStack next = after.cover[i];
            if (before.cover[i] != next && next != null && next.stackSize > coverLimit(i, next)) return false;
        }
        FluidStack[] current = new FluidStack[tanks.size()];
        for (int i = 0; i < tanks.size(); i++) current[i] = tanks.get(i).read.get();
        for (int i = 0; i < tanks.size(); i++) {
            if (before.tanks[i] == after.tanks[i]) continue;
            FluidStack previous = before.tanks[i];
            FluidStack next = after.tanks[i];
            if (!sameFluid(previous, current[i]) || next == null || next.amount > tankLimit(i, next, current)) return false;
        }
        Deque<Runnable> undo = new ArrayDeque<>();
        try {
            if (selector != null) {
                int previous = currentMold(selector);
                if (previous != mold) {
                    if (basic != null && running()) return false;
                    undo.push(() -> selectMold(previous));
                    selectMold(mold);
                }
            }
            configureCircuits(undo);
            for (int i = 0; i < after.tanks.length; i++) {
                if (before.tanks[i] == after.tanks[i]) continue;
                Tank tank = tanks.get(i);
                FluidStack stored = before.tanks[i];
                undo.push(() -> tank.write.accept(stored));
                tank.write.accept(after.tanks[i]);
                if (!sameFluid(after.tanks[i], tank.read.get())) throw new IllegalStateException("Hatch rejected fluid");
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
                    if (!sameFluid(before.outputTank, basic.getDrainableStack())) {
                        throw new IllegalStateException("Output tank changed before transfer");
                    }
                    undo.push(() -> basic.setDrainableStack(before.outputTank));
                    basic.setDrainableStack(after.outputTank);
                    if (!sameFluid(after.outputTank, basic.getDrainableStack())) {
                        throw new IllegalStateException("Machine rejected output tank update");
                    }
                }
            }
            for (int i = 0; i < after.cover.length; i++) {
                Input slot = coverSlots.get(i);
                set(undo, slot.handler, slot.index, before.cover[i], after.cover[i]);
            }
            for (int i = 0; i < after.staged.length; i++) {
                if (after.staged[i] == before.staged[i]) continue;
                int slot = i;
                if (!ItemStack.areItemStacksEqual(before.staged[slot], staged.getStackInSlot(slot))) {
                    throw new IllegalStateException("Preparation stock changed before transfer");
                }
                undo.push(() -> staged.setInventorySlotContents(slot, before.staged[slot]));
                staged.setInventorySlotContents(slot, after.staged[slot]);
                if (!ItemStack.areItemStacksEqual(after.staged[slot], staged.getStackInSlot(slot))) {
                    throw new IllegalStateException("Preparation storage rejected item");
                }
            }
            for (int i = 0; i < after.player.length; i++) {
                if (after.player[i] == before.player[i]) continue;
                int slot = playerSlot(i, after.player.length);
                if (!ItemStack.areItemStacksEqual(before.player[i], player.inventory.mainInventory[slot])) {
                    throw new IllegalStateException("Player inventory changed before transfer");
                }
                ItemStack stored = before.player[i];
                undo.push(() -> player.inventory.mainInventory[slot] = stored);
                player.inventory.mainInventory[slot] = after.player[i];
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
        rememberTools(after);
        if (coverChanged) openedOwner.markDirty();
        for (MetaTileEntity owner : owners) owner.getBaseMetaTileEntity().markInventoryBeenModified();
        if (basic == null) ((MTEMultiBlockBase) controller).scheduleRecipeCheckImmediate();
        player.inventory.markDirty();
        container.detectAndSendChanges();
        return true;
    }

    private boolean sameCovers() {
        List<IItemHandlerModifiable> current = MachineWindow.coverInventories(container, openedOwner);
        if (current.size() != covers.size()) return false;
        for (int i = 0; i < covers.size(); i++) if (current.get(i) != covers.get(i)) return false;
        return true;
    }

    private void rememberTools(Stock after) {
        Map<MetaTileEntity, Set<ItemStack>> tools = INSTALLED_TOOLS.computeIfAbsent(controller, key -> new WeakHashMap<>());
        for (Input input : inputs) tools.remove(input.owner);
        RecipeMap<?> map = basic != null ? basic.getRecipeMap() : ((MTEMultiBlockBase) controller).getRecipeMap();
        for (int i = 0; i < after.reusableInputs.length; i++) {
            if (!after.reusableInputs[i]) continue;
            Input input = inputs.get(i);
            ItemStack stack = input.get();
            if (stack == null || stack.stackSize != 1 || !registeredTool(map, stack)) continue;
            tools.computeIfAbsent(input.owner, key -> Collections.newSetFromMap(new IdentityHashMap<>())).add(stack);
        }
        if (basic != null && recipe.special != null && recipe.special.reusable()) {
            ItemStack tool = basic.inventoryHandler.getStackInSlot(basic.getSpecialSlotIndex());
            if (tool != null && tool.stackSize == 1 && recipe.special.accepts(tool)) {
                tools.computeIfAbsent(basic, key -> Collections.newSetFromMap(new IdentityHashMap<>())).add(tool);
            }
        }
        if (tools.isEmpty()) INSTALLED_TOOLS.remove(controller);
    }

    private static boolean sameFluid(FluidStack expected, FluidStack actual) {
        return expected == null ? actual == null : expected.isFluidStackIdentical(actual);
    }

    private static void set(Deque<Runnable> undo, IItemHandlerModifiable slots, int index, ItemStack before, ItemStack after) {
        if (after == before) return;
        ItemStack current = slots.getStackInSlot(index);
        if (!ItemStack.areItemStacksEqual(before, current)) throw new IllegalStateException("Item changed before transfer");
        undo.push(() -> slots.setStackInSlot(index, current));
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
            int setting = configured ? -1 : recipe.circuit;
            circuit.setCircuitConfig(setting);
            if (circuit.getCircuitConfig() != setting) throw new IllegalStateException("Machine rejected circuit setting");
            configured = true;
        }
    }

    private static int currentMold(IntSyncValue selector) {
        selector.updateCacheFromSource(false);
        return selector.getIntValue();
    }

    private void selectMold(int index) {
        if (currentMold(selector) == index) return;
        // The GTNR singleblock selector requires empty inputs while changing molds.
        ItemStack[] held = new ItemStack[basic == null ? 0 : inputs.size()];
        FluidStack fluid = basic == null ? null : basic.getFillableStack();
        for (int i = 0; i < held.length; i++) held[i] = inputs.get(i).get();
        try {
            for (int i = 0; i < held.length; i++) {
                if (held[i] != null) basic.inventoryHandler.setStackInSlot(inputs.get(i).index, null);
            }
            if (fluid != null) basic.setFillableStack(null);
            selector.setIntValue(index, true, false);
            if (currentMold(selector) != index) throw new IllegalStateException("GTNR rejected virtual mold setting");
        } finally {
            for (int i = 0; i < held.length; i++) {
                if (held[i] != null) basic.inventoryHandler.setStackInSlot(inputs.get(i).index, held[i]);
            }
            if (fluid != null) basic.setFillableStack(fluid);
        }
        selector.notifyUpdate();
    }

    private static final class Input {
        final MetaTileEntity owner;
        final IItemHandlerModifiable handler;
        final int index;
        final int lane;

        Input(MetaTileEntity owner, int index, int lane) {
            this(owner, owner.getInventoryHandler(), index, lane);
        }

        Input(MetaTileEntity owner, IItemHandlerModifiable handler, int index, int lane) {
            this.owner = owner;
            this.handler = handler;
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
