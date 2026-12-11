package cr.chromapie.neikit.preparation;

import java.util.Arrays;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;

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
import com.cleanroommc.modularui.utils.item.InvWrapper;
import com.cleanroommc.modularui.value.sync.InteractionSyncHandler;
import com.cleanroommc.modularui.value.sync.PanelSyncManager;
import com.cleanroommc.modularui.widget.ParentWidget;
import com.cleanroommc.modularui.widgets.ButtonWidget;
import com.cleanroommc.modularui.widgets.PagedWidget;
import com.cleanroommc.modularui.widgets.SlotGroupWidget;
import com.cleanroommc.modularui.widgets.slot.ItemSlot;
import com.cleanroommc.modularui.widgets.slot.ModularSlot;
import codechicken.nei.NEIClientConfig;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

final class PreparationUi implements IGuiHolder<GuiData> {
    private static final String KEY = "neikit.preparation.";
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
        int pageWidth = 34;
        PagedWidget<?> page = new PagedWidget<>().pos(124, 6).size(pageWidth, 12);
        for (int i = 0; i < PreparationStock.PAGES; i++) {
            int number = i + 1;
            page.addPage(IKey.dynamic(() -> number + "/" + pageCount(stock)).asWidget().size(pageWidth, 12));
        }
        PackedGrid storage = new PackedGrid(container, page).pos(7, 22).size(162, 108);
        panel.child(label(KEY + "title", 7, 6))
                .child(page)
                .child(pageButton("‹", 109, -1, page, stock))
                .child(pageButton("›", 160, 1, page, stock))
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

    private static int pageCount(PreparationStock stock) {
        return Math.max(1, (stock.capacity() + PreparationStock.PAGE_SIZE - 1) / PreparationStock.PAGE_SIZE);
    }

    private static ButtonWidget<?> pageButton(String icon, int x, int direction, PagedWidget<?> page,
            PreparationStock stock) {
        return new ButtonWidget<>().name(direction > 0 ? "next_page" : "previous_page").pos(x, 5).size(14, 13)
                .overlay(IKey.str(icon)).onMousePressed(button -> {
            int next = page.getCurrentPageIndex() + direction;
            if (button != 0 || next < 0 || next >= pageCount(stock)) return false;
            page.setPage(next);
            return true;
        });
    }

    private static ButtonWidget<?> transferButton(GuiData data, PreparationContainer container) {
        EntityPlayer player = data.getPlayer();
        ButtonWidget<?> button = new ButtonWidget<>().name("transfer").pos(179, 61).size(54, 16);
        if (data.isClient()) configureTransferLabels(button);
        return button.syncHandler(new InteractionSyncHandler().setOnMousePressed(mouse -> {
            if (!mouse.isClient() && mouse.mouseButton == 0 && player.openContainer == container) {
                container.stock.transferToPlayer(player, mouse.shift);
                container.detectAndSendChanges();
            }
        }));
    }

    @SideOnly(Side.CLIENT)
    private static void configureTransferLabels(ButtonWidget<?> button) {
        IKey transfer = IKey.lang(KEY + "transfer");
        IKey empty = IKey.lang(KEY + "empty").color(0xFFD85C5C);
        button.overlay(IKey.dynamicKey(() -> button.isHovering() && Interactable.hasShiftDown() ? empty : transfer));
        button.tooltipDynamic(tooltip -> tooltip.addLine(IKey.lang(KEY
                + (Interactable.hasShiftDown() ? "empty.tooltip" : "transfer.tooltip"))));
        button.tooltip().setAutoUpdate(true);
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
        private final PagedWidget<?> page;
        private final ItemSlot[] slots = new ItemSlot[PreparationStock.SIZE];
        private final int[] previousCells = new int[PreparationStock.SIZE];
        private final int[] cells = new int[PreparationStock.SIZE];
        private long revision = -1;
        private int previousPage = -1;

        PackedGrid(PreparationContainer container, PagedWidget<?> page) {
            stock = container.stock;
            this.page = page;
            Arrays.fill(previousCells, -1);
            for (int i = 0; i < slots.length; i++) {
                ModularSlot slot = new ModularSlot(container.stagedInventory, i).canPut(false).canDragInto(false);
                slot.setEnabled(false);
                slots[i] = new TintedSlot().slot(slot).pos(0, 0);
                slots[i].setEnabled(false);
                child(slots[i]);
            }
        }

        @Override
        @SideOnly(Side.CLIENT)
        public void onUpdate() {
            super.onUpdate();
            int current = Math.min(page.getCurrentPageIndex(), pageCount(stock) - 1);
            if (current != page.getCurrentPageIndex()) page.setPage(current);
            if (revision == stock.revision && previousPage == current) return;
            revision = stock.revision;
            previousPage = current;
            Arrays.fill(cells, -1);
            int start = current * PreparationStock.PAGE_SIZE;
            int end = Math.min(start + PreparationStock.PAGE_SIZE, stock.capacity());
            int position = 0;
            for (int i = 0; i < slots.length; i++) {
                ItemStack stack = stock.items.getStackInSlot(i);
                if (stack != null) map(i, position++, start, end);
            }
            for (int i = 0; i < slots.length && position < end; i++) {
                if (stock.items.getStackInSlot(i) == null) map(i, position++, start, end);
            }
            for (int i = 0; i < slots.length; i++) {
                int cell = cells[i];
                int oldCell = previousCells[i];
                if (cell == oldCell) continue;
                ItemSlot slot = slots[i];
                if (cell >= 0) slot.pos(cell % 9 * 18, cell / 9 * 18);
                if ((cell >= 0) != (oldCell >= 0)) {
                    slot.setEnabled(cell >= 0);
                    slot.getSyncHandler().setEnabled(cell >= 0, true);
                }
                previousCells[i] = cell;
            }
        }

        private void map(int index, int position, int start, int end) {
            if (position >= start && position < end) cells[index] = position - start;
        }
    }
}
