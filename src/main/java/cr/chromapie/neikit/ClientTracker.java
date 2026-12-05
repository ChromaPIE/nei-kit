package cr.chromapie.neikit;

import java.awt.Rectangle;

import java.io.IOException;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.IReloadableResourceManager;
import net.minecraft.client.resources.Language;
import net.minecraft.event.ClickEvent;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.Slot;
import net.minecraft.inventory.SlotCrafting;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.ChatComponentTranslation;
import net.minecraftforge.client.ClientCommandHandler;
import net.minecraftforge.client.event.GuiScreenEvent;
import net.minecraftforge.client.event.RenderGameOverlayEvent;
import net.minecraftforge.client.event.RenderWorldLastEvent;
import net.minecraftforge.common.MinecraftForge;

import codechicken.nei.ItemStackAmount;
import codechicken.nei.NEIClientConfig;
import codechicken.nei.bookmark.BookmarkGrid;
import codechicken.nei.bookmark.BookmarkGroup;
import codechicken.nei.bookmark.BookmarkItem;
import codechicken.nei.bookmark.tree.GuiCraftingTree;
import codechicken.nei.config.ConfigSet;
import codechicken.nei.event.NEIConfigsLoadedEvent;
import codechicken.nei.recipe.Recipe.RecipeId;
import cpw.mods.fml.client.event.ConfigChangedEvent;
import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
import cpw.mods.fml.relauncher.ReflectionHelper;

public final class ClientTracker {
    private static final String SNAPSHOT_KEY = "craftingTree.useInventorySnapshot";
    private static final int REFRESH_TICKS = 5;

    // These two NEI 2.8.176 fields identify the group opened by the native crafting-tree GUI.
    private static final Field TREE_GRID = ReflectionHelper.findField(GuiCraftingTree.class, "grid");
    private static final Field TREE_GROUP = ReflectionHelper.findField(GuiCraftingTree.class, "groupId");

    private final LanServer lan = new LanServer();
    private final MachineTracker machines;
    private final MachineProbeClient machineProbe;
    private final MachineOverlay machineOverlay = new MachineOverlay();
    private final RecipeTabCatalog recipeTabs = new RecipeTabCatalog(Settings.file.getConfigFile().getParentFile().toPath());
    private Rectangle hudBounds;
    private Selection selection;
    private Plan plan = Plan.NO_TREE;
    private int ticksUntilRefresh;
    private int sharingPort;
    private boolean shareNoticeShown;
    private boolean openConfig;

    ClientTracker(MachineProbeNetwork network) {
        machineProbe = new MachineProbeClient(network);
        machines = new MachineTracker(machineProbe);
    }

    void register() {
        FMLCommonHandler.instance().bus().register(this);
        FMLCommonHandler.instance().bus().register(machineProbe);
        MinecraftForge.EVENT_BUS.register(this);
        ClientCommandHandler.instance.registerCommand(new HandlerCommand(machines, recipeTabs, () -> openConfig = true, this::applyConfig));
        ((IReloadableResourceManager) Minecraft.getMinecraft().getResourceManager())
                .registerReloadListener(manager -> {
                    machineOverlay.invalidateLayout();
                    recipeTabs.invalidate();
                });
        Runtime.getRuntime().addShutdownHook(new Thread(lan::close, "NEI Kit LAN shutdown"));
        applyConfig();
    }

    @SubscribeEvent
    public void onTreeOpened(GuiScreenEvent.InitGuiEvent.Post event) {
        Minecraft mc = Minecraft.getMinecraft();
        if (event.gui == mc.currentScreen && event.gui instanceof GuiCraftingTree && NEIClientConfig.world != null) {
            try {
                BookmarkGrid grid = (BookmarkGrid) TREE_GRID.get(event.gui);
                int groupId = TREE_GROUP.getInt(event.gui);
                BookmarkGroup group = grid.getGroup(groupId);
                if (group != null && (selection == null || selection.grid != grid || selection.group != group
                        || selection.groupId != groupId || selection.world != NEIClientConfig.world)) {
                    selection = new Selection(grid, groupId, group, NEIClientConfig.world);
                }
                ticksUntilRefresh = 0;
            } catch (IllegalAccessException e) {
                throw new IllegalStateException("Cannot read the selected NEI crafting tree", e);
            }
        }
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
            if (selection != null) {
                selection.inventory = null;
            }
        }
        ticksUntilRefresh = 0;
    }

    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        Minecraft mc = Minecraft.getMinecraft();
        if (openConfig) {
            openConfig = false;
            mc.displayGuiScreen(new ConfigGuiFactory.Screen(mc.currentScreen));
        }
        Language language = mc.getLanguageManager().getCurrentLanguage();
        recipeTabs.tick(language.getLanguageCode());
        refreshPlan(mc, language.getLanguageCode());
        lan.publish(plan, language);
        machines.tick(mc, plan);
    }

    private void refreshPlan(Minecraft mc, String language) {
        if (mc.theWorld == null || mc.thePlayer == null) {
            selection = null;
            shareNoticeShown = false;
            plan = Plan.NO_TREE;
            return;
        }
        if (sharingPort != 0 && !shareNoticeShown) {
            showShareNotice(mc);
            shareNoticeShown = true;
        }
        if (selection == null || selection.world != NEIClientConfig.world
                || selection.grid.getGroup(selection.groupId) != selection.group) {
            selection = null;
            plan = Plan.NO_TREE;
            return;
        }
        if (!selection.world.nbt.getBoolean(SNAPSHOT_KEY)) {
            selection.inventory = null;
            ticksUntilRefresh = 0;
            plan = Plan.SNAPSHOT_OFF;
            return;
        }
        if ((!Settings.hudEnabled && !Settings.machineMarkers && !lan.isOpen())
                || (language.equals(selection.language) && ticksUntilRefresh-- > 0)) {
            return;
        }
        ticksUntilRefresh = REFRESH_TICKS - 1;
        if (selection.group.crafting == null) {
            selection.solver = null;
            plan = Plan.EMPTY;
            return;
        }
        Plan current = selection.refresh(readInventory(mc.thePlayer.inventoryContainer), language);
        if (current != null) {
            plan = current;
        }
    }

    private static ItemStackAmount readInventory(Container container) {
        ItemStackAmount snapshot = new ItemStackAmount();
        for (Object entry : container.inventorySlots) {
            Slot slot = (Slot) entry;
            // Slot take permissions can depend on the active GUI. The tracker counts the items in the player's slots.
            if (!(slot instanceof SlotCrafting) && slot.getHasStack()) {
                snapshot.add(slot.getStack());
            }
        }
        return snapshot;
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
        if (Settings.machineMarkers && plan.state == Plan.State.ACTIVE && mc.thePlayer != null
                && mc.currentScreen == null && !mc.gameSettings.hideGUI) {
            machineOverlay.project(mc, machines.markers(mc.theWorld), machines.inputMarkers(mc.theWorld),
                    event.partialTicks, plan.workbenchReady);
        }
    }

    @SubscribeEvent
    public void onRenderFrame(TickEvent.RenderTickEvent event) {
        if (event.phase == TickEvent.Phase.END) {
            // Angelica caches the Forge HUD. World labels follow the camera on every rendered frame.
            machineOverlay.draw(Minecraft.getMinecraft(), plan, hudBounds);
        }
    }

    @SubscribeEvent
    public void onRenderHud(RenderGameOverlayEvent.Post event) {
        Minecraft mc = Minecraft.getMinecraft();
        if (event.type != RenderGameOverlayEvent.ElementType.ALL || mc.currentScreen != null || mc.gameSettings.hideGUI) {
            return;
        }
        if (Settings.hudEnabled && (plan.state == Plan.State.ACTIVE || plan.state == Plan.State.COMPLETE)) {
            hudBounds = HudOverlay.draw(mc.fontRenderer, event.resolution, plan);
        } else {
            hudBounds = null;
        }
    }

    private static final class Selection {
        final BookmarkGrid grid;
        final int groupId;
        final BookmarkGroup group;
        final ConfigSet world;

        private List<BookmarkItem> chain;
        private Set<RecipeId> collapsed;
        private ItemStackAmount inventory;
        private String language;
        private PlanSolver solver;

        Selection(BookmarkGrid grid, int groupId, BookmarkGroup group, ConfigSet world) {
            this.grid = grid;
            this.groupId = groupId;
            this.group = group;
            this.world = world;
        }

        Plan refresh(ItemStackAmount currentInventory, String currentLanguage) {
            List<BookmarkItem> currentChain = new ArrayList<>(grid.createChainItems(groupId).values());
            boolean changed = solver == null || !collapsed.equals(group.collapsedRecipes) || !sameChain(currentChain);
            if (changed) {
                chain = currentChain;
                collapsed = new HashSet<>(group.collapsedRecipes);
                solver = new PlanSolver(chain, collapsed);
            }
            if (changed || !currentInventory.equals(inventory) || !currentLanguage.equals(language)) {
                inventory = currentInventory;
                language = currentLanguage;
                return solver.calculate(inventory);
            }
            return null;
        }

        private boolean sameChain(List<BookmarkItem> current) {
            if (chain.size() != current.size()) {
                return false;
            }
            for (int i = 0; i < chain.size(); i++) {
                BookmarkItem previous = chain.get(i);
                BookmarkItem item = current.get(i);
                if (previous.recipeId != item.recipeId || previous.type != item.type || previous.itemStack != item.itemStack
                        || previous.permutations != item.permutations || previous.multiplier != item.multiplier
                        || previous.factor != item.factor || previous.chance != item.chance) {
                    return false;
                }
            }
            return true;
        }
    }
}
