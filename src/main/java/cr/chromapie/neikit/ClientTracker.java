package cr.chromapie.neikit;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.ToLongFunction;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.client.resources.IReloadableResourceManager;
import net.minecraft.client.resources.Language;
import net.minecraft.event.ClickEvent;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.ChatComponentTranslation;
import net.minecraftforge.client.ClientCommandHandler;
import net.minecraftforge.client.event.GuiOpenEvent;
import net.minecraftforge.client.event.GuiScreenEvent;
import net.minecraftforge.client.event.RenderWorldLastEvent;
import net.minecraftforge.common.MinecraftForge;

import codechicken.nei.ItemPanels;
import codechicken.nei.NEIClientConfig;
import codechicken.nei.api.IGuiContainerOverlay;
import codechicken.nei.bookmark.BookmarkGrid;
import codechicken.nei.bookmark.BookmarkGroup;
import codechicken.nei.bookmark.BookmarkItem;
import codechicken.nei.bookmark.tree.GuiCraftingTree;
import codechicken.nei.config.ConfigSet;
import codechicken.nei.guihook.GuiContainerManager;
import codechicken.nei.recipe.Recipe.RecipeId;
import codechicken.nei.event.NEIConfigsLoadedEvent;
import cr.chromapie.neikit.preparation.Preparation;
import cr.chromapie.neikit.preparation.PreparationClient;
import cr.chromapie.neikit.preparation.PreparationHotkey;
import cpw.mods.fml.client.event.ConfigChangedEvent;
import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.eventhandler.EventPriority;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
import cpw.mods.fml.relauncher.ReflectionHelper;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

@SideOnly(Side.CLIENT)
public final class ClientTracker {
    private static final String SNAPSHOT_KEY = "craftingTree.useInventorySnapshot";
    private static final int REFRESH_TICKS = 5;
    private static ClientTracker instance;

    // These two NEI fields identify the group opened by the native crafting-tree GUI.
    private static final Field TREE_GRID = ReflectionHelper.findField(GuiCraftingTree.class, "grid");
    private static final Field TREE_GROUP = ReflectionHelper.findField(GuiCraftingTree.class, "groupId");

    private static final Method REBUILD_TREE = Arrays.stream(GuiCraftingTree.class.getDeclaredMethods())
            .filter(method -> method.getName().equals("rebuildTree") && method.getParameterCount() == 1)
            .findFirst().orElseThrow(() -> new IllegalStateException("Cannot find the NEI crafting tree refresh"));

    static {
        REBUILD_TREE.setAccessible(true);
    }

    private final LanServer lan = new LanServer();
    private final MachineTracker machines;
    private final MachineProbeClient machineProbe;
    private final MachineOverlay machineOverlay = new MachineOverlay();
    private final RecipeTabCatalog recipeTabs = new RecipeTabCatalog(Settings.file.getConfigFile().getParentFile().toPath());
    private final Map<BookmarkGroup, Selection> selections = new IdentityHashMap<>();
    private Selection selection;
    private GuiCraftingTree openingTree;
    private Plan plan = Plan.NO_TREE;
    private Plan shownPlan = Plan.NO_TREE;
    private int ticksUntilRefresh;
    private int sharingPort;
    private boolean shareNoticeShown;
    private Runnable pendingScreen;
    private long preparationVersion;
    private final PreparationHotkey preparationHotkey = Preparation.enabled ? new PreparationHotkey() : null;

    static void initialize(File config, MachineProbeNetwork network) {
        Settings.initialize(config);
        if (Preparation.enabled) {
            PreparationClient.initialize(() -> Settings.pullPriority, Settings::cyclePullPriority,
                    () -> Settings.mainInventoryOnly);
        }
        instance = new ClientTracker(network);
        instance.register();
    }

    private ClientTracker(MachineProbeNetwork network) {
        machineProbe = new MachineProbeClient(network);
        machines = new MachineTracker(machineProbe);
    }

    private void register() {
        GuiContainerManager.addDrawHandler(InputHints.INSTANCE);
        FMLCommonHandler.instance().bus().register(this);
        FMLCommonHandler.instance().bus().register(machineProbe);
        MinecraftForge.EVENT_BUS.register(this);
        ClientCommandHandler.instance.registerCommand(new HandlerCommand(machines, recipeTabs,
                () -> pendingScreen = this::openConfig, () -> pendingScreen = this::openTabManager, this::applyConfig));
        ((IReloadableResourceManager) Minecraft.getMinecraft().getResourceManager())
                .registerReloadListener(manager -> {
                    machineOverlay.invalidateLayout();
                    MachineRecipePanel.invalidate();
                    recipeTabs.invalidate();
                });
        Runtime.getRuntime().addShutdownHook(new Thread(lan::close, "NEI Kit LAN shutdown"));
        applyConfig();
    }

    @SubscribeEvent
    public void onTreeOpened(GuiScreenEvent.InitGuiEvent.Post event) {
        Minecraft mc = Minecraft.getMinecraft();
        if (event.gui == mc.currentScreen && event.gui instanceof GuiCraftingTree && NEIClientConfig.world != null) {
            boolean reopening = event.gui == openingTree;
            openingTree = null;
            try {
                BookmarkGrid grid = (BookmarkGrid) TREE_GRID.get(event.gui);
                int groupId = TREE_GROUP.getInt(event.gui);
                BookmarkGroup group = grid.getGroup(groupId);
                if (group == null || !reopening && selection != null && selection.valid(NEIClientConfig.world)
                        && (selection.grid != grid || selection.groupId != groupId)) return;
                selectTree(grid, groupId, group, NEIClientConfig.world);
                if (group.crafting != null && Preparation.enabled && selection.world.nbt.getBoolean(SNAPSHOT_KEY)) {
                    selection.updateTree();
                    selection.linkTree();
                }
                if (reopening && selection.tracker.isComplete()) {
                    if (selection.continuation != null) selection.continuation.reopen();
                    selection.tracker.reopen();
                }
                ticksUntilRefresh = 0;
            } catch (IllegalAccessException e) {
                throw new IllegalStateException("Cannot read the selected NEI crafting tree", e);
            }
        }
    }

    static void focusPulledTree(BookmarkGrid grid, int groupId, GuiContainer source) {
        ClientTracker client = instance;
        ConfigSet world = NEIClientConfig.world;
        if (client == null || world == null || grid == null) return;
        BookmarkGroup group = grid.getGroup(groupId);
        if (group == null || group.crafting == null) return;
        if (client.selectTree(grid, groupId, group, world)) {
            if (Preparation.enabled && PreparationClient.isPreparationScreen(source)) {
                PreparationClient.updateReadiness(source, grid, groupId, client.machines.fluids);
            }
            Minecraft mc = source.mc;
            client.refreshPlan(mc, mc.getLanguageManager().getCurrentLanguage().getLanguageCode());
            client.shownPlan = client.plan;
        }
        if (world.nbt.getBoolean(SNAPSHOT_KEY)) MeContinuation.link(grid, groupId, source);
    }

    public static boolean isFocusedTree(BookmarkGrid grid, int groupId) {
        Selection focus = instance == null ? null : instance.selection;
        return focus != null && focus.grid == grid && focus.groupId == groupId && focus.group.crafting != null
                && focus.valid(NEIClientConfig.world);
    }

    public static ToLongFunction<RecipeId> focusedRecipeRemaining(BookmarkGrid grid, int groupId) {
        if (!isFocusedTree(grid, groupId)) return null;
        Selection focus = instance.selection;
        focus.updateTree();
        if (focus.tracker.isComplete()) return recipe -> 0;
        MeContinuation.Job job = focus.continuation;
        return job == null || job.revision != focus.tracker.definitionVersion() ? recipe -> Long.MAX_VALUE
                : job.progress::remaining;
    }

    private boolean selectTree(BookmarkGrid grid, int groupId, BookmarkGroup group, ConfigSet world) {
        if (selection != null && selection.grid == grid && selection.groupId == groupId && selection.group == group
                && selection.world == world) return false;
        if (Preparation.enabled && selection != null) PreparationClient.resetBatches();
        selections.values().removeIf(previous -> previous.discardIfInvalid(world));
        selection = selections.computeIfAbsent(group, value -> new Selection(grid, groupId, group, world));
        plan = Plan.NO_TREE;
        shownPlan = Plan.NO_TREE;
        ticksUntilRefresh = 0;
        return true;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onGuiOpen(GuiOpenEvent event) {
        if (event.gui != Minecraft.getMinecraft().currentScreen) InputHints.INSTANCE.closeScreen();
        openingTree = event.gui instanceof GuiCraftingTree && event.gui != Minecraft.getMinecraft().currentScreen
                ? (GuiCraftingTree) event.gui : null;
    }

    @SubscribeEvent
    public void onNeiConfigsLoaded(NEIConfigsLoadedEvent event) {
        recipeTabs.invalidate();
    }

    @SubscribeEvent
    public void onConfigChanged(ConfigChangedEvent.PostConfigChangedEvent event) {
        if (NeiKit.MOD_ID.equals(event.modID)) {
            Settings.sync();
            applyConfig();
        }
    }

    private void applyConfig() {
        machineOverlay.invalidateLayout();
        int port = Settings.lanEnabled ? Settings.lanPort : 0;
        if (port != sharingPort) {
            sharingPort = port;
            shareNoticeShown = false;
            lan.close();
            if (port != 0) {
                try {
                    lan.start(port);
                } catch (IOException e) {
                    NeiKit.LOG.warn("Could not start crafting-plan sharing on port {}", port, e);
                }
            }
        }
        ticksUntilRefresh = 0;
    }

    private void openConfig() {
        Minecraft mc = Minecraft.getMinecraft();
        mc.displayGuiScreen(new ConfigGuiFactory.Screen(mc.currentScreen));
    }

    private void openTabManager() {
        RecipeTabEditor.open(Settings.recipeTabs, tabs -> {
            Settings.storeRecipeTabs(tabs);
            Settings.sync();
        });
    }

    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        Minecraft mc = Minecraft.getMinecraft();
        if (pendingScreen != null) {
            Runnable open = pendingScreen;
            pendingScreen = null;
            open.run();
        }
        Language language = mc.getLanguageManager().getCurrentLanguage();
        recipeTabs.tick(language.getLanguageCode());
        refreshOpenTree(mc);
        refreshPlan(mc, language.getLanguageCode());
        Plan shown = InputHints.INSTANCE.update(mc, selection == null || plan.state != Plan.State.ACTIVE
                ? Plan.NO_TREE : selection.tracker.current(), machines.catalog, machineProbe);
        Set<String> preparationHandlers = Collections.emptySet();
        if (Preparation.enabled) {
            GuiContainer container = mc.currentScreen instanceof GuiContainer ? (GuiContainer) mc.currentScreen : null;
            if (container instanceof IGuiContainerOverlay) {
                container = ((IGuiContainerOverlay) container).getFirstScreen();
            }
            preparationHandlers = PreparationClient.updateReadiness(container, selection == null ? null : selection.grid,
                    selection == null ? -1 : selection.groupId, machines.fluids);
        }
        MeContinuation.tick(selection == null ? plan : selection.tracker.current(), machineProbe.inputs);
        if (preparationHotkey != null) preparationHotkey.poll(mc);
        boolean craftableStock = Settings.hudEnabled || lan.isOpen();
        machines.tick(mc, plan, preparationHandlers, CraftableMaterialPull.fluidHandlers(), craftableStock);
        shownPlan = shown.state == Plan.State.ACTIVE ? shown : plan;
        if (craftableStock && !InputHints.INSTANCE.hasMatchingWindow()) shownPlan = machines.withReachableStock(mc, shownPlan);
        lan.publish(shownPlan, language, MeContinuation.message());
        CraftableMaterialPull.finish(machines.fluids, machines.awaitingFluids);
    }

    private void refreshOpenTree(Minecraft mc) {
        if (!Preparation.enabled || preparationVersion == PreparationClient.stockVersion()) return;
        preparationVersion = PreparationClient.stockVersion();
        if (selection == null || !selection.valid(NEIClientConfig.world)
                || !selection.world.nbt.getBoolean(SNAPSHOT_KEY) || !(mc.currentScreen instanceof GuiCraftingTree)) {
            return;
        }
        try {
            REBUILD_TREE.invoke(mc.currentScreen, new Object[] { null });
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Cannot refresh the NEI crafting tree", e);
        }
    }

    // Opening preparation directly after joining does not fire the crafting-tree GUI event.
    private void restorePreparationTree() {
        if (NEIClientConfig.world == null || ItemPanels.bookmarkPanel == null) return;
        BookmarkGrid grid = ItemPanels.bookmarkPanel.getGrid();
        if (grid == null) return;
        int candidate = -1;
        for (int i = 0; i < grid.size(); i++) {
            BookmarkItem item = grid.getBookmarkItem(i);
            if (item.recipeId == null || item.type != BookmarkItem.BookmarkItemType.RESULT) continue;
            int id = item.groupId;
            if (id == candidate) continue;
            BookmarkGroup group = grid.getGroup(id);
            if (group == null || group.crafting == null) continue;
            if (candidate != -1) return;
            candidate = id;
        }
        if (candidate != -1) {
            selectTree(grid, candidate, grid.getGroup(candidate), NEIClientConfig.world);
        }
    }

    private void refreshPlan(Minecraft mc, String language) {
        if (mc.theWorld == null || mc.thePlayer == null) {
            MeContinuation.tree(null);
            selection = null;
            selections.values().forEach(Selection::discardContinuation);
            selections.clear();
            shareNoticeShown = false;
            plan = Plan.NO_TREE;
            return;
        }
        if (sharingPort != 0 && !shareNoticeShown) {
            showShareNotice(mc);
            shareNoticeShown = true;
        }
        if (selection != null && !selection.valid(NEIClientConfig.world)) {
            selection = null;
        }
        if (selection == null || ticksUntilRefresh <= 0) {
            selections.values().removeIf(previous -> previous.discardIfInvalid(NEIClientConfig.world));
        }
        if (Preparation.enabled && PreparationClient.isPreparationScreen(mc.currentScreen)
                && (selection == null || selection.group.crafting == null)) {
            if (ticksUntilRefresh-- <= 0) {
                ticksUntilRefresh = REFRESH_TICKS - 1;
                restorePreparationTree();
            }
        }
        if (selection == null) {
            MeContinuation.tree(null);
            plan = Plan.NO_TREE;
            return;
        }
        boolean snapshotEnabled = selection.world.nbt.getBoolean(SNAPSHOT_KEY);
        if (selection.group.crafting == null) {
            MeContinuation.tree(null);
            selection.discardContinuation();
            selection.tracker.clearTree();
            plan = snapshotEnabled ? Plan.EMPTY : Plan.SNAPSHOT_OFF;
            return;
        }
        boolean tracking = snapshotEnabled && (Settings.hudEnabled || Settings.machineMarkers
                || Settings.autoRefill || InputHints.INSTANCE.enabled() || lan.isOpen());
        boolean scheduled = ticksUntilRefresh-- <= 0;
        scheduled |= tracking && (!language.equals(selection.language) || plan == Plan.SNAPSHOT_OFF);
        if (scheduled) {
            ticksUntilRefresh = REFRESH_TICKS - 1;
        }
        if (!tracking) {
            MeContinuation.tree(null);
            if (scheduled && selection.tracker.isComplete()) {
                selection.updateTree();
            }
            if (!snapshotEnabled) {
                selection.tracker.discardInventory();
                plan = Plan.SNAPSHOT_OFF;
            }
            return;
        }
        if (scheduled) {
            selection.language = language;
            selection.updateTree();
        }
        selection.linkTree();
        boolean changed = selection.tracker.updateInventory(mc.thePlayer.inventoryContainer,
                mc.thePlayer.inventory.getItemStack(), batch -> InputHints.INSTANCE.batchLoaded(mc.thePlayer, batch, machineProbe.inputs));
        if (!scheduled) {
            if (!changed) {
                return;
            }
            selection.updateTree();
            selection.linkTree();
        }
        Plan current = selection.tracker.refresh(language, scheduled);
        if (current != null) {
            plan = current;
        }
    }

    private void showShareNotice(Minecraft mc) {
        if (!lan.isOpen()) {
            mc.thePlayer.addChatMessage(new ChatComponentTranslation("neikit.lan.failed", sharingPort));
            return;
        }
        List<String> urls = lan.urls(sharingPort);
        ChatComponentTranslation notice = new ChatComponentTranslation("neikit.lan.started");
        String separator = " ";
        for (String url : urls) {
            ChatComponentText link = new ChatComponentText(url);
            link.getChatStyle().setChatClickEvent(new ClickEvent(ClickEvent.Action.OPEN_URL, url)).setUnderlined(true);
            notice.appendText(separator).appendSibling(link);
            separator = "  |  ";
        }
        mc.thePlayer.addChatMessage(notice);
    }

    @SubscribeEvent
    public void onRenderWorld(RenderWorldLastEvent event) {
        Minecraft mc = Minecraft.getMinecraft();
        if (Settings.machineMarkers && mc.thePlayer != null
                && mc.currentScreen == null && !mc.gameSettings.hideGUI) {
            machineOverlay.project(mc, machines.markers(mc.theWorld), machines.inputMarkers(mc.theWorld),
                    event.partialTicks, plan.workbenchReady);
        }
    }

    @SubscribeEvent
    public void onRenderFrame(TickEvent.RenderTickEvent event) {
        if (event.phase == TickEvent.Phase.END) {
            // Draw after Angelica's HUD cache so a completed plan disappears in the next frame.
            machineOverlay.draw(Minecraft.getMinecraft(), shownPlan, machines.processing);
        }
    }

    private static final class Selection {
        final BookmarkGrid grid;
        final int groupId;
        final BookmarkGroup group;
        final ConfigSet world;

        private final CraftingPlanTracker tracker = new CraftingPlanTracker();
        private MeContinuation.Job continuation;
        private String language;

        Selection(BookmarkGrid grid, int groupId, BookmarkGroup group, ConfigSet world) {
            this.grid = grid;
            this.groupId = groupId;
            this.group = group;
            this.world = world;
        }

        boolean valid(ConfigSet currentWorld) {
            return world == currentWorld && grid.getGroup(groupId) == group;
        }

        boolean discardIfInvalid(ConfigSet currentWorld) {
            if (valid(currentWorld)) return false;
            discardContinuation();
            return true;
        }

        void discardContinuation() {
            if (continuation != null) {
                continuation.cancel();
                continuation = null;
            }
        }

        void updateTree() {
            tracker.updateTree(grid.createChainItems(groupId), group.collapsedRecipes);
        }

        void linkTree() {
            if (!Preparation.enabled) return;
            long revision = tracker.definitionVersion();
            if (continuation == null || continuation.revision != revision) {
                discardContinuation();
                continuation = new MeContinuation.Job(grid, groupId, group, revision);
            }
            MeContinuation.tree(continuation);
        }
    }
}
