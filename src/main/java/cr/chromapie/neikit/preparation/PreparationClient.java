package cr.chromapie.neikit.preparation;

import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntConsumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;
import net.minecraft.network.NetworkManager;
import net.minecraft.util.ChatComponentTranslation;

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
import codechicken.nei.bookmark.BookmarkGrid;
import codechicken.nei.bookmark.BookmarkItem;
import codechicken.nei.recipe.Recipe.RecipeId;
import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
import cpw.mods.fml.common.network.FMLNetworkEvent;
import cpw.mods.fml.relauncher.Side;
import cr.chromapie.neikit.InputAllocation.Hint;
import cr.chromapie.neikit.MachineFluids;

public final class PreparationClient {
    private static final PreparationInventory EMPTY = new PreparationInventory(new ItemStack[0]);
    private static final AtomicInteger CRAFT_IDS = new AtomicInteger();
    private static final Map<Integer, CompletableFuture<Integer>> CRAFTS = new ConcurrentHashMap<>();
    private static final Map<Integer, PendingTake> TAKES = new HashMap<>();
    private static int takeId;
    private static volatile NetworkManager remote;
    private static volatile PreparationInventory stock = EMPTY;
    private static volatile long version;
    private static ItemStack[] incoming;
    private static NetworkManager subscribed;
    private static PreparationButton button;
    private static Supplier<PullPriority> priority;
    private static final PreparationReadiness READINESS = new PreparationReadiness();
    private static long treeRevision;
    private static PendingRecipe pendingRecipe;
    private static RecipeId extracted;
    private static List<ItemStack> extractedItems;

    public static RecipeId extractedRecipe(ItemStackAmount carried) {
        if (extracted != null && extractedItems.stream().noneMatch(carried::contains)) clearExtractedRecipe();
        return extracted;
    }

    public static void clearExtractedRecipe() {
        extracted = null;
        extractedItems = null;
    }

    private static final class PendingRecipe {
        final RecipeId recipe;
        final List<ItemStack> requested;
        final ItemStackAmount carried;
        final ItemStackAmount staged;
        final long sentVersion = version;
        final long deadline = Minecraft.getSystemTime() + 10000;

        PendingRecipe(RecipeId recipe, List<ItemStack> requested, ItemStackAmount carried, ItemStackAmount staged) {
            this.recipe = recipe;
            this.requested = requested;
            this.carried = carried;
            this.staged = staged;
        }

        boolean received(Minecraft mc) {
            if (sentVersion == version) return false;
            ItemStackAmount now = ItemStackAmount.of(Arrays.asList(mc.thePlayer.inventory.mainInventory));
            ItemStackAmount remaining = new ItemStackAmount();
            addStock(remaining);
            return PreparationInventory.transferred(requested, carried, staged, now, remaining);
        }
    }

    private PreparationClient() {}

    public static void initialize(Supplier<PullPriority> preferred, Runnable cycle) {
        priority = preferred;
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

    public static boolean available() {
        return remote != null && connected(Minecraft.getMinecraft().getNetHandler());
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
        }
        return current;
    }

    public static void addStock(ItemStackAmount destination) {
        stock.addTo(destination);
    }

    static PreparationInventory stock() {
        return stock;
    }

    public static ItemStackAmount planningInventory(GuiContainer gui, ItemStackAmount inventory) {
        // The workbench and supported ME terminals already expose staged items to the crafting executor.
        return stock.plan(inventory, isPreparationScreen(gui) || TerminalStock.supports(gui));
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

    static void takeCraftable(PreparationContainer container, String machine) {
        if (!available() || container.getPlayer().openContainer != container) return;
        if (container.getPlayer().inventory.getItemStack() != null) return;
        GuiScreen screen = Minecraft.getMinecraft().currentScreen;
        if (screen instanceof PreparationScreen) READINESS.takeCraftable(container, (PreparationScreen) screen, machine);
    }

    public static ItemStackAmount workbenchInventory(GuiContainer gui) {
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

    static PreparationReadiness.Step step(RecipeId recipe) {
        return READINESS.step(recipe);
    }

    static List<BookmarkItem> recipeIngredients(PreparationStock stock) {
        return READINESS.ingredients(stock);
    }

    static List<PreparationLayout.Credit> takenIngredients() {
        return READINESS.taken();
    }

    static Map<Integer, Map<RecipeId, Long>> fluidUses() {
        return READINESS.fluidUses();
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

    public static void sortInventory(GuiContainer gui, List<Integer> order) {
        if (!available() || gui.mc.thePlayer.inventory.getItemStack() != null) return;
        if (!PreparationNetwork.send(new PreparationNetwork.SortInventory(gui.inventorySlots.windowId, order,
                gui.mc.thePlayer.inventory.mainInventory))) oversizedRequest(gui.mc);
    }

    public static boolean pullRound(GuiContainer gui, ItemStackAmount requested, RecipeId recipe,
            ItemStackAmount carried, ItemStackAmount staged) {
        if (!available() || gui.mc.thePlayer.inventory.getItemStack() != null) return false;
        List<ItemStack> items = new ArrayList<>(requested.values());
        PendingRecipe transfer = new PendingRecipe(recipe, items, carried, staged);
        if (PreparationNetwork.Pull.sendRound(gui.inventorySlots.windowId, items)) pendingRecipe = transfer;
        else oversizedRequest(gui.mc);
        return true;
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

    static void receiveStock(NetHandlerPlayClient handler, PreparationNetwork.Stock reply) {
        if (!connected(handler)) return;
        if (reply.reset) incoming = new ItemStack[PreparationStock.SIZE];
        if (incoming == null) incoming = Arrays.copyOf(stock.slots, PreparationStock.SIZE);
        for (PreparationNetwork.SlotUpdate change : reply.slots) incoming[change.index] = change.stack;
        if (reply.last) {
            stock = reply.capacity == 0 ? EMPTY : new PreparationInventory(incoming);
            incoming = null;
            version++;
        }
    }

    static boolean fill(GuiContainer gui, ItemStack[] ingredients, ItemStack result, int count) {
        if (!available() || gui.mc.thePlayer.openContainer != gui.inventorySlots
                || gui.mc.thePlayer.inventory.getItemStack() != null) return false;
        boolean sent = PreparationNetwork.send(new PreparationNetwork.Workbench(gui.inventorySlots.windowId, 0, count, ingredients,
                result));
        if (!sent) oversizedRequest(gui.mc);
        return sent;
    }

    private static void oversizedRequest(Minecraft mc) {
        mc.func_152344_a(() -> mc.thePlayer.addChatMessage(
                new ChatComponentTranslation("neikit.preparation.request_too_large")));
    }

    static boolean craft(GuiContainer gui, ItemStack[] ingredients, ItemStack result, int count) {
        if (gui.mc.func_152345_ab() || gui.mc.currentScreen != gui || !available()) return false;
        int id = CRAFT_IDS.incrementAndGet();
        CompletableFuture<Integer> reply = new CompletableFuture<>();
        CRAFTS.put(id, reply);
        try {
            if (!PreparationNetwork.send(new PreparationNetwork.Workbench(gui.inventorySlots.windowId, id, count,
                    ingredients, result))) {
                oversizedRequest(gui.mc);
                return false;
            }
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
            if (event.side == Side.CLIENT && event.registrations.contains(PreparationNetwork.NAME)) {
                remote = "REGISTER".equals(event.operation) ? event.manager : null;
            }
        }

        @SubscribeEvent
        public void disconnected(FMLNetworkEvent.ClientDisconnectionFromServerEvent event) {
            if (remote == event.manager) remote = null;
        }

        @SubscribeEvent
        public void tick(TickEvent.ClientTickEvent event) {
            if (event.phase != TickEvent.Phase.START) return;
            Minecraft mc = Minecraft.getMinecraft();
            NetworkManager connection = mc.thePlayer != null && available() ? remote : null;
            if (subscribed == connection) {
                if (connection != null && pendingRecipe != null) {
                    if (Minecraft.getSystemTime() > pendingRecipe.deadline) pendingRecipe = null;
                    else if (pendingRecipe.received(mc)) {
                        extracted = pendingRecipe.recipe;
                        extractedItems = pendingRecipe.requested;
                        pendingRecipe = null;
                    }
                }
                return;
            }
            pendingRecipe = null;
            clearExtractedRecipe();
            subscribed = connection;
            stock = EMPTY;
            incoming = null;
            version++;
            TAKES.clear();
            READINESS.update(null, null, -1, treeRevision, MachineFluids.EMPTY);
            if (connection != null) PreparationNetwork.send(PreparationNetwork.Subscribe.INSTANCE);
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
