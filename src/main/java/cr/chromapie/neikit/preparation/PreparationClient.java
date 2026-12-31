package cr.chromapie.neikit.preparation;

import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;
import net.minecraft.network.NetworkManager;
import net.minecraft.util.ChatComponentTranslation;
import net.minecraftforge.fluids.FluidStack;

import com.cleanroommc.modularui.api.IMuiScreen;
import com.cleanroommc.modularui.api.widget.IWidget;
import com.cleanroommc.modularui.api.widget.IVanillaSlot;
import com.cleanroommc.modularui.screen.viewport.GuiContext;

import codechicken.nei.BookmarkContainerInfo;
import codechicken.nei.ItemStackAmount;
import codechicken.nei.LayoutManager;
import codechicken.nei.api.API;
import codechicken.nei.api.IBookmarkContainerHandler;
import codechicken.nei.api.INEIGuiHandler;
import codechicken.nei.api.IGuiContainerOverlay;
import codechicken.nei.api.IOverlayHandler;
import codechicken.nei.bookmark.BookmarkGrid;
import codechicken.nei.bookmark.BookmarkItem;
import codechicken.nei.recipe.DefaultOverlayHandler;
import codechicken.nei.recipe.IRecipeHandler;
import codechicken.nei.recipe.Recipe.RecipeId;
import codechicken.nei.recipe.TemplateRecipeHandler;
import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.Loader;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
import cpw.mods.fml.common.network.FMLNetworkEvent;
import cpw.mods.fml.relauncher.Side;
import cr.chromapie.neikit.CraftableMaterialPull.Batch;
import cr.chromapie.neikit.InputAllocation.Hint;
import cr.chromapie.neikit.MachineFluids;
import cr.chromapie.neikit.MeContinuation;
import cr.chromapie.neikit.NeiKit;
import cr.chromapie.neikit.transfer.TransferOverlay;

public final class PreparationClient {
    private static final PreparationInventory EMPTY = new PreparationInventory(new ItemStack[0]);
    private static final AtomicInteger CRAFT_IDS = new AtomicInteger();
    private static final ThreadLocal<GuiContainer> NATIVE_CRAFT = new ThreadLocal<>();
    private static final Map<Integer, CompletableFuture<Integer>> CRAFTS = new ConcurrentHashMap<>();
    private static final Map<Integer, PendingTake> TAKES = new HashMap<>();
    private static int takeId;
    private static volatile NetworkManager remote;
    private static volatile NetworkManager batchRemote;
    private static volatile NetworkManager workbenchRemote;
    private static volatile NetworkManager depositRemote;
    private static volatile NetworkManager fluidRemote;
    private static volatile NetworkManager meRemote;
    private static volatile String meNetwork = "";
    private static volatile String meStatus = "";
    private static List<String> meNetworks = Collections.emptyList();
    private static int selectionId;
    private static volatile int pendingSelection;
    private static long selectionDeadline;
    private static boolean reportSelection;
    private static volatile PreparationInventory stock = EMPTY;
    private static volatile long version;
    private static long depositStockVersion;
    private static ItemStack[] incoming;
    private static volatile List<FluidStack> fluids = Collections.emptyList();
    private static List<FluidStack> incomingFluids;
    private static boolean receivedFluids;
    private static NetworkManager subscribed;
    private static NetworkManager subscribedFluids;
    private static volatile NetworkManager subscribedMe;
    private static PreparationButton button;
    private static Supplier<PullPriority> priority;
    private static BooleanSupplier mainInventoryOnly;
    private static Boolean sentPreference;
    private static final PreparationReadiness READINESS = new PreparationReadiness();
    private static long treeRevision;
    private static int batchId;
    private static long batchDeadline;
    private static Batch pendingBatch;
    private static Batch extracted;

    public static void clearExtractedRecipe() {
        extracted = null;
    }

    public static void resetBatches() {
        pendingBatch = null;
        extracted = null;
    }

    public static Batch extractedRecipe() {
        return extracted;
    }

    private PreparationClient() {}

    public static void initialize(Supplier<PullPriority> preferred, Runnable cycle, BooleanSupplier mainOnly) {
        priority = preferred;
        mainInventoryOnly = mainOnly;
        button = new PreparationButton(preferred, cycle);
        FMLCommonHandler.instance().bus().register(new Events());
        PreparationCrafting crafting = new PreparationCrafting();
        for (String overlay : new String[] { "crafting", "crafting2x2" }) {
            API.registerGuiOverlay(PreparationScreen.class, overlay, PreparationUi.GRID_X + 1 - 25,
                    PreparationUi.GRID_Y + 1 - 6);
            API.registerGuiOverlayHandler(PreparationScreen.class, crafting, overlay);
        }
        API.registerNEIGuiHandler(new INEIGuiHandler() {
            @Override
            public boolean hideItemPanelSlot(GuiContainer gui, int x, int y, int w, int h) {
                if (!available() || LayoutManager.options == null) return false;
                int left = LayoutManager.options.x;
                int bottom = LayoutManager.options.y - 2;
                int top = bottom - LayoutManager.options.h;
                return x < left + LayoutManager.options.w && x + w > left && y < bottom && y + h > top;
            }
        });
    }

    static boolean open() {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.theWorld == null || mc.thePlayer == null || !mc.thePlayer.isEntityAlive()
                || isPreparationScreen(mc.currentScreen) || mc.thePlayer.inventory.getItemStack() != null
                || !available()) return false;
        PreparationUi.FACTORY.openClient();
        return true;
    }

    static boolean available() {
        return remote != null && connected(Minecraft.getMinecraft().getNetHandler());
    }

    public static boolean supportsBatches() {
        return available() && batchRemote == remote;
    }

    private static boolean supportsDeposits() {
        return available() && depositRemote == remote;
    }

    public static boolean mainInventoryOnly() {
        return Boolean.TRUE.equals(sentPreference);
    }

    public static boolean supportsFluids() {
        return available() && fluidRemote == remote;
    }

    public static boolean supportsMe() {
        return available() && meRemote == remote && subscribedMe == remote;
    }

    public static String meNetwork() {
        return meNetwork;
    }

    public static List<String> meNetworks() {
        return meNetworks;
    }

    public static String meStatus() {
        return meStatus;
    }

    public static boolean meLinking() {
        return pendingSelection != 0;
    }

    public static boolean linkMe(GuiContainer terminal) {
        return terminal != null && supportsMe() && PreparationSources.isMeTerminal(terminal.inventorySlots)
                && requestSelection(MeRefillNetwork.Action.LINK, terminal.inventorySlots.windowId, "", false);
    }

    public static boolean selectMe(String id) {
        return meNetworks.contains(id) && requestSelection(MeRefillNetwork.Action.SELECT, 0, id, false);
    }

    public static boolean unbindMe() {
        return requestSelection(MeRefillNetwork.Action.UNBIND, 0, "", false);
    }

    public static boolean refreshMe() {
        return requestSelection(MeRefillNetwork.Action.STATUS, 0, "", false);
    }

    public static boolean depositMe() {
        Minecraft mc = Minecraft.getMinecraft();
        if (meLinking() || meNetwork.isEmpty() || !(mc.currentScreen instanceof PreparationScreen)) return false;
        PreparationScreen screen = (PreparationScreen) mc.currentScreen;
        return mc.thePlayer != null && mc.thePlayer.openContainer == screen.inventorySlots
                && requestSelection(MeRefillNetwork.Action.DEPOSIT, screen.inventorySlots.windowId, meNetwork, false);
    }

    public static boolean meCommand(String action) {
        switch (action) {
            case "bind": return requestSelection(MeRefillNetwork.Action.BIND, 0, "", true);
            case "unbind": return requestSelection(MeRefillNetwork.Action.UNBIND, 0, "", true);
            case "status": return requestSelection(MeRefillNetwork.Action.STATUS, 0, "", true);
            default: return false;
        }
    }

    private static boolean requestSelection(MeRefillNetwork.Action action, int window, String id, boolean report) {
        if (!supportsMe() || !MeRefillNetwork.select(action, ++selectionId, window, id)) return false;
        pendingSelection = selectionId;
        selectionDeadline = Minecraft.getSystemTime() + 10000;
        reportSelection = report;
        return true;
    }

    static void meState(NetHandlerPlayClient handler, MeRefillNetwork.State state) {
        Minecraft.getMinecraft().func_152344_a(() -> {
            if (!connected(handler) || !supportsMe()) return;
            if (state.request != 0 && state.request != selectionId) return;
            boolean response = state.request != 0 && state.request == pendingSelection;
            boolean changed = !meNetwork.equals(state.network) || !meStatus.equals(state.status);
            meNetwork = state.network;
            meStatus = state.status;
            meNetworks = Collections.unmodifiableList(state.choices);
            if (response) {
                pendingSelection = 0;
                reportMeResult(state.message);
            }
            if (changed || response) MeContinuation.connectionChanged();
        });
    }

    private static void reportMeResult(String message) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.thePlayer == null) return;
        if (!message.isEmpty()) {
            if (!reportSelection && mc.currentScreen instanceof PreparationScreen) notice(message);
            else mc.thePlayer.addChatMessage(new ChatComponentTranslation("neikit.preparation." + message));
        } else if (reportSelection) {
            if (meNetwork.isEmpty()) mc.thePlayer.addChatMessage(new ChatComponentTranslation("neikit.preparation.me.unbound"));
            else {
                String key = meStatus.isEmpty() ? "neikit.command.me.connected" : "neikit.preparation." + meStatus;
                mc.thePlayer.addChatMessage(new ChatComponentTranslation("neikit.command.me.status",
                        MeRefillNetwork.shortId(meNetwork), new ChatComponentTranslation(key)));
            }
        }
    }

    static void meChanged(NetHandlerPlayClient handler) {
        Minecraft.getMinecraft().func_152344_a(() -> {
            if (connected(handler) && supportsMe() && !meLinking()) MeContinuation.stockChanged();
        });
    }

    public static void cancelMe(int tree, int sequence) {
        if (supportsMe()) MeRefillNetwork.cancel(tree, sequence);
    }

    public static boolean refillMe(int tree, int sequence, List<MeRefill> needs) {
        return supportsMe() && !meLinking() && MeRefillNetwork.refill(tree, sequence, meNetwork, needs);
    }

    static void meReply(NetHandlerPlayClient handler, int tree, int sequence, String status, boolean pending, int[] moved) {
        Minecraft.getMinecraft().func_152344_a(() -> {
            if (connected(handler)) MeContinuation.reply(tree, sequence, status, pending, moved);
        });
    }

    private static boolean connected(NetHandlerPlayClient net) {
        return net != null && net.getNetworkManager() == remote;
    }

    public static void addButton() {
        if (button != null && available() && LayoutManager.options != null) {
            button.x = LayoutManager.options.x;
            button.y = LayoutManager.options.y - LayoutManager.options.h - 2;
            button.w = LayoutManager.options.w;
            button.h = LayoutManager.options.h;
            LayoutManager.addWidget(button);
        }
    }

    public static long stockVersion() {
        return version;
    }

    private static long syncStock(PreparationStock target, long previousVersion) {
        long current = version;
        if (current != previousVersion) {
            ItemStack[] items = stock.slots;
            for (int i = 0; i < PreparationStock.SIZE; i++) {
                ItemStack stack = i < items.length ? items[i] : null;
                if (!ItemStack.areItemStacksEqual(stack, target.items.getStackInSlot(i))) {
                    target.items.setInventorySlotContents(i, stack);
                }
            }
            target.replaceFluids(target.fluids(), fluids);
        }
        return current;
    }

    public static void addStock(ItemStackAmount destination) {
        stock.addTo(destination);
    }

    public static boolean isMachine(GuiContainer gui) {
        return NeiKit.machineTransfer && TransferOverlay.active(gui);
    }

    public static List<ItemStack> stagedItems() {
        return stock.items();
    }

    public static List<FluidStack> stagedFluids() {
        return fluids;
    }

    public static boolean pullFluids(GuiContainer gui, List<FluidStack> requested) {
        if (!supportsFluids() || !canPull(gui)) return false;
        boolean sent = false;
        for (FluidStack fluid : requested) {
            if (PreparationFluidNetwork.send(PreparationFluidNetwork.Move.PULL, gui.inventorySlots.windowId, fluid)) sent = true;
            else oversizedRequest(gui.mc);
        }
        return sent;
    }

    static void takeFluid(int window, FluidStack fluid, boolean returnToNetwork) {
        if (supportsFluids() && !PreparationFluidNetwork.send(returnToNetwork ? PreparationFluidNetwork.Move.RETURN
                : PreparationFluidNetwork.Move.FILL, window, fluid)) oversizedRequest(Minecraft.getMinecraft());
    }

    static void receiveFluids(NetHandlerPlayClient handler, boolean reset, boolean last, List<FluidStack> part) {
        if (!connected(handler)) return;
        if (reset) incomingFluids = new ArrayList<>();
        if (incomingFluids == null) return;
        incomingFluids.addAll(part);
        if (last) {
            fluids = Collections.unmodifiableList(incomingFluids);
            receivedFluids = true;
            incomingFluids = null;
            version++;
        }
    }

    static PreparationInventory stock() {
        return stock;
    }

    public static ItemStackAmount planningInventory(GuiContainer gui, ItemStackAmount inventory) {
        return stock.plan(inventory, isPreparationScreen(gui) || isMachine(gui) || TerminalStock.supports(gui)
                || hasWorkbenchStock(gui));
    }

    public static GuiContainer inventoryScreen(GuiContainer gui) {
        if (gui instanceof IGuiContainerOverlay) {
            GuiContainer first = ((IGuiContainerOverlay) gui).getFirstScreen();
            if (first != null) return first;
        }
        return gui;
    }

    public static void notice(String key) {
        GuiScreen gui = Minecraft.getMinecraft().currentScreen;
        if (gui instanceof PreparationScreen) ((PreparationScreen) gui).notice(key);
    }

    public static void drawNotice(GuiContainer gui) {
        if (gui instanceof PreparationScreen) ((PreparationScreen) gui).drawNotice();
    }

    public static String machineFilter(GuiContainer gui) {
        if (!(gui instanceof PreparationScreen)) return null;
        PreparationUi.PackedGrid storage = ((PreparationScreen) gui).storage;
        return storage == null ? null : storage.machine;
    }

    static void takeCraftable(PreparationContainer container, boolean single) {
        if (!available() || container.getPlayer().openContainer != container) return;
        if (container.getPlayer().inventory.getItemStack() != null) return;
        GuiScreen screen = Minecraft.getMinecraft().currentScreen;
        if (screen instanceof PreparationScreen) READINESS.takeCraftable(container, (PreparationScreen) screen, single);
    }

    private static boolean supportsWorkbenches() {
        return workbenchRemote != null && workbenchRemote == remote && available();
    }

    private static PreparationWorkbench stockedWorkbench(GuiContainer gui) {
        return gui != null && !stock.items().isEmpty() && supportsWorkbenches()
                ? PreparationWorkbench.of(gui.inventorySlots) : null;
    }

    public static boolean hasWorkbenchStock(GuiContainer gui) {
        return stockedWorkbench(gui) != null;
    }

    public static IOverlayHandler workbenchOverlay(GuiContainer gui, IRecipeHandler recipe, IOverlayHandler original) {
        if (gui == null || original == null || !(recipe instanceof TemplateRecipeHandler)) return original;
        Class<?> type = original.getClass();
        boolean station = type.getName().equals("tconstruct.plugins.nei.CraftingStationOverlayHandler");
        if (!station && type != DefaultOverlayHandler.class) return original;
        PreparationWorkbench workbench = stockedWorkbench(inventoryScreen(gui));
        if (workbench == null || workbench.station != station) return original;
        String identifier = ((TemplateRecipeHandler) recipe).getOverlayIdentifier();
        return "crafting".equals(identifier) || "crafting2x2".equals(identifier)
                ? new PreparationCrafting(workbench, original) : original;
    }

    public static void beginWorkbenchTask() {
        NATIVE_CRAFT.remove();
    }

    public static boolean usedNativeWorkbench(GuiContainer gui) {
        return NATIVE_CRAFT.get() == gui;
    }

    public static ItemStackAmount workbenchInventory(GuiContainer gui) {
        if (!isPreparationScreen(gui)) {
            PreparationWorkbench workbench = PreparationWorkbench.of(gui.inventorySlots);
            ItemStackAmount available = new ItemStackAmount();
            if (workbench == null) return available;
            for (Object entry : gui.inventorySlots.inventorySlots) {
                Slot slot = (Slot) entry;
                if (slot.getHasStack() && workbench.isSource(slot, gui.mc.thePlayer)) available.add(slot.getStack());
            }
            addStock(available);
            return available;
        }
        // The real slots include the expansion chest and the result preview.
        PreparationContainer container = (PreparationContainer) gui.inventorySlots;
        ItemStackAmount available = ItemStackAmount.of(Arrays.asList(gui.mc.thePlayer.inventory.mainInventory));
        addStock(available);
        for (int i = 0; i < container.matrix.getSizeInventory(); i++) {
            ItemStack item = container.matrix.getStackInSlot(i);
            if (item != null) available.add(item);
        }
        return available;
    }

    public static boolean isPreparationScreen(GuiScreen gui) {
        return gui instanceof PreparationScreen;
    }

    public static boolean isModularScreen(GuiScreen gui) {
        return gui instanceof IMuiScreen;
    }

    public static void drawInputs(Rectangle area, List<Hint> hints) {
        PreparationMaterialTooltip.drawInputs(GuiContext.getDefault(), area, hints);
    }

    public static Slot hoveredSlot(GuiScreen gui) {
        IWidget widget = ((IMuiScreen) gui).getScreen().getContext().getTopHovered();
        if (!(widget instanceof IVanillaSlot)) return null;
        IVanillaSlot slot = (IVanillaSlot) widget;
        return slot.handleAsVanillaSlot() ? slot.getVanillaSlot() : null;
    }

    public static boolean scrollStock(GuiScreen gui, Slot slot, int count) {
        if (!(gui instanceof PreparationScreen)) return false;
        return ((PreparationScreen) gui).take(slot, 1, 0, count);
    }

    public static boolean clickStock(GuiScreen gui, Slot slot, int button, boolean shift) {
        return gui instanceof PreparationScreen && ((PreparationScreen) gui).take(slot, shift ? 1 : 0, button, 64);
    }

    public static void treeChanged() {
        treeRevision++;
    }

    public static Set<String> updateReadiness(GuiContainer screen, BookmarkGrid grid, int groupId, MachineFluids fluids) {
        PreparationContainer current = screen instanceof PreparationScreen ? (PreparationContainer) screen.inventorySlots : null;
        if (current != null) current.stockVersion = syncStock(current.stock, current.stockVersion);
        READINESS.update(current, grid, groupId, treeRevision, fluids);
        return READINESS.fluidHandlers();
    }

    static PreparationReadiness.Step step(RecipeId recipe, String machine) {
        return READINESS.step(recipe, machine);
    }

    static List<BookmarkItem> recipeIngredients(PreparationStock stock) {
        return READINESS.ingredients(stock);
    }

    static List<PreparationLayout.Credit> takenIngredients() {
        return READINESS.taken();
    }

    static Map<Integer, Map<RecipeId, Long>> fluidUses(String machine) {
        return READINESS.fluidUses(machine);
    }

    static void noteTaken(List<BookmarkItem> recipeDefinition, RecipeId recipe, ItemStack item, int count) {
        READINESS.noteTaken(recipeDefinition, recipe, item, count);
    }

    static boolean takeStock(int window, int source, ItemStack stack, int amount, int mode, int button,
            IntConsumer complete) {
        int request = ++takeId;
        TAKES.put(request, new PendingTake(window, complete));
        if (PreparationNetwork.send(new PreparationNetwork.Take(window, request, source, stack, amount, mode, button))) {
            return true;
        }
        TAKES.remove(request);
        return false;
    }

    static void taken(NetHandlerPlayClient handler, int window, int request, int count) {
        if (!connected(handler)) return;
        PendingTake take = TAKES.remove(request);
        if (take != null && take.window == window) take.complete.accept(count);
    }

    public static boolean canPull(GuiContainer gui) {
        if (gui == null || !available()) return false;
        IBookmarkContainerHandler handler = BookmarkContainerInfo.getBookmarkContainerHandler(gui);
        return handler != null && PreparationSources.supports(gui.inventorySlots, handler.getClass().getName());
    }

    public static boolean readStorageSlots(GuiContainer gui, ItemStackAmount destination) {
        Predicate<Slot> storage = PreparationSources.storageSlots(gui.inventorySlots);
        if (storage == null) return false;
        for (Object entry : gui.inventorySlots.inventorySlots) {
            Slot slot = (Slot) entry;
            if (storage.test(slot) && slot.getHasStack() && slot.canTakeStack(gui.mc.thePlayer)) {
                destination.add(slot.getStack());
            }
        }
        return true;
    }

    public static GuiContainer sourceGui(GuiContainer gui) {
        if (gui instanceof IGuiContainerOverlay) {
            GuiContainer first = ((IGuiContainerOverlay) gui).getFirstScreen();
            if (first != gui && (first instanceof PreparationScreen || canPull(first))) return first;
        }
        return gui;
    }

    public static boolean pullBatch(GuiContainer gui, Batch batch) {
        if (!supportsBatches() || gui.mc.thePlayer.inventory.getItemStack() != null || pendingBatch != null) return false;
        pendingBatch = batch;
        batchDeadline = Minecraft.getSystemTime() + 10000;
        if (!PreparationNetwork.sendBatch(new PreparationNetwork.Batch(gui.inventorySlots.windowId, ++batchId,
                batch.materials.values()))) {
            pendingBatch = null;
            oversizedRequest(gui.mc);
            return false;
        }
        return true;
    }

    static void batchResult(NetHandlerPlayClient handler, int id, boolean moved) {
        Minecraft.getMinecraft().func_152344_a(() -> {
            if (!connected(handler) || pendingBatch == null || id != batchId) return;
            if (moved) extracted = pendingBatch;
            else notice("no_batch");
            pendingBatch = null;
        });
    }

    public static boolean pull(GuiContainer gui, ItemStackAmount requested) {
        boolean taking = gui instanceof PreparationScreen;
        if (taking) {
            if (!available() || gui.mc.thePlayer.inventory.getItemStack() != null) return false;
        } else if (!canPull(gui)) return false;
        List<ItemStack> items = new ArrayList<>();
        for (ItemStack request : requested.values()) {
            if (request != null && request.stackSize > 0) items.add(request);
        }
        PullPriority destination = taking ? PullPriority.PLAYER_ONLY : priority.get();
        if (!PreparationNetwork.Pull.sendItems(gui.inventorySlots.windowId, destination, items)) {
            oversizedRequest(gui.mc);
        }
        return !items.isEmpty();
    }

    static boolean deposit() {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.theWorld == null || mc.thePlayer == null || !mc.thePlayer.isEntityAlive() || !available()
                || mc.thePlayer.inventory.getItemStack() != null) return false;
        Container open = mc.thePlayer.openContainer;
        if (open != mc.thePlayer.inventoryContainer && !(open instanceof PreparationContainer)) return false;
        if (!supportsDeposits()) return depositNotice(mc, "deposit_unsupported");
        if (depositStockVersion == 0 || incoming != null || supportsFluids() && (!receivedFluids || incomingFluids != null)) {
            return depositNotice(mc, "deposit_waiting");
        }
        if (stock == EMPTY) return depositNotice(mc, "deposit_full");
        ItemStack[] inventory = mc.thePlayer.inventory.mainInventory;
        if (inventory.length < StockMoves.PLAYER_STORAGE_SLOTS) return false;
        int[] counts = READINESS.depositCounts(inventory, stock, fluids);
        if (counts == null) return depositNotice(mc, "deposit_no_tree");
        if (Arrays.stream(counts).noneMatch(count -> count > 0)) return depositNotice(mc, "deposit_empty");
        if (!PreparationNetwork.sendDeposit(new PreparationNetwork.Deposit(open.windowId, depositStockVersion,
                inventory, counts))) oversizedRequest(mc);
        return true;
    }

    private static boolean depositNotice(Minecraft mc, String key) {
        if (isPreparationScreen(mc.currentScreen)) notice(key);
        else mc.thePlayer.addChatMessage(new ChatComponentTranslation("neikit.preparation." + key));
        return true;
    }

    static void receiveStock(NetHandlerPlayClient handler, PreparationNetwork.Stock reply) {
        if (!connected(handler)) return;
        if (reply.reset) incoming = new ItemStack[PreparationStock.SIZE];
        if (incoming == null) incoming = Arrays.copyOf(stock.slots, PreparationStock.SIZE);
        for (PreparationNetwork.SlotUpdate change : reply.slots) incoming[change.index] = change.stack;
        if (reply.last) {
            stock = reply.capacity == 0 ? EMPTY : new PreparationInventory(incoming);
            depositStockVersion = reply.version;
            incoming = null;
            version++;
        }
    }

    static boolean fill(GuiContainer gui, ItemStack[] ingredients, ItemStack result, int count) {
        boolean nativeWorkbench = !isPreparationScreen(gui);
        if ((nativeWorkbench ? !hasWorkbenchStock(gui) : !available())
                || gui.mc.thePlayer.openContainer != gui.inventorySlots
                || gui.mc.thePlayer.inventory.getItemStack() != null) return false;
        boolean sent = PreparationNetwork.sendWorkbench(new PreparationNetwork.Workbench(gui.inventorySlots.windowId, 0,
                count, ingredients, result), nativeWorkbench);
        if (!sent) oversizedRequest(gui.mc);
        return sent;
    }

    public static void oversizedRequest(Minecraft mc) {
        mc.func_152344_a(() -> mc.thePlayer.addChatMessage(
                new ChatComponentTranslation("neikit.preparation.request_too_large")));
    }

    static boolean craft(GuiContainer gui, ItemStack[] ingredients, ItemStack result, int count) {
        boolean nativeWorkbench = !isPreparationScreen(gui);
        if (gui.mc.func_152345_ab() || gui.mc.currentScreen != gui
                || (nativeWorkbench ? !hasWorkbenchStock(gui) : !available())) return false;
        int id = CRAFT_IDS.incrementAndGet();
        CompletableFuture<Integer> reply = new CompletableFuture<>();
        CRAFTS.put(id, reply);
        try {
            if (!PreparationNetwork.sendWorkbench(new PreparationNetwork.Workbench(gui.inventorySlots.windowId, id, count,
                    ingredients, result), nativeWorkbench)) {
                oversizedRequest(gui.mc);
                return false;
            }
            if (nativeWorkbench) NATIVE_CRAFT.set(gui);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (gui.mc.currentScreen == gui && System.nanoTime() < deadline) {
                try {
                    return reply.get(100, TimeUnit.MILLISECONDS) > 0;
                } catch (TimeoutException ignored) {
                    // Stop waiting as soon as the player closes the crafting screen.
                }
            }
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException e) {
            throw new IllegalStateException(e.getCause());
        } finally {
            CRAFTS.remove(id);
        }
        return false;
    }

    static void crafted(NetHandlerPlayClient handler, int id, int count) {
        CompletableFuture<Integer> future = connected(handler) ? CRAFTS.get(id) : null;
        if (future != null) future.complete(count);
    }

    public static final class Events {
        @SubscribeEvent
        public void registration(FMLNetworkEvent.CustomPacketRegistrationEvent<?> event) {
            if (event.side != Side.CLIENT) return;
            NetworkManager connection = "REGISTER".equals(event.operation) ? event.manager : null;
            if (event.registrations.contains(PreparationNetwork.NAME)) remote = connection;
            if (event.registrations.contains(PreparationNetwork.BATCH_NAME)) batchRemote = connection;
            if (event.registrations.contains(PreparationNetwork.WORKBENCH_NAME)) workbenchRemote = connection;
            if (event.registrations.contains(PreparationNetwork.DEPOSIT_NAME)) depositRemote = connection;
            if (event.registrations.contains(PreparationFluidNetwork.NAME)) fluidRemote = connection;
            if (event.registrations.contains(MeRefillNetwork.NAME) && Loader.isModLoaded("appliedenergistics2")) {
                meRemote = connection;
            }
        }

        @SubscribeEvent
        public void disconnected(FMLNetworkEvent.ClientDisconnectionFromServerEvent event) {
            if (remote == event.manager) remote = null;
            if (batchRemote == event.manager) batchRemote = null;
            if (workbenchRemote == event.manager) workbenchRemote = null;
            if (depositRemote == event.manager) depositRemote = null;
            if (fluidRemote == event.manager) fluidRemote = null;
            if (meRemote == event.manager) meRemote = null;
        }

        @SubscribeEvent
        public void tick(TickEvent.ClientTickEvent event) {
            if (event.phase != TickEvent.Phase.START) return;
            Minecraft mc = Minecraft.getMinecraft();
            NetworkManager connection = mc.thePlayer != null && available() ? remote : null;
            if (pendingBatch != null && Minecraft.getSystemTime() > batchDeadline) {
                pendingBatch = null;
                notice("timeout");
            }
            if (subscribed != connection) {
                resetConnection(connection);
                if (connection != null) subscribe(preference());
            } else if (connection != null) {
                Boolean desired = preference();
                if (!Objects.equals(sentPreference, desired)) subscribe(desired);
            }
            if (connection == null || meRemote != connection) {
                subscribedMe = null;
            } else if (subscribedMe != connection && MeRefillNetwork.select(MeRefillNetwork.Action.HELLO, ++selectionId, 0, "")) {
                subscribedMe = connection;
            }
            if (meLinking() && Minecraft.getSystemTime() >= selectionDeadline) {
                pendingSelection = 0;
                reportMeResult("me_timeout");
                MeContinuation.connectionChanged();
            }
            NetworkManager fluidConnection = connection != null && fluidRemote == connection ? connection : null;
            if (subscribedFluids != fluidConnection) {
                subscribedFluids = fluidConnection;
                if (fluidConnection != null) PreparationFluidNetwork.send(PreparationFluidNetwork.Move.SUBSCRIBE, 0, null);
            }
        }

        private Boolean preference() {
            return supportsDeposits() ? mainInventoryOnly.getAsBoolean() : null;
        }

        private void subscribe(Boolean preference) {
            if (PreparationNetwork.send(new PreparationNetwork.Subscribe(preference))) sentPreference = preference;
        }

        private void resetConnection(NetworkManager connection) {
            MeContinuation.disconnected();
            meNetwork = "";
            meStatus = "";
            meNetworks = Collections.emptyList();
            pendingSelection = 0;
            resetBatches();
            subscribed = connection;
            sentPreference = null;
            stock = EMPTY;
            depositStockVersion = 0;
            incoming = null;
            fluids = Collections.emptyList();
            incomingFluids = null;
            receivedFluids = false;
            version++;
            TAKES.clear();
            READINESS.update(null, null, -1, treeRevision, MachineFluids.EMPTY);
        }
    }

    private static final class PendingTake {
        final int window;
        final IntConsumer complete;

        PendingTake(int window, IntConsumer complete) {
            this.window = window;
            this.complete = complete;
        }
    }
}
