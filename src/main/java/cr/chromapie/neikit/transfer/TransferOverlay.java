package cr.chromapie.neikit.transfer;

import static cr.chromapie.neikit.NeiKit.DEBUG_AUTO_TRANSFER;
import static cr.chromapie.neikit.transfer.TransferNetwork.LOG;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import net.minecraft.block.Block;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.ChunkPosition;
import net.minecraftforge.fluids.FluidStack;

import org.lwjgl.opengl.GL11;

import com.cleanroommc.modularui.utils.item.SlotItemHandler;
import com.cleanroommc.modularui.value.sync.IntSyncValue;
import com.gtnewhorizons.modularui.common.internal.wrapper.BaseSlot;

import codechicken.lib.gui.GuiDraw;
import codechicken.nei.ItemStackAmount;
import codechicken.nei.NEIClientUtils;
import codechicken.nei.PositionedStack;
import codechicken.nei.api.IOverlayHandler;
import codechicken.nei.api.IRecipeOverlayRenderer;
import codechicken.nei.guihook.GuiContainerManager;
import codechicken.nei.item.ItemFluidDisplay;
import codechicken.nei.recipe.AutoCraftingManager;
import codechicken.nei.recipe.FurnaceRecipeHandler;
import codechicken.nei.recipe.GuiOverlayButton.ItemOverlayState;
import codechicken.nei.recipe.GuiRecipeTab;
import codechicken.nei.recipe.IRecipeHandler;
import codechicken.nei.recipe.Recipe.RecipeId;
import codechicken.nei.recipe.RecipeHandlerRef;
import codechicken.nei.recipe.StackInfo;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import cr.chromapie.neikit.MachineSnapshot;
import cr.chromapie.neikit.MachineSnapshot.Port;
import cr.chromapie.neikit.MachineWindow;
import cr.chromapie.neikit.MeContinuation;
import cr.chromapie.neikit.RecipeMachines;
import cr.chromapie.neikit.preparation.PreparationClient;
import cr.chromapie.neikit.preparation.StockMoves;
import cr.chromapie.neikit.transfer.MachineRecipe.FluidInput;
import cr.chromapie.neikit.transfer.MachineRecipe.Ingredient;
import cr.chromapie.neikit.transfer.TransferPlanner.Stock;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.metatileentity.MetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEBasicMachine;
import gregtech.api.metatileentity.implementations.MTEBasicTank;
import gregtech.api.metatileentity.implementations.MTEMultiBlockBase;
import gregtech.api.recipe.RecipeMap;
import gregtech.api.recipe.RecipeMaps;
import gregtech.api.util.GTModHandler;
import gregtech.api.util.GTRecipe;
import gregtech.api.util.GTOreDictUnificator;
import gregtech.api.util.GTUtility;
import gregtech.api.util.item.GhostCircuitItemStackHandler;
import gregtech.nei.GTNEIDefaultHandler;
import gregtech.nei.GTNEIDefaultHandler.CachedDefaultRecipe;
import gregtech.nei.GTNEIDefaultHandler.FixedPositionedStack;

@SideOnly(Side.CLIENT)
public final class TransferOverlay implements IOverlayHandler {
    private static final AtomicInteger IDS = new AtomicInteger();
    private static final Map<Integer, ProcessingRequest> REPLIES = new ConcurrentHashMap<>();
    private static final long REPLY_TIMEOUT = TimeUnit.SECONDS.toNanos(20);
    private static final long STALL_WAIT = TimeUnit.SECONDS.toNanos(15);
    private static volatile List<TransferOverlay> targets = Collections.emptyList();

    private final GuiContainer screen;
    private final MetaTileEntity open;
    private final ChunkPosition opened;
    private final ChunkPosition controller;
    private final MachineSnapshot snapshot;
    private final List<List<Port>> groups;
    private final Set<String> categories;
    private final List<ItemStack> molds;
    private final List<Slot> inputs = new ArrayList<>();
    private final List<Slot> outputs = new ArrayList<>();
    private Slot special;
    private Slot circuit;

    private TransferOverlay(GuiContainer gui, MetaTileEntity open, ChunkPosition opened, ChunkPosition controller,
            MachineSnapshot snapshot, RecipeMachines catalog) {
        this.screen = gui;
        this.open = open;
        this.opened = opened;
        this.controller = controller;
        this.snapshot = snapshot;
        groups = snapshot.inputGroups(opened.equals(controller) ? null : opened);
        molds = MachineWindow.virtualMolds(gui.inventorySlots);
        if (snapshot.recipeMap == null || !(open instanceof MTEBasicMachine) && singleModeController(gui, controller)) {
            Block block = gui.mc.theWorld.getBlock(controller.chunkPosX, controller.chunkPosY, controller.chunkPosZ);
            categories = catalog.matchingIds(block, RecipeMachines.pick(block, gui.mc.theWorld, gui.mc.thePlayer, controller));
        } else categories = Collections.emptySet();
        for (Object entry : gui.inventorySlots.inventorySlots) {
            Slot slot = (Slot) entry;
            Object handler = slot instanceof SlotItemHandler ? ((SlotItemHandler) slot).getItemHandler()
                    : slot instanceof BaseSlot ? ((BaseSlot) slot).getItemHandler() : null;
            int index = slot.getSlotIndex();
            if (handler instanceof GhostCircuitItemStackHandler) circuit = slot;
            if (handler != open.getInventoryHandler() && slot.inventory != open.getBaseMetaTileEntity()) continue;
            if (MachineWindow.GregTech.itemSlot(open, index)) inputs.add(slot);
            if (open instanceof MTEBasicMachine) {
                MTEBasicMachine basic = (MTEBasicMachine) open;
                if (index == basic.getSpecialSlotIndex()) special = slot;
                if (index >= basic.getOutputSlot() && index < basic.getOutputSlot() + basic.mOutputItems.length) outputs.add(slot);
            }
        }
    }

    private static boolean singleModeController(GuiContainer gui, ChunkPosition pos) {
        TileEntity tile = gui.mc.theWorld.getTileEntity(pos.chunkPosX, pos.chunkPosY, pos.chunkPosZ);
        if (!(tile instanceof IGregTechTileEntity)) return false;
        Object meta = ((IGregTechTileEntity) tile).getMetaTileEntity();
        return meta instanceof MTEMultiBlockBase && !((MTEMultiBlockBase) meta).supportsMachineModeSwitch();
    }

    public static void watch(GuiContainer gui, TileEntity tile, Map<ChunkPosition, MachineSnapshot> machines,
            RecipeMachines catalog, boolean changed) {
        long now = System.nanoTime();
        CraftingProgress.prune(now);
        REPLIES.forEach((id, request) -> {
            if (!request.tracked && now - request.lastReply >= REPLY_TIMEOUT && REPLIES.remove(id, request)) {
                if (DEBUG_AUTO_TRANSFER) LOG.debug("Machine batch {} receipt timed out", id);
                MeContinuation.release(request.task, id);
            }
        });
        if (gui == null || !(tile instanceof IGregTechTileEntity) || machines.isEmpty()) {
            targets = Collections.emptyList();
            return;
        }
        if (!changed && active(gui)) return;
        Object meta = ((IGregTechTileEntity) tile).getMetaTileEntity();
        if (!(meta instanceof MetaTileEntity)) {
            targets = Collections.emptyList();
            return;
        }
        ChunkPosition opened = new ChunkPosition(tile.xCoord, tile.yCoord, tile.zCoord);
        List<TransferOverlay> next = new ArrayList<>();
        machines.forEach((pos, snapshot) -> {
            if (snapshot.formed && (snapshot.recipeMap != null || !(meta instanceof MTEBasicMachine))) {
                TransferOverlay target = new TransferOverlay(gui, (MetaTileEntity) meta, opened, pos, snapshot, catalog);
                if (!target.groups.isEmpty()) next.add(target);
            }
        });
        targets = next;
    }

    public static boolean active(GuiContainer gui) {
        List<TransferOverlay> current = targets;
        return !current.isEmpty() && current.get(0).screen == gui;
    }

    private RecipeMap<?> recipeMap() {
        return snapshot.recipeMap == null ? null : RecipeMap.ALL_RECIPE_MAPS.get(snapshot.recipeMap);
    }

    private boolean matchesMap(IRecipeHandler handler) {
        RecipeMap<?> map = recipeMap();
        if (map == null) return false;
        if (handler.getClass() == FurnaceRecipeHandler.class) return map == RecipeMaps.furnaceRecipes;
        if (!(handler instanceof GTNEIDefaultHandler)) return false;
        String overlay = handler.getOverlayIdentifier();
        return map == ((GTNEIDefaultHandler) handler).getRecipeMap()
                || overlay != null && overlay.equals(map.getFrontend().getUIProperties().neiTransferRectId);
    }

    public static boolean matches(ChunkPosition controller, IRecipeHandler handler) {
        List<TransferOverlay> current = targets;
        if (current.isEmpty() || !(handler instanceof GTNEIDefaultHandler)) return true;
        for (TransferOverlay target : current) {
            if (target.controller.equals(controller)) {
                return target.matchesMap(handler)
                        || target.categories.contains(GuiRecipeTab.getHandlerInfo(handler).getHandlerName());
            }
        }
        return false;
    }

    public static boolean matchesFurnace(ChunkPosition controller, IRecipeHandler handler) {
        return handler.getClass() == FurnaceRecipeHandler.class && targets.stream()
                .anyMatch(target -> target.controller.equals(controller) && target.matchesMap(handler));
    }

    public static TransferOverlay forRecipe(GuiContainer gui, IRecipeHandler handler, int index) {
        if (!active(gui)) return null;
        TransferOverlay compatible = null;
        for (TransferOverlay target : targets) {
            if (target.screen != gui) continue;
            if (target.matchesMap(handler)) {
                if (handler.getClass() == FurnaceRecipeHandler.class && smeltingChoices(handler, index).isEmpty()) return null;
                return target;
            }
            if (handler instanceof GTNEIDefaultHandler && compatible == null && !target.categories.isEmpty()
                    && target.categories.contains(GuiRecipeTab.getHandlerInfo(handler).getHandlerName())) compatible = target;
        }
        return compatible;
    }

    static List<ItemStack> smeltingChoices(IRecipeHandler handler, int index) {
        List<PositionedStack> inputs = handler.getIngredientStacks(index);
        List<PositionedStack> outputs = handler.getResultStacks(index);
        if (inputs.size() != 1 || outputs.size() != 1) return Collections.emptyList();
        List<ItemStack> choices = new ArrayList<>();
        ItemStack expected = GTOreDictUnificator.get(outputs.get(0).item);
        for (ItemStack input : inputs.get(0).items) {
            if (input == null) continue;
            ItemStack single = StockMoves.copyWithCount(input, 1);
            ItemStack output = GTModHandler.getSmeltingOutput(single, false, null);
            if (output != null && ItemStack.areItemStacksEqual(expected, output)) choices.add(single);
        }
        return choices;
    }

    public static void addInventory(GuiContainer gui, ItemStackAmount items) {
        PreparationClient.addStock(items);
        for (FluidStack fluid : PreparationClient.stagedFluids()) items.add(ItemFluidDisplay.createStack(fluid));
        List<TransferOverlay> current = targets;
        if (current.size() != 1 || current.get(0).screen != gui) return;
        TransferOverlay target = current.get(0);
        for (Port port : target.groups.get(0)) {
            if (!target.groups.stream().allMatch(group -> group.contains(port))) continue;
            if (!target.opened.equals(port.pos) || MachineWindow.hasManualMoldSlots(target.open) && target.inputs.isEmpty()) {
                items.addAll(port.items);
            }
            for (FluidStack fluid : port.fluids) items.add(ItemFluidDisplay.createStack(fluid));
        }
        if (target.open instanceof MTEBasicMachine) {
            FluidStack output = ((MTEBasicMachine) target.open).getDrainableStack();
            if (output != null && output.amount > 0) items.add(ItemFluidDisplay.createStack(output));
        }
    }

    @Override
    public void overlayRecipe(GuiContainer gui, IRecipeHandler handler, int index, boolean maxTransfer) {
        transferRecipe(gui, handler, index, maxTransfer ? 0 : 1);
    }

    @Override
    public int transferRecipe(GuiContainer gui, IRecipeHandler handler, int index, int multiplier) {
        Preview preview = preview(handler, index);
        return send(gui, preview.recipe, multiplier, 0, null) ? multiplier : 0;
    }

    private boolean send(GuiContainer gui, MachineRecipe recipe, int count, int id, MachineWork.Expected expected) {
        if (gui != screen || gui.mc.currentScreen != gui || gui.mc.thePlayer.openContainer != gui.inventorySlots
                || gui.mc.thePlayer.inventory.getItemStack() != null || !active(gui)) {
            if (DEBUG_AUTO_TRANSFER && id != 0) LOG.debug("Machine batch {} skipped after window or cursor changed", id);
            return false;
        }
        int dimension = gui.mc.theWorld.provider.dimensionId;
        if (TransferNetwork.send(gui.inventorySlots.windowId, id, dimension, controller, snapshot.recipeMap, recipe, count, expected)) {
            if (DEBUG_AUTO_TRANSFER && id != 0) LOG.debug("Sent machine batch {} for {} rounds", id, count);
            return true;
        }
        if (DEBUG_AUTO_TRANSFER && id != 0) LOG.debug("Machine batch {} could not be sent", id);
        PreparationClient.oversizedRequest(gui.mc);
        return false;
    }

    @Override
    public boolean canCraft(GuiContainer gui, IRecipeHandler handler, int index) {
        if (gui.mc.thePlayer.inventory.getItemStack() != null) return false;
        RecipeId recipe = MeContinuation.dispatchedRecipe(handler, index);
        ProcessingRequest pending = pending(gui, recipe, MeContinuation.processingTask());
        if (pending != null) return pending.waiting();
        if (MeContinuation.remaining(recipe, 1) == 0) {
            if (DEBUG_AUTO_TRANSFER) LOG.debug("Machine recipe {} in {} reached its order or reservation limit", index, snapshot.recipeMap);
            return false;
        }
        return readyPreview(handler, index) != null;
    }

    private Preview readyPreview(IRecipeHandler handler, int index) {
        Preview preview = preview(handler, index);
        if (preview.missing == 0) return preview;
        if (DEBUG_AUTO_TRANSFER) LOG.debug("Machine recipe {} in {} has {} unavailable input rows", index, snapshot.recipeMap, preview.missing);
        return null;
    }

    @Override
    public boolean craft(GuiContainer gui, IRecipeHandler handler, int index, int multiplier) {
        if (gui.mc.func_152345_ab()) return false;
        RecipeId recipe = MeContinuation.dispatchedRecipe(handler, index);
        MeContinuation.Task task = MeContinuation.processingTask();
        boolean crafted = false;
        ProcessingRequest pending = pending(gui, recipe, task);
        if (pending != null) {
            Integer done = awaitBatch(gui, task, pending);
            if (done == null) return false;
            crafted = done > 0;
        }
        MachineWork.Expected expected = TransferNetwork.progressAvailable() ? expected(handler, index) : null;
        while (multiplier > 0 && running(gui, task)) {
            TransferOverlay current = forRecipe(gui, handler, index);
            if (current == null) break;
            Preview preview = current.readyPreview(handler, index);
            if (preview == null) break;
            int count = MeContinuation.remaining(recipe, multiplier);
            if (count <= 0) break;
            int done = current.process(gui, preview.recipe, recipe, expected, task, count);
            if (done <= 0) break;
            multiplier -= done;
            crafted = true;
        }
        return crafted;
    }

    private ProcessingRequest pending(GuiContainer gui, RecipeId step, MeContinuation.Task task) {
        if (task == null || REPLIES.isEmpty() || gui.mc.theWorld == null) return null;
        int dimension = gui.mc.theWorld.provider.dimensionId;
        for (ProcessingRequest request : REPLIES.values()) {
            if (request.dimension == dimension && request.controller.equals(controller) && step.equals(request.step)
                    && StockMoves.sameItem(step.getResult(), request.step.getResult())
                    && request.task != null && task.sameOrder(request.task)) return request;
        }
        return null;
    }

    private static boolean running(GuiContainer gui, MeContinuation.Task task) {
        return gui.mc.currentScreen == gui && AutoCraftingManager.processing()
                && MeContinuation.submitting(task) && !Thread.currentThread().isInterrupted();
    }

    private static MachineWork.Expected expected(IRecipeHandler handler, int index) {
        if (handler instanceof GTNEIDefaultHandler) {
            Object cached = ((GTNEIDefaultHandler) handler).arecipes.get(index);
            if (cached instanceof CachedDefaultRecipe) {
                GTRecipe recipe = ((CachedDefaultRecipe) cached).mRecipe;
                return new MachineWork.Expected(recipe.mOutputs, recipe.mFluidOutputs);
            }
        }
        ItemStack[] items = handler.getResultStacks(index).stream().filter(stack -> stack.items.length > 0)
                .map(stack -> stack.items[0]).toArray(ItemStack[]::new);
        return new MachineWork.Expected(items, null);
    }

    private int process(GuiContainer gui, MachineRecipe recipe, RecipeId step, MachineWork.Expected expected,
            MeContinuation.Task task, int crafts) {
        int id = IDS.incrementAndGet();
        int allowed = MeContinuation.reserve(task, step, id, crafts);
        if (allowed == 0) {
            if (DEBUG_AUTO_TRANSFER) LOG.debug("Machine batch {} could not reserve any of its {} requested rounds", id, crafts);
            return 0;
        }
        ProcessingRequest request = new ProcessingRequest(step, task, gui.mc.theWorld.provider.dimensionId,
                controller, allowed, expected != null);
        REPLIES.put(id, request);
        boolean sent = false;
        try {
            sent = running(gui, task) && send(gui, recipe, allowed, id, expected);
            if (!sent) return 0;
            Integer done = awaitBatch(gui, task, request);
            if (done != null) return done;
            if (DEBUG_AUTO_TRANSFER && running(gui, task)) LOG.debug("Worker stopped waiting for machine batch {}", id);
            return 0;
        } finally {
            if (!sent && REPLIES.remove(id, request)) MeContinuation.release(task, id);
        }
    }

    private static Integer awaitBatch(GuiContainer gui, MeContinuation.Task task, ProcessingRequest request) {
        try {
            while (running(gui, task) && request.waiting()) {
                Integer count = request.response.poll(100, TimeUnit.MILLISECONDS);
                if (count != null) return count;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return null;
    }

    static void processed(int id, int count) {
        ProcessingRequest request = REPLIES.get(id);
        if (request == null || request.tracked) return;
        request.lastReply = System.nanoTime();
        if (count >= 0 && REPLIES.remove(id, request)) {
            int done = MeContinuation.recorded(request.task, request.step, id, Math.min(count, request.crafts), true);
            if (DEBUG_AUTO_TRANSFER) LOG.debug("Received machine batch {} completion for {} rounds", id, done);
            request.response.offer(done);
        }
    }

    static void processed(int id, int dimension, ChunkPosition controller, int submitted, int completed,
            int active, int elapsed, int duration, boolean running, boolean finished) {
        ProcessingRequest request = REPLIES.get(id);
        if (request == null || !request.tracked || request.dimension != dimension || !request.controller.equals(controller)
                || submitted > request.crafts || finished && !REPLIES.remove(id, request)) return;
        request.lastReply = System.nanoTime();
        int done = MeContinuation.recorded(request.task, request.step, id, completed, finished);
        if (running || done > request.completed) request.lastMovement = request.lastReply;
        request.completed = done;
        if (submitted > 0) {
            CraftingProgress.update(request.step, dimension, controller, request.task,
                    id, active, elapsed, duration, running, finished);
        }
        if (finished) {
            if (DEBUG_AUTO_TRANSFER) LOG.debug("Received machine batch {} completion for {}/{} loaded rounds", id, done, submitted);
            request.response.offer(done);
        }
    }

    static void disconnect() {
        REPLIES.forEach((id, request) -> MeContinuation.release(request.task, id));
        REPLIES.clear();
        CraftingProgress.clear();
    }

    private static final class ProcessingRequest {
        final RecipeId step;
        final MeContinuation.Task task;
        final int dimension;
        final ChunkPosition controller;
        final int crafts;
        final boolean tracked;
        final BlockingQueue<Integer> response = new ArrayBlockingQueue<>(1);
        volatile long lastReply = System.nanoTime();
        volatile long lastMovement = lastReply;
        int completed;

        boolean waiting() {
            long now = System.nanoTime();
            return now - lastReply < REPLY_TIMEOUT && (!tracked || now - lastMovement < STALL_WAIT);
        }

        ProcessingRequest(RecipeId step, MeContinuation.Task task, int dimension, ChunkPosition controller, int crafts,
                boolean tracked) {
            this.step = step;
            this.task = task;
            this.dimension = dimension;
            this.controller = controller;
            this.crafts = crafts;
            this.tracked = tracked;
        }
    }

    @Override
    public List<ItemOverlayState> presenceOverlay(GuiContainer gui, IRecipeHandler handler, int index) {
        return preview(handler, index).states;
    }

    public static TransferOverlay reusableOutputs(List<ItemStack> items, List<FluidStack> fluids) {
        List<TransferOverlay> current = targets;
        if (current.size() != 1) return null;
        TransferOverlay target = current.get(0);
        if (target.screen.mc.currentScreen != target.screen || !(target.open instanceof MTEBasicMachine)) return null;
        for (Slot slot : target.outputs) {
            ItemStack stack = slot.getStack();
            if (stack != null && stack.stackSize > 0) items.add(stack.copy());
        }
        FluidStack fluid = ((MTEBasicMachine) target.open).getDrainableStack();
        if (fluid != null && fluid.amount > 0) fluids.add(fluid.copy());
        return items.isEmpty() && fluids.isEmpty() ? null : target;
    }

    public boolean handles(RecipeId recipe) {
        RecipeHandlerRef handler = RecipeHandlerRef.of(recipe);
        return handler != null && forRecipe(screen, handler.handler, handler.recipeIndex) == this;
    }

    public static boolean canUseDelivery(GuiContainer gui, RecipeId recipe, List<ItemStack> items, List<FluidStack> fluids) {
        if (!active(gui) || gui.mc.thePlayer == null || gui.mc.thePlayer.inventory.getItemStack() != null) return false;
        RecipeHandlerRef handler = RecipeHandlerRef.of(recipe);
        if (handler == null) return false;
        TransferOverlay transfer = forRecipe(gui, handler.handler, handler.recipeIndex);
        return transfer != null && transfer.preview(handler.handler, handler.recipeIndex, items, fluids).missing == 0;
    }

    private Preview preview(IRecipeHandler handler, int index) {
        return preview(handler, index, Collections.emptyList(), Collections.emptyList());
    }

    private Preview preview(IRecipeHandler handler, int index, List<ItemStack> items, List<FluidStack> fluids) {
        List<PositionedStack> ingredients = handler.getIngredientStacks(index);
        List<ItemStack> smelting = handler.getClass() == FurnaceRecipeHandler.class ? smeltingChoices(handler, index) : null;
        Preview best = null;
        for (List<Port> group : groups) {
            Preview preview = new Preview(group, ingredients, smelting, items, fluids);
            if (best == null || preview.missing < best.missing) best = preview;
            if (best.missing == 0) break;
        }
        return best;
    }

    private static boolean circuit(FixedPositionedStack stack) {
        return (stack.getChance() == 0 || stack.realStackSize == 0) && GTUtility.isAnyIntegratedCircuit(stack.item);
    }

    private final class Preview implements TransferPlanner.Capacity {
        final MachineRecipe recipe = new MachineRecipe();
        final List<ItemOverlayState> states = new ArrayList<>();
        final List<Integer> itemLanes = new ArrayList<>();
        final List<Integer> itemLimits = new ArrayList<>();
        final List<Integer> tankLanes = new ArrayList<>();
        final Stock stock;
        boolean configurableCircuit;
        int missing;

        Preview(List<Port> group, List<PositionedStack> ingredients, List<ItemStack> smelting,
                List<ItemStack> items, List<FluidStack> fluids) {
            recipe.ordered = snapshot.ordered;
            List<ItemStack> installed = new ArrayList<>();
            List<FluidStack> tanks = new ArrayList<>();
            for (Port port : group) if (port.pos.equals(opened)) addPort(port, installed, tanks);
            for (Port port : group) if (!port.pos.equals(opened)) addPort(port, installed, tanks);
            ItemStack[] player = screen.mc.thePlayer.inventory.mainInventory;
            ItemStack[] inventory = new ItemStack[Math.min(player.length, StockMoves.PLAYER_STORAGE_SLOTS)];
            for (int i = 0; i < inventory.length; i++) inventory[i] = player[(i + InventoryPlayer.getHotbarSize()) % inventory.length];
            List<ItemStack> staged = new ArrayList<>(PreparationClient.stagedItems());
            staged.addAll(items);
            stock = new Stock(installed.toArray(new ItemStack[0]), outputs.stream().map(Slot::getStack).toArray(ItemStack[]::new),
                    staged.toArray(new ItemStack[0]), inventory);
            stock.cover = MachineWindow.coverStock(screen.inventorySlots, open);
            if (special != null) stock.special = special.getStack();
            stock.tanks = tanks.toArray(new FluidStack[0]);
            if (open instanceof MTEBasicMachine) stock.outputTank = ((MTEBasicMachine) open).getDrainableStack();
            List<FluidStack> stagedFluids = new ArrayList<>(PreparationClient.stagedFluids());
            stagedFluids.addAll(fluids);
            stock.stagedFluids = stagedFluids.toArray(new FluidStack[0]);
            evaluate(ingredients, smelting);
        }

        private void addPort(Port port, List<ItemStack> installed, List<FluidStack> tanks) {
            if (port.networked || port.kinds == 0) return;
            boolean local = port.pos.equals(opened);
            MetaTileEntity owner = local ? open : MachinePorts.machine(screen.mc.theWorld, port.pos);
            if (owner instanceof MTEBasicTank) configurableCircuit |= MachineWindow.GregTech.canConfigureCircuit(owner);
            int lane = recipe.ordered ? port.index : -1;
            if (port.canRoute(MachineSnapshot.ITEM)) {
                List<ItemStack> items = port.items;
                int slots = items.size();
                if (local && !inputs.isEmpty() && !MachineWindow.hasManualMoldSlots(open)) {
                    items = new ArrayList<>();
                    for (Slot slot : inputs) {
                        if (!recipe.ordered || slot.getHasStack()) items.add(slot.getStack());
                    }
                    slots = inputs.size();
                } else if (owner != null) {
                    int physicalSlots = 0;
                    for (int i = 0; i < owner.getInventoryHandler().getSlots(); i++) {
                        if (MachineWindow.GregTech.itemSlot(owner, i)) physicalSlots++;
                    }
                    slots = Math.max(slots, physicalSlots);
                } else if (slots == 0) {
                    slots = 1;
                }
                if (recipe.ordered) slots = Math.min(1, slots);
                for (int i = 0; i < slots; i++) {
                    ItemStack stack = i < items.size() ? items.get(i) : null;
                    installed.add(stack);
                    itemLanes.add(lane);
                    itemLimits.add(local && !recipe.ordered && !MachineWindow.hasManualMoldSlots(open) && i < inputs.size()
                            ? inputs.get(i).getSlotStackLimit() : 64);
                }
            }
            if (port.canRoute(MachineSnapshot.FLUID)) {
                int slots = Math.max(port.fluidSlots, port.fluids.size());
                if (recipe.ordered) slots = Math.min(1, slots);
                for (int i = 0; i < slots; i++) {
                    tanks.add(i < port.fluids.size() ? port.fluids.get(i) : null);
                    tankLanes.add(lane);
                }
            }
        }

        @Override public int itemLane(int slot) { return itemLanes.get(slot); }
        @Override public int tankLane(int slot) { return tankLanes.get(slot); }
        @Override public boolean keepUnrelated() { return !(open instanceof MTEBasicMachine); }
        @Override public int coverLimit(int slot, ItemStack stack) { return 1; }

        @Override
        public int limit(int slot, ItemStack stack) {
            int limit = slot >= 0 ? itemLimits.get(slot) : special == null ? 0 : special.getSlotStackLimit();
            return Math.min(limit, stack.getMaxStackSize());
        }

        @Override
        public int tankLimit(int slot, FluidStack fluid, FluidStack[] contents) {
            return open instanceof MTEBasicMachine ? ((MTEBasicMachine) open).getCapacity() : Integer.MAX_VALUE;
        }

        @Override
        public boolean reusableItem(int slot, ItemStack stack) {
            RecipeMap<?> map = recipeMap();
            if (map == null) return false;
            Set<GTUtility.ItemId> tools = map.getNonConsumedInputItemIds();
            return tools.contains(GTUtility.ItemId.create(stack)) || tools.contains(GTUtility.ItemId.createAsWildcardWithNBT(stack));
        }

        private void evaluate(List<PositionedStack> ingredients, List<ItemStack> smelting) {
            Map<PositionedStack, Ingredient> required = new IdentityHashMap<>();
            Map<PositionedStack, FluidInput> requiredFluids = new IdentityHashMap<>();
            Set<PositionedStack> circuits = Collections.newSetFromMap(new IdentityHashMap<>());
            if (smelting != null) {
                if (smelting.isEmpty()) {
                    missing++;
                    return;
                }
                Ingredient input = new Ingredient(smelting, 1, recipe.ordered ? 0 : -1);
                recipe.inputs.add(input);
                required.put(ingredients.get(0), input);
            }
            int itemSlot = 0;
            int fluidSlot = 0;
            for (PositionedStack position : ingredients) {
                if (!(position instanceof FixedPositionedStack)) continue;
                FixedPositionedStack stack = (FixedPositionedStack) position;
                if (stack.isFluid()) {
                    if (open instanceof MTEBasicMachine && ((MTEBasicMachine) open).getCapacity() <= 0) continue;
                    int lane = recipe.ordered ? fluidSlot++ : -1;
                    FluidStack fluid = chooseFluid(position, lane);
                    if (fluid != null) {
                        recipe.addFluid(fluid, lane);
                        requiredFluids.put(position, new FluidInput(fluid, lane));
                    }
                    continue;
                }
                boolean specialSlot = !stack.isInput();
                if (specialSlot && !(open instanceof MTEBasicMachine)) continue;
                if (!specialSlot && !recipe.ordered && circuit(stack)) {
                    recipe.circuit = stack.item.getItemDamage();
                    circuits.add(position);
                    continue;
                }
                int lane = recipe.ordered ? itemSlot++ : -1;
                int amount = stack.getChance() == 0 || specialSlot && MachineRecipe.reusableSpecial(open) ? 0 : stack.realStackSize;
                Ingredient input = new Ingredient(choices(stack, lane, amount == 0, specialSlot), amount, lane);
                if (specialSlot) recipe.special = input;
                else recipe.inputs.add(input);
                required.put(stack, input);
            }
            int mold = recipe.ordered ? -1 : recipe.moldIndex(molds);
            ItemStack virtual = mold < 0 ? null : molds.get(mold);
            boolean configurableMold = selectMoldAvailable(mold);
            TransferPlanner planner = new TransferPlanner(recipe, virtual, stock, this);
            TransferPlanner.Assessment assessment = planner.assess();
            for (PositionedStack position : ingredients) {
                FluidInput fluid = requiredFluids.get(position);
                Ingredient input = required.get(position);
                boolean supplied = fluid == null ? assessment.supplied(input) : assessment.supplied(fluid.fluid, fluid.lane);
                if (!configurableMold && input != null && input.reusable() && input.accepts(virtual)) supplied = false;
                if (circuits.contains(position) && recipe.circuit > 0 && !configurableCircuit) supplied = false;
                if (!supplied) missing++;
                states.add(new ItemOverlayState(position, supplied));
            }
            if ((!assessment.complete || !configurableMold) && missing == 0) missing++;
        }

        private boolean selectMoldAvailable(int mold) {
            if (recipe.ordered || molds.isEmpty() || !(open instanceof MTEBasicMachine)
                    || ((MTEBasicMachine) open).mMaxProgresstime <= 0) return true;
            IntSyncValue selector = MachineWindow.Modular.moldSelector(screen.inventorySlots);
            return selector != null && selector.getIntValue() == mold;
        }

        private List<ItemStack> choices(PositionedStack stack, int lane, boolean reusable, boolean specialSlot) {
            List<ItemStack> result = new ArrayList<>();
            for (ItemStack choice : stack.items) {
                if (choice == null || (stack.items.length > 1 && !available(choice, lane, reusable, specialSlot))) continue;
                if (result.stream().noneMatch(selected -> StockMoves.sameItem(choice, selected))) {
                    result.add(StockMoves.copyWithCount(choice, 1));
                }
            }
            if (result.isEmpty()) result.add(StockMoves.copyWithCount(stack.item, 1));
            return result;
        }

        private boolean available(ItemStack choice, int lane, boolean reusable, boolean specialSlot) {
            if (specialSlot) {
                if (MachineRecipe.matches(choice, stock.special)) return true;
            } else {
                for (int i = 0; i < stock.inputs.length; i++) {
                    if (itemLane(i) == lane && MachineRecipe.matches(choice, stock.inputs[i])) return true;
                }
                if (reusable && !recipe.ordered && molds.stream().anyMatch(mold -> MachineRecipe.matches(choice, mold))) return true;
            }
            for (ItemStack[] source : new ItemStack[][] {stock.outputs, stock.staged, stock.player}) {
                for (ItemStack item : source) if (MachineRecipe.matches(choice, item)) return true;
            }
            if (reusable) {
                for (ItemStack item : stock.cover) if (MachineRecipe.matches(choice, item)) return true;
            }
            return false;
        }

        private FluidStack chooseFluid(PositionedStack stack, int lane) {
            FluidStack first = null;
            FluidStack installed = null;
            FluidStack available = null;
            for (ItemStack item : stack.items) {
                FluidStack fluid = StackInfo.getFluid(item);
                if (fluid == null || fluid.amount <= 0) continue;
                if (first == null) first = fluid;
                long held = stored(fluid, lane);
                if (held > 0 && installed == null) installed = fluid;
                if (!enough(fluid, lane)) continue;
                if (held >= fluid.amount) return fluid;
                if (available == null || held > 0) available = fluid;
            }
            if (available != null) return available;
            return installed == null ? first : installed;
        }

        private long stored(FluidStack fluid, int lane) {
            long held = 0;
            for (int i = 0; i < stock.tanks.length; i++) {
                FluidStack tank = stock.tanks[i];
                if (tankLane(i) == lane && fluid.isFluidEqual(tank)) held += tank.amount;
            }
            return held;
        }

        private boolean enough(FluidStack fluid, int lane) {
            long needed = fluid.amount - stored(fluid, lane);
            long otherLanes = 0;
            for (FluidInput input : recipe.fluids) {
                if (!input.fluid.isFluidEqual(fluid)) continue;
                if (input.lane == lane) needed += input.fluid.amount;
                else otherLanes += Math.max(0, input.fluid.amount - stored(fluid, input.lane));
            }
            needed = Math.max(0, needed) + otherLanes;
            if (fluid.isFluidEqual(stock.outputTank)) needed -= stock.outputTank.amount;
            for (FluidStack staged : stock.stagedFluids) if (fluid.isFluidEqual(staged)) needed -= staged.amount;
            for (ItemStack[] source : new ItemStack[][] {stock.staged, stock.player}) {
                for (ItemStack stack : source) {
                    FluidStack content = MachineRecipe.content(stack);
                    if (fluid.isFluidEqual(content)) needed -= (long) stack.stackSize * content.amount;
                }
            }
            return needed <= 0;
        }
    }

    public IRecipeOverlayRenderer ghosts(IRecipeHandler handler, int recipe) {
        Map<Slot, ItemStack> ghosts = new IdentityHashMap<>();
        if (handler.getClass() == FurnaceRecipeHandler.class && !inputs.isEmpty()) {
            List<ItemStack> smelting = smeltingChoices(handler, recipe);
            if (!smelting.isEmpty()) ghosts.put(inputs.get(0), smelting.get(0));
        }
        int next = 0;
        int lane = 0;
        for (PositionedStack position : handler.getIngredientStacks(recipe)) {
            if (!(position instanceof FixedPositionedStack)) continue;
            FixedPositionedStack stack = (FixedPositionedStack) position;
            if (stack.isFluid()) continue;
            if (snapshot.ordered) {
                if (!stack.isInput()) continue;
                int index = lane++;
                if (snapshot.ports.stream().noneMatch(port -> port.pos.equals(opened)
                        && port.index == index && port.canRoute(MachineSnapshot.ITEM))) continue;
            } else if (circuit(stack)) {
                ghosts.put(circuit, stack.item);
                continue;
            } else if (!stack.isInput()) {
                if (special != null) ghosts.put(special, stack.item);
                continue;
            } else if (stack.realStackSize == 0 && molds.stream().anyMatch(mold -> MachineRecipe.matches(stack.item, mold))) {
                continue;
            }
            if (next < inputs.size()) ghosts.put(inputs.get(next++), stack.item);
        }
        return (manager, slot) -> {
            ItemStack ghost = ghosts.get(slot);
            if (ghost == null || slot.getHasStack()) return;
            GL11.glPushAttrib(GL11.GL_ENABLE_BIT | GL11.GL_COLOR_BUFFER_BIT | GL11.GL_LIGHTING_BIT | GL11.GL_CURRENT_BIT);
            try {
                GL11.glEnable(GL11.GL_BLEND);
                GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE);
                GuiContainerManager.drawItem(slot.xDisplayPosition, slot.yDisplayPosition, ghost);
                NEIClientUtils.gl2DRenderContext(() -> GuiDraw.drawRect(slot.xDisplayPosition, slot.yDisplayPosition, 16, 16, 0x66555555));
            } finally {
                GL11.glPopAttrib();
            }
        };
    }
}
