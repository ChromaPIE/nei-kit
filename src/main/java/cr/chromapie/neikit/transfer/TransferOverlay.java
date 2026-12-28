package cr.chromapie.neikit.transfer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import net.minecraft.block.Block;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.ChunkPosition;
import net.minecraftforge.fluids.FluidStack;

import org.lwjgl.opengl.GL11;

import com.cleanroommc.modularui.utils.item.SlotItemHandler;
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
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.metatileentity.MetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEBasicMachine;
import gregtech.api.metatileentity.implementations.MTEMultiBlockBase;
import gregtech.api.recipe.RecipeMap;
import gregtech.api.recipe.RecipeMaps;
import gregtech.api.util.GTModHandler;
import gregtech.api.util.GTOreDictUnificator;
import gregtech.api.util.GTUtility;
import gregtech.api.util.item.GhostCircuitItemStackHandler;
import gregtech.nei.GTNEIDefaultHandler;
import gregtech.nei.GTNEIDefaultHandler.FixedPositionedStack;

@SideOnly(Side.CLIENT)
public final class TransferOverlay implements IOverlayHandler {
    private static final AtomicInteger IDS = new AtomicInteger();
    private static final Map<Integer, ProcessingRequest> REPLIES = new ConcurrentHashMap<>();
    private static final long REPLY_TIMEOUT = TimeUnit.SECONDS.toNanos(20);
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
        REPLIES.forEach((id, request) -> {
            if (now - request.lastReply >= REPLY_TIMEOUT && REPLIES.remove(id, request)) {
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
        return send(gui, preview.recipe, multiplier, 0) ? multiplier : 0;
    }

    private boolean send(GuiContainer gui, MachineRecipe recipe, int count, int id) {
        if (gui != screen || gui.mc.currentScreen != gui || gui.mc.thePlayer.openContainer != gui.inventorySlots
                || gui.mc.thePlayer.inventory.getItemStack() != null || !active(gui)) return false;
        if (TransferNetwork.send(gui.inventorySlots.windowId, id, controller, snapshot.recipeMap, recipe, count)) return true;
        PreparationClient.oversizedRequest(gui.mc);
        return false;
    }

    @Override
    public boolean canCraft(GuiContainer gui, IRecipeHandler handler, int index) {
        return gui.mc.thePlayer.inventory.getItemStack() == null
                && MeContinuation.remaining(RecipeId.of(handler, index), 1) > 0
                && preview(handler, index).missing == 0;
    }

    @Override
    public boolean craft(GuiContainer gui, IRecipeHandler handler, int index, int multiplier) {
        if (gui.mc.func_152345_ab()) return false;
        RecipeId recipe = RecipeId.of(handler, index);
        boolean crafted = false;
        while (multiplier > 0 && AutoCraftingManager.processing() && gui.mc.currentScreen == gui) {
            TransferOverlay current = forRecipe(gui, handler, index);
            if (current == null) break;
            Preview preview = current.preview(handler, index);
            if (preview.missing > 0) break;
            int count = MeContinuation.remaining(recipe, multiplier);
            if (count <= 0) break;
            int done = current.process(gui, preview.recipe, recipe, count);
            if (done <= 0) break;
            multiplier -= done;
            crafted = true;
        }
        return crafted;
    }

    private int process(GuiContainer gui, MachineRecipe recipe, RecipeId step, int crafts) {
        int id = IDS.incrementAndGet();
        ProcessingRequest request = new ProcessingRequest(step, MeContinuation.processingTask());
        int allowed = MeContinuation.reserve(request.task, step, id, crafts);
        if (allowed == 0) return 0;
        REPLIES.put(id, request);
        boolean sent = false;
        try {
            sent = send(gui, recipe, allowed, id);
            if (!sent) return 0;
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
            while (gui.mc.currentScreen == gui && AutoCraftingManager.processing() && System.nanoTime() < deadline) {
                Integer count = request.response.poll(100, TimeUnit.MILLISECONDS);
                if (count == null) continue;
                if (count >= 0) return count;
                deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            if ((!sent || !MeContinuation.tracking(request.task)) && REPLIES.remove(id, request)) {
                MeContinuation.release(request.task, id);
            }
        }
        return 0;
    }

    static void processed(int id, int count) {
        ProcessingRequest request = count >= 0 ? REPLIES.remove(id) : REPLIES.get(id);
        if (request != null) {
            request.lastReply = System.nanoTime();
            if (count >= 0) MeContinuation.recorded(request.task, request.step, id, count);
            request.response.offer(count);
        }
    }

    static void disconnect() {
        REPLIES.clear();
    }

    private static final class ProcessingRequest {
        final RecipeId step;
        final MeContinuation.Task task;
        final BlockingQueue<Integer> response = new LinkedBlockingQueue<>();
        volatile long lastReply = System.nanoTime();

        ProcessingRequest(RecipeId step, MeContinuation.Task task) {
            this.step = step;
            this.task = task;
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

    private final class Preview {
        final MachineRecipe recipe = new MachineRecipe();
        final List<ItemOverlayState> states = new ArrayList<>();
        final List<Port> group;
        final Map<Integer, List<ItemStack>> loaded = new HashMap<>();
        final List<ItemStack> stock = new ArrayList<>();
        final int firstContainer;
        final List<FluidStack> delivery;
        int missing;

        Preview(List<Port> group, List<PositionedStack> ingredients, List<ItemStack> smelting,
                List<ItemStack> items, List<FluidStack> fluids) {
            this.group = group;
            delivery = fluids;
            recipe.ordered = snapshot.ordered;
            for (Port port : group) {
                if (!port.canRoute(MachineSnapshot.ITEM)) continue;
                List<ItemStack> lane = loaded.computeIfAbsent(recipe.ordered ? port.index : -1, key -> new ArrayList<>());
                if (port.pos.equals(opened) && !MachineWindow.hasManualMoldSlots(open)) {
                    for (Slot slot : inputs) {
                        if (!slot.getHasStack()) continue;
                        lane.add(slot.getStack());
                        if (recipe.ordered) break;
                    }
                } else lane.addAll(port.items);
            }
            for (Slot slot : outputs) if (slot.getHasStack()) stock.add(slot.getStack());
            firstContainer = stock.size();
            stock.addAll(PreparationClient.stagedItems());
            ItemStack[] player = screen.mc.thePlayer.inventory.mainInventory;
            for (int i = 0; i < Math.min(player.length, StockMoves.PLAYER_STORAGE_SLOTS); i++) {
                if (player[i] != null && player[i].stackSize > 0) stock.add(player[i]);
            }
            stock.addAll(items);
            evaluate(ingredients, smelting);
        }

        private void evaluate(List<PositionedStack> ingredients, List<ItemStack> smelting) {
            Map<PositionedStack, Ingredient> required = new IdentityHashMap<>();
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
            for (PositionedStack position : ingredients) {
                if (!(position instanceof FixedPositionedStack)) continue;
                FixedPositionedStack stack = (FixedPositionedStack) position;
                if (stack.isFluid() || !stack.isInput() && !(open instanceof MTEBasicMachine)) continue;
                if (!recipe.ordered && circuit(stack)) {
                    recipe.circuit = stack.item.getItemDamage();
                    continue;
                }
                int lane = recipe.ordered ? itemSlot++ : -1;
                Ingredient input = new Ingredient(choices(stack, lane), stack.getChance() == 0 ? 0 : stack.realStackSize, lane);
                if (stack.isInput()) recipe.inputs.add(input);
                else recipe.special = input;
                required.put(stack, input);
            }
            List<Ingredient> shortages = new ArrayList<>(recipe.inputs);
            shortages.sort(Comparator.comparingInt(input -> input.choices.size()));
            if (recipe.special != null) shortages.add(recipe.special);
            int mold = recipe.moldIndex(molds);
            shortages.removeIf(input -> {
                int needed = Math.max(1, input.amount);
                if (input == recipe.special) {
                    if (special != null && input.accepts(special.getStack())) needed -= special.getStack().stackSize;
                } else if (input.amount == 0 && mold >= 0 && input.accepts(molds.get(mold))) {
                    needed = 0;
                } else {
                    needed = claim(input, loaded.getOrDefault(input.lane, Collections.emptyList()), needed);
                }
                return claim(input, stock, needed) <= 0;
            });
            int fluidSlot = 0;
            for (PositionedStack position : ingredients) {
                boolean supplied = !shortages.contains(required.get(position));
                if (position instanceof FixedPositionedStack && ((FixedPositionedStack) position).isFluid()
                        && (!(open instanceof MTEBasicMachine) || ((MTEBasicMachine) open).getCapacity() > 0)) {
                    int lane = recipe.ordered ? fluidSlot++ : -1;
                    FluidStack fluid = chooseFluid(position, lane);
                    if (fluid != null) {
                        supplied = enough(fluid, lane);
                        recipe.addFluid(fluid, lane);
                    }
                }
                if (!supplied) missing++;
                states.add(new ItemOverlayState(position, supplied));
            }
        }

        private List<ItemStack> choices(PositionedStack stack, int lane) {
            List<ItemStack> result = new ArrayList<>();
            for (ItemStack choice : stack.items) {
                if (choice != null && (stack.items.length == 1 || stock.stream().anyMatch(item -> MachineRecipe.matches(choice, item))
                        || loaded.getOrDefault(lane, Collections.emptyList()).stream().anyMatch(item -> MachineRecipe.matches(choice, item))
                        || molds.stream().anyMatch(item -> MachineRecipe.matches(choice, item))
                        || special != null && special.getHasStack() && MachineRecipe.matches(choice, special.getStack()))) {
                    result.add(StockMoves.copyWithCount(choice, 1));
                }
            }
            if (result.isEmpty()) result.add(StockMoves.copyWithCount(stack.item, 1));
            return result;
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
            for (Port port : group) {
                if (recipe.ordered && port.index != lane) continue;
                for (FluidStack tank : port.fluids) if (fluid.isFluidEqual(tank)) held += tank.amount;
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
            if (open instanceof MTEBasicMachine) {
                FluidStack output = ((MTEBasicMachine) open).getDrainableStack();
                if (fluid.isFluidEqual(output)) needed -= output.amount;
            }
            for (FluidStack staged : PreparationClient.stagedFluids()) {
                if (fluid.isFluidEqual(staged)) needed -= staged.amount;
            }
            for (FluidStack staged : delivery) {
                if (fluid.isFluidEqual(staged)) needed -= staged.amount;
            }
            for (int i = firstContainer; i < stock.size() && needed > 0; i++) {
                ItemStack stack = stock.get(i);
                FluidStack content = MachineRecipe.content(stack);
                if (fluid.isFluidEqual(content)) needed -= (long) stack.stackSize * content.amount;
            }
            return needed <= 0;
        }
    }

    private static int claim(Ingredient ingredient, List<ItemStack> stacks, int required) {
        for (int i = 0; i < stacks.size() && required > 0; i++) {
            ItemStack stack = stacks.get(i);
            if (!ingredient.accepts(stack)) continue;
            int taken = Math.min(stack.stackSize, required);
            stacks.set(i, taken == stack.stackSize ? null : StockMoves.copyWithCount(stack, stack.stackSize - taken));
            required -= taken;
        }
        return required;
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
