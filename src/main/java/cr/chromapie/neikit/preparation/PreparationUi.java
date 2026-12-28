package cr.chromapie.neikit.preparation;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.IntConsumer;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.I18n;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraftforge.fluids.FluidStack;

import org.lwjgl.input.Mouse;

import com.cleanroommc.modularui.api.IGuiHolder;
import com.cleanroommc.modularui.api.IMuiScreen;
import com.cleanroommc.modularui.api.UpOrDown;
import com.cleanroommc.modularui.api.drawable.IKey;
import com.cleanroommc.modularui.api.widget.Interactable;
import com.cleanroommc.modularui.drawable.GuiDraw;
import com.cleanroommc.modularui.factory.GuiData;
import com.cleanroommc.modularui.factory.SimpleGuiFactory;
import com.cleanroommc.modularui.screen.ModularContainer;
import com.cleanroommc.modularui.screen.ModularPanel;
import com.cleanroommc.modularui.screen.ModularScreen;
import com.cleanroommc.modularui.screen.RichTooltip;
import com.cleanroommc.modularui.screen.UISettings;
import com.cleanroommc.modularui.screen.viewport.ModularGuiContext;
import com.cleanroommc.modularui.theme.WidgetThemeEntry;
import com.cleanroommc.modularui.utils.Alignment;
import com.cleanroommc.modularui.utils.item.InvWrapper;
import com.cleanroommc.modularui.value.StringValue;
import com.cleanroommc.modularui.value.sync.InteractionSyncHandler;
import com.cleanroommc.modularui.value.sync.PanelSyncManager;
import com.cleanroommc.modularui.widget.ParentWidget;
import com.cleanroommc.modularui.widgets.ButtonWidget;
import com.cleanroommc.modularui.widgets.SlotGroupWidget;
import com.cleanroommc.modularui.widgets.menu.DropdownWidget;
import com.cleanroommc.modularui.widgets.menu.Menu;
import com.cleanroommc.modularui.widgets.slot.ItemSlot;
import com.cleanroommc.modularui.widgets.slot.ModularSlot;
import codechicken.nei.NEIClientConfig;
import codechicken.nei.bookmark.BookmarkItem;
import codechicken.nei.recipe.Recipe.RecipeId;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import cr.chromapie.neikit.RecipeMachines;

final class PreparationUi implements IGuiHolder<GuiData> {
    private static final String KEY = "neikit.preparation.";
    private static final int PREVIOUS_PAGE_X = 109;
    private static final int NEXT_PAGE_X = 160;
    private static final int PAGE_BUTTON_WIDTH = 14;
    static final int GRID_X = 179;
    static final int GRID_Y = 110;
    static final SimpleGuiFactory FACTORY = new SimpleGuiFactory("neikit.preparation", new PreparationUi()) {
        @Override
        @SideOnly(Side.CLIENT)
        public IMuiScreen createScreenWrapper(ModularContainer container, ModularScreen screen) {
            return new PreparationScreen(container, screen);
        }
    };

    @Override
    @SideOnly(Side.CLIENT)
    public ModularScreen createScreen(GuiData data, ModularPanel panel) {
        return new ModularScreen("neikit", panel);
    }

    @Override
    public ModularPanel buildUI(GuiData data, PanelSyncManager sync, UISettings settings) {
        EntityPlayer player = data.getPlayer();
        PreparationStock stock = data.isClient() ? new PreparationStock() : PreparationStock.of(player);
        PreparationContainer container = new PreparationContainer(player, stock);
        settings.customContainer(() -> container);

        ModularPanel panel = ModularPanel.defaultPanel("preparation", 241, 231);
        PackedGrid storage = new PackedGrid(container).pos(7, 22).size(162, 108);
        int pageLabelX = PREVIOUS_PAGE_X + PAGE_BUTTON_WIDTH;
        panel.child(label(KEY + "title", 7, 6))
                .child(IKey.dynamic(storage::pageLabel).asWidget().textAlign(Alignment.Center).pos(pageLabelX, 5)
                        .size(NEXT_PAGE_X - pageLabelX, 13))
                .child(pageButton("‹", PREVIOUS_PAGE_X, -1, storage))
                .child(pageButton("›", NEXT_PAGE_X, 1, storage))
                .child(storage)
                .child(label("container.inventory", 7, 136))
                .child(SlotGroupWidget.playerInventory(false).pos(7, 148))
                .child(label(KEY + "chests", 179, 8))
                .child(new ItemSlot().slot(expansionSlot(stock)).pos(197, 22)
                        .tooltip(tooltip -> tooltip.addLine(IKey.lang(KEY + "chests.tooltip"))))
                .child(IKey.dynamic(() -> stock.used() + "/" + stock.capacity()).asWidget().pos(179, 44).size(54, 11))
                .child(transferButton(data, container, storage))
                .child(label(KEY + "workbench", 179, 95))
                .child(new ItemSlot().slot(container.resultSlot).pos(197, 179));
        InvWrapper matrix = new InvWrapper(container.matrix);
        for (int i = 0; i < 9; i++) {
            panel.child(new ItemSlot().slot(matrix, i).pos(GRID_X + i % 3 * 18, GRID_Y + i / 3 * 18));
        }
        if (data.isClient()) MachineFilter.attach(panel, storage);
        return panel;
    }

    private static com.cleanroommc.modularui.widgets.TextWidget<?> label(String key, int x, int y) {
        return IKey.lang(key).color(0x404040).asWidget().pos(x, y);
    }

    private static ModularSlot expansionSlot(PreparationStock stock) {
        return new ModularSlot(new InvWrapper(stock.expansion), 0) {
            @Override
            public boolean canTakeStack(EntityPlayer player) {
                return stock.used() == 0 && super.canTakeStack(player);
            }
        }.filter(PreparationStock::isChest).canDragInto(false);
    }

    private static ButtonWidget<?> pageButton(String icon, int x, int direction, PackedGrid storage) {
        return new ButtonWidget<>().name(direction > 0 ? "next_page" : "previous_page")
                .pos(x, 5).size(PAGE_BUTTON_WIDTH, 13).overlay(IKey.str(icon))
                .onMousePressed(button -> button == 0 && storage.movePage(direction));
    }

    @SideOnly(Side.CLIENT)
    private static final class MachineFilter extends DropdownWidget<String, MachineFilter> {
        private final PackedGrid storage;
        private List<String> menuOptions;

        static void attach(ModularPanel panel, PackedGrid storage) {
            panel.child(new MachineFilter(storage));
        }

        private MachineFilter(PackedGrid storage) {
            super("machine_filter", String.class);
            this.storage = storage;
            pos(79, 132).size(90, 15);
            directionUp();
            maxVerticalMenuSize(108);
            value(new StringValue.Dynamic(() -> storage.machine, storage::selectMachine));
            optionToWidget((id, selected) -> {
                if (selected) {
                    return IKey.dynamic(storage::filterCaption).asWidget().textAlign(Alignment.Center).size(90, 15);
                }
                String label = PackedGrid.machineLabel(id);
                String caption = Minecraft.getMinecraft().fontRenderer.trimStringToWidth(label, 124);
                return IKey.dynamic(() -> Objects.equals(id, storage.machine) ? "> " + caption : caption)
                        .asWidget().textAlign(Alignment.Center).widthRel(1).height(18)
                        .tooltip(tip -> tip.addLine(IKey.str(label)));
            });
            tooltipDynamic(tip -> tip.addLine(IKey.str(PackedGrid.machineLabel(storage.machine)))
                    .addLine(IKey.lang(KEY + "filter.tooltip")));
            tooltip().setAutoUpdate(true);
        }

        @Override
        public void openMenu(boolean soft) {
            if (storage.machines.size() == 1) {
                PreparationClient.notice("select_tree");
                return;
            }
            if (menuOptions != storage.machines) deleteMenu();
            super.openMenu(soft);
        }

        @Override
        protected Menu<?> createMenu() {
            clearOptions();
            menuOptions = storage.machines;
            options(menuOptions);
            return super.createMenu().width(148);
        }
    }

    private static ButtonWidget<?> transferButton(GuiData data, PreparationContainer container, PackedGrid storage) {
        EntityPlayer player = data.getPlayer();
        ButtonWidget<?> button = new ButtonWidget<>().name("transfer").pos(179, 61).size(54, 16);
        if (data.isClient()) TransferLabels.configure(button, container, storage);
        return button.syncHandler(new InteractionSyncHandler().setOnMousePressed(mouse -> {
            Transfer action = Transfer.of(mouse.shift, mouse.ctrl);
            if (!mouse.isClient() && mouse.mouseButton == 0 && mouse.shift
                    && player.openContainer == container && player.isEntityAlive()
                    && container.canInteractWith(player) && container.isPlayerNotUsingContainer(player)) {
                container.stock.transferToPlayer(player, action == Transfer.EMPTY);
                container.detectAndSendChanges();
                container.stock.sync((EntityPlayerMP) player);
            }
        }));
    }

    private enum Transfer {
        TAKE("transfer", 0), BATCH("batch", 0), FILL("fill", 0xFFFFD45C), EMPTY("empty", 0xFFFF6666);

        final String translation;
        final int color;

        Transfer(String translation, int color) {
            this.translation = KEY + translation;
            this.color = color;
        }

        static Transfer of(boolean shift, boolean control) {
            if (!shift) return control ? BATCH : TAKE;
            return control ? EMPTY : FILL;
        }
    }

    @SideOnly(Side.CLIENT)
    private static final class TransferLabels {
        static void configure(ButtonWidget<?> button, PreparationContainer container, PackedGrid storage) {
            Transfer[] actions = Transfer.values();
            IKey[] labels = new IKey[actions.length];
            IKey[] tooltips = new IKey[actions.length];
            for (Transfer action : actions) {
                IKey label = IKey.lang(action.translation);
                labels[action.ordinal()] = action.color == 0 ? label : label.color(action.color);
                tooltips[action.ordinal()] = IKey.lang(action.translation + ".tooltip");
            }
            button.overlay((context, x, y, width, height, theme) ->
                    labels[mode().ordinal()].draw(context, x, y, width, height, theme));
            button.tooltipDynamic(tooltip -> {
                Transfer action = mode();
                tooltip.addLine(tooltips[action.ordinal()]);
                if (action == Transfer.TAKE && PreparationClient.supportsBatches()) {
                    tooltip.addLine(tooltips[Transfer.BATCH.ordinal()]);
                } else if (action == Transfer.TAKE && Interactable.hasControlDown()) {
                    tooltip.addLine(IKey.lang(KEY + "batch_fallback"));
                }
            });
            button.tooltip().setAutoUpdate(true);
            button.onMousePressed(mouse -> {
                if (mouse != 0 || Interactable.hasShiftDown()) return false;
                if (storage.machines.size() == 1) PreparationClient.notice("select_tree");
                else PreparationClient.takeCraftable(container, mode() == Transfer.BATCH);
                return true;
            });
        }

        private static Transfer mode() {
            Transfer action = Transfer.of(Interactable.hasShiftDown(), Interactable.hasControlDown());
            return action == Transfer.BATCH && !PreparationClient.supportsBatches() ? Transfer.TAKE : action;
        }
    }

    static final class TintedSlot extends ItemSlot {
        private final PackedGrid grid;
        private final int cell;
        @SideOnly(Side.CLIENT)
        private PreparationMaterialTooltip materialTooltip;

        TintedSlot(PackedGrid grid, int cell) {
            this.grid = grid;
            this.cell = cell;
        }

        @Override
        @SideOnly(Side.CLIENT)
        public boolean onMouseScroll(UpOrDown direction, int amount) {
            if (!NEIClientConfig.isEnabled() || !NEIClientConfig.isMouseScrollTransferEnabled()) return false;
            boolean take = direction.isUp() != NEIClientConfig.shouldInvertMouseScrollTransfer();
            return PreparationClient.scrollStock(getScreen().getScreenWrapper().getGuiScreen(), getSlot(), take ? 1 : 0);
        }

        @Override
        @SideOnly(Side.CLIENT)
        public void draw(ModularGuiContext context, WidgetThemeEntry<?> theme) {
            PreparationLayout.Cell material = grid.material(cell);
            PreparationReadiness.Step step = step(material);
            int color = step == null ? 0 : step.color(material.variant);
            if (color != 0) GuiDraw.drawRect(1, 1, 16, 16, color);
            super.draw(context, theme);
            if (step != null) {
                PreparationLayout.Cell previous = cell == 0 ? null : grid.material(cell - 1);
                if (previous == null || !material.recipe.equals(previous.recipe)) {
                    GuiDraw.drawRect(0, 1, 1, 16, 0xFFDFD6E8);
                }
                PreparationIcons.drawBadge(step.result);
            }
            if (material != null && material.fluid != null) {
                Minecraft mc = Minecraft.getMinecraft();
                int volume = material.fluid.amount;
                String amount = volume < 1000 ? Integer.toString(volume) : volume / 1000 + "k";
                mc.fontRenderer.drawStringWithShadow(amount, 17 - mc.fontRenderer.getStringWidth(amount), 9, 0xE8FFFF);
            }
        }

        @SideOnly(Side.CLIENT)
        private PreparationReadiness.Step step(PreparationLayout.Cell material) {
            if (material == null || material.recipe == null || getSlot().getStack() == null) return null;
            return PreparationClient.step(material.recipe, grid.machine);
        }

        @Override
        @SideOnly(Side.CLIENT)
        public RichTooltip getItemTooltip() {
            PreparationMaterialTooltip tooltip = materialTooltip();
            return tooltip == null ? super.getItemTooltip() : tooltip;
        }

        @SideOnly(Side.CLIENT)
        PreparationMaterialTooltip materialTooltip() {
            PreparationLayout.Cell material = grid.material(cell);
            PreparationReadiness.Step step = step(material);
            if (step == null && (material == null || material.fluid == null || getSlot().getStack() == null)) return null;
            if (materialTooltip == null) materialTooltip = new PreparationMaterialTooltip(this);
            materialTooltip.material(step, material);
            return materialTooltip;
        }
    }

    static final class PackedGrid extends ParentWidget<PackedGrid> {
        private final PreparationContainer container;
        private final PreparationStock stock;
        private final ItemSlot[] slots = new ItemSlot[PreparationStock.PAGE_SIZE];
        private final boolean[] pending = new boolean[PreparationStock.SIZE];
        private List<PreparationLayout.Cell[]> pages = Collections.emptyList();
        private List<BookmarkItem> ingredients;
        private PreparationLayout.Cell[] visiblePage;
        private Map<Integer, Map<RecipeId, Long>> fluidUses;
        private long revision = -1;
        private int page;
        String machine;
        private List<String> machines = Collections.singletonList(null);

        @SideOnly(Side.CLIENT)
        private String filterCaption() {
            String label = machine == null ? I18n.format(KEY + "filter") : machineLabel(machine);
            return Minecraft.getMinecraft().fontRenderer.trimStringToWidth(label, 76) + " ▼";
        }

        @SideOnly(Side.CLIENT)
        private static String machineLabel(String id) {
            return id == null ? I18n.format(KEY + "all") : RecipeMachines.title(id);
        }

        @SideOnly(Side.CLIENT)
        private void selectMachine(String id) {
            if (!machines.contains(id)) return;
            machine = id;
            revision = -1;
            page = 0;
        }

        PackedGrid(PreparationContainer container) {
            this.container = container;
            stock = container.stock;
            for (int i = 0; i < slots.length; i++) {
                ModularSlot slot = new ModularSlot(container.stagedInventory, i).canPut(false).canDragInto(false);
                slot.setEnabled(false);
                slots[i] = new TintedSlot(this, i).slot(slot)
                        .pos(i % PreparationLayout.COLUMNS * 18, i / PreparationLayout.COLUMNS * 18);
                slots[i].setEnabled(false);
                child(slots[i]);
            }
        }

        String pageLabel() {
            return (page + 1) + "/" + Math.max(1, pages.size());
        }

        @SideOnly(Side.CLIENT)
        boolean movePage(int direction) {
            int next = page + direction;
            if (next < 0 || next >= pages.size()) return false;
            page = next;
            showPage(pages.get(page));
            return true;
        }

        @Override
        @SideOnly(Side.CLIENT)
        public void onUpdate() {
            super.onUpdate();
            PreparationScreen screen = (PreparationScreen) getScreen().getScreenWrapper().getGuiScreen();
            screen.storage = this;
            List<BookmarkItem> activeIngredients = PreparationClient.recipeIngredients(stock);
            // Keep the same physical slots under the pointer throughout a click or shift-drag.
            boolean canRepack = !Mouse.isButtonDown(0) && !Mouse.isButtonDown(1);
            if (pages.isEmpty() || canRepack) {
                List<BookmarkItem> previousIngredients = ingredients;
                if (activeIngredients != ingredients) {
                    LinkedHashSet<String> names = new LinkedHashSet<>();
                    names.add(null);
                    for (BookmarkItem input : activeIngredients) {
                        if (input.recipeId != null) names.add(input.recipeId.getHandlerName());
                    }
                    machines = new ArrayList<>(names);
                    if (!machines.contains(machine)) selectMachine(null);
                }
                ingredients = activeIngredients;
                Map<Integer, Map<RecipeId, Long>> activeFluids = PreparationClient.fluidUses(machine);
                if (pages.isEmpty() || revision != stock.revision || activeIngredients != previousIngredients
                        || fluidUses != activeFluids) {
                    fluidUses = activeFluids;
                    revision = stock.revision;
                    pages = PreparationLayout.build(stock.slots(), stock.fluids(), stock.capacity(), ingredients,
                            PreparationClient.takenIngredients(), fluidUses, machine);
                    page = Math.min(page, pages.size() - 1);
                }
            }
            showPage(pages.get(page));
        }

        @SideOnly(Side.CLIENT)
        private void showPage(PreparationLayout.Cell[] next) {
            visiblePage = next;
            for (int i = 0; i < slots.length; i++) {
                PreparationLayout.Cell cell = next[i];
                slots[i].setEnabled(cell != null);
                ItemStack source = cell == null ? null : source(cell);
                ItemStack previous = container.stagedView.getStackInSlot(i);
                int amount = source == null ? 0 : Math.min(cell.amount, source.stackSize);
                if (amount == 0) {
                    if (previous != null) container.stagedView.setInventorySlotContents(i, null);
                } else if (!StockMoves.sameItem(previous, source) || previous.stackSize != amount) {
                    container.stagedView.setInventorySlotContents(i, StockMoves.copyWithCount(source, amount));
                }
            }
        }

        PreparationLayout.Cell material(int cell) {
            return visiblePage == null ? null : visiblePage[cell];
        }

        ItemStack source(PreparationLayout.Cell cell) {
            if (cell.fluid != null) return stock.fluidAmount(cell.fluid) > 0 ? cell.stack : null;
            if (cell.source < 0) return null;
            ItemStack current = stock.items.getStackInSlot(cell.source);
            return StockMoves.sameItem(cell.stack, current) ? current : null;
        }

        @SideOnly(Side.CLIENT)
        void take(int index, int mode, int button, int limit) {
            if (mode < 0 || mode == 3 || mode > 4 || !PreparationClient.available()) return;
            PreparationLayout.Cell cell = material(index);
            if (cell != null && cell.fluid != null) {
                boolean deposit = mode == 1 && button == 0 && container.getPlayer().inventory.getItemStack() == null;
                if (deposit || mode == 0 && container.getPlayer().inventory.getItemStack() != null) {
                    PreparationClient.takeFluid(container.windowId, cell.fluid, deposit);
                }
                return;
            }
            ItemStack stack = cell == null ? null : source(cell);
            if (stack == null || cell.amount == 0) return;
            int amount = Math.min(limit, Math.min(stack.stackSize, cell.amount));
            List<BookmarkItem> recipeDefinition = ingredients;
            request(cell.source, stack, amount, mode, button, count -> credit(recipeDefinition, cell, count));
        }

        @SideOnly(Side.CLIENT)
        void collect(ItemStack held) {
            if (held == null || visiblePage == null || !PreparationClient.available()) return;
            int room = StockMoves.limit(held) - held.stackSize;
            if (room <= 0) return;
            Map<Integer, List<PreparationLayout.Cell>> bySource = new LinkedHashMap<>();
            for (PreparationLayout.Cell cell : visiblePage) {
                if (cell != null && cell.fluid == null && cell.amount > 0 && StockMoves.sameItem(held, source(cell))) {
                    bySource.computeIfAbsent(cell.source, key -> new ArrayList<>()).add(cell);
                }
            }
            List<BookmarkItem> recipeDefinition = ingredients;
            for (List<PreparationLayout.Cell> cells : bySource.values()) {
                PreparationLayout.Cell first = cells.get(0);
                ItemStack stack = source(first);
                int displayed = cells.stream().mapToInt(cell -> cell.amount).sum();
                int amount = Math.min(room, Math.min(displayed, stack.stackSize));
                if (request(first.source, stack, amount, 6, 0, count -> {
                    for (PreparationLayout.Cell cell : cells) {
                        int used = Math.min(cell.amount, count);
                        credit(recipeDefinition, cell, used);
                        count -= used;
                        if (count == 0) break;
                    }
                })) {
                    room -= amount;
                    if (room == 0) break;
                }
            }
        }

        @SideOnly(Side.CLIENT)
        private boolean request(int source, ItemStack stack, int amount, int mode, int button, IntConsumer complete) {
            if (pending[source]) return false;
            pending[source] = PreparationClient.takeStock(container.windowId, source, stack, amount, mode, button,
                    count -> {
                        pending[source] = false;
                        if (count > 0) complete.accept(count);
                    });
            return pending[source];
        }

        @SideOnly(Side.CLIENT)
        private void credit(List<BookmarkItem> recipeDefinition, PreparationLayout.Cell cell, int count) {
            if (count <= 0) return;
            PreparationLayout.taken(pages, cell, count);
            if (cell.fluidUse == 0 || cell.stack.getMaxStackSize() > 1) {
                PreparationClient.noteTaken(recipeDefinition, cell.recipe, cell.stack, count);
            }
        }
    }
}
