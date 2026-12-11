package cr.chromapie.neikit.preparation;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;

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
import com.cleanroommc.modularui.screen.UISettings;
import com.cleanroommc.modularui.screen.viewport.ModularGuiContext;
import com.cleanroommc.modularui.theme.WidgetThemeEntry;
import com.cleanroommc.modularui.utils.Alignment;
import com.cleanroommc.modularui.utils.item.InvWrapper;
import com.cleanroommc.modularui.value.sync.InteractionSyncHandler;
import com.cleanroommc.modularui.value.sync.PanelSyncManager;
import com.cleanroommc.modularui.widget.ParentWidget;
import com.cleanroommc.modularui.widgets.ButtonWidget;
import com.cleanroommc.modularui.widgets.SlotGroupWidget;
import com.cleanroommc.modularui.widgets.slot.ItemSlot;
import com.cleanroommc.modularui.widgets.slot.ModularSlot;
import codechicken.nei.NEIClientConfig;
import codechicken.nei.bookmark.BookmarkItem;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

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

        ModularPanel panel = ModularPanel.defaultPanel("preparation", 241, 227);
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
                .child(transferButton(data, container))
                .child(label(KEY + "workbench", 179, 95))
                .child(new ItemSlot().slot(container.resultSlot).pos(197, 179));
        InvWrapper matrix = new InvWrapper(container.matrix);
        for (int i = 0; i < 9; i++) {
            panel.child(new ItemSlot().slot(matrix, i).pos(GRID_X + i % 3 * 18, GRID_Y + i / 3 * 18));
        }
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

    private static ButtonWidget<?> transferButton(GuiData data, PreparationContainer container) {
        EntityPlayer player = data.getPlayer();
        ButtonWidget<?> button = new ButtonWidget<>().name("transfer").pos(179, 61).size(54, 16);
        if (data.isClient()) TransferLabels.configure(button, container);
        return button.syncHandler(new InteractionSyncHandler().setOnMousePressed(mouse -> {
            Transfer action = Transfer.of(mouse.shift, mouse.ctrl);
            if (!mouse.isClient() && mouse.mouseButton == 0 && action != Transfer.TAKE
                    && player.openContainer == container && player.isEntityAlive()
                    && container.canInteractWith(player) && container.isPlayerNotUsingContainer(player)) {
                container.stock.transferToPlayer(player, action == Transfer.EMPTY);
                container.detectAndSendChanges();
                container.stock.sync((EntityPlayerMP) player);
            }
        }));
    }

    private enum Transfer {
        TAKE("transfer", 0), FILL("fill", 0xFFFFD45C), EMPTY("empty", 0xFFFF6666);

        final String translation;
        final int color;

        Transfer(String translation, int color) {
            this.translation = KEY + translation;
            this.color = color;
        }

        static Transfer of(boolean shift, boolean control) {
            if (!shift) return TAKE;
            return control ? EMPTY : FILL;
        }
    }

    @SideOnly(Side.CLIENT)
    private static final class TransferLabels {
        static void configure(ButtonWidget<?> button, PreparationContainer container) {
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
            button.tooltipDynamic(tooltip -> tooltip.addLine(tooltips[mode().ordinal()]));
            button.tooltip().setAutoUpdate(true);
            button.onMousePressed(mouse -> {
                if (mouse != 0 || mode() != Transfer.TAKE) return false;
                PreparationClient.takeCraftable(container);
                return true;
            });
        }

        private static Transfer mode() {
            return Transfer.of(Interactable.hasShiftDown(), Interactable.hasControlDown());
        }
    }

    private static final class TintedSlot extends ItemSlot {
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
            int color = PreparationClient.readinessColor(getSlot().getStack());
            if (color != 0) GuiDraw.drawRect(1, 1, 16, 16, color);
            super.draw(context, theme);
        }
    }

    private static final class PackedGrid extends ParentWidget<PackedGrid> {
        private final PreparationStock stock;
        private final ItemSlot[] slots = new ItemSlot[PreparationStock.SIZE];
        private final int[] previousCells = new int[PreparationStock.SIZE];
        private final int[] cells = new int[PreparationStock.SIZE];
        private List<PreparationLayout.Page> pages = Collections.emptyList();
        private List<BookmarkItem> ingredients;
        private PreparationLayout.Page visiblePage;
        private long revision = -1;
        private int page;

        PackedGrid(PreparationContainer container) {
            stock = container.stock;
            Arrays.fill(previousCells, -1);
            for (int i = 0; i < slots.length; i++) {
                ModularSlot slot = new ModularSlot(container.stagedInventory, i).canPut(false).canDragInto(false);
                slot.setEnabled(false);
                slots[i] = new TintedSlot().slot(slot).pos(0, 0);
                slots[i].setEnabled(false);
                child(slots[i]);
            }
        }

        String pageLabel() {
            return (page + 1) + "/" + Math.max(1, pages.size());
        }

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
            List<BookmarkItem> activeIngredients = PreparationClient.recipeIngredients(stock);
            // Keep the same physical slots under the pointer throughout a click or shift-drag.
            boolean canRepack = !Mouse.isButtonDown(0) && !Mouse.isButtonDown(1);
            if (pages.isEmpty() || canRepack && (revision != stock.revision || activeIngredients != ingredients)) {
                ingredients = activeIngredients;
                revision = stock.revision;
                pages = PreparationLayout.build(stock.slots(), stock.capacity(), ingredients);
                page = Math.min(page, pages.size() - 1);
            }
            showPage(pages.get(page));
        }

        private void showPage(PreparationLayout.Page next) {
            if (visiblePage == next) return;
            visiblePage = next;
            Arrays.fill(cells, -1);
            for (int cell = 0; cell < next.slots.length; cell++) {
                int slot = next.slots[cell];
                if (slot >= 0) cells[slot] = cell;
            }
            for (int i = 0; i < slots.length; i++) {
                int cell = cells[i];
                int oldCell = previousCells[i];
                if (cell == oldCell) continue;
                ItemSlot slot = slots[i];
                if (cell >= 0) slot.pos(cell % PreparationLayout.COLUMNS * 18, cell / PreparationLayout.COLUMNS * 18);
                if ((cell >= 0) != (oldCell >= 0)) {
                    slot.setEnabled(cell >= 0);
                    slot.getSyncHandler().setEnabled(cell >= 0, true);
                }
                previousCells[i] = cell;
            }
        }

        @Override
        @SideOnly(Side.CLIENT)
        public void draw(ModularGuiContext context, WidgetThemeEntry<?> theme) {
            super.draw(context, theme);
            if (visiblePage == null) return;
            PreparationRecipeBadge.draw(visiblePage.recipes);
        }
    }
}
