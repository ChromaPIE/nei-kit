package cr.chromapie.neikit.preparation;

import java.util.Collections;
import java.util.List;
import java.util.function.BooleanSupplier;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.resources.I18n;
import net.minecraft.util.EnumChatFormatting;

import org.lwjgl.input.Keyboard;

import com.cleanroommc.modularui.api.IPanelHandler;
import com.cleanroommc.modularui.api.IThemeApi;
import com.cleanroommc.modularui.api.drawable.IDrawable;
import com.cleanroommc.modularui.api.drawable.IKey;
import com.cleanroommc.modularui.drawable.BufferBuilder;
import com.cleanroommc.modularui.drawable.GuiDraw;
import com.cleanroommc.modularui.drawable.GuiTextures;
import com.cleanroommc.modularui.screen.ModularPanel;
import com.cleanroommc.modularui.theme.WidgetTheme;
import com.cleanroommc.modularui.theme.WidgetThemeEntry;
import com.cleanroommc.modularui.utils.Alignment;
import com.cleanroommc.modularui.utils.Platform;
import com.cleanroommc.modularui.widget.Widget;
import com.cleanroommc.modularui.widgets.ButtonWidget;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import cr.chromapie.neikit.MeContinuation;

@SideOnly(Side.CLIENT)
final class PreparationMeUi {
    private static final String PREPARATION = "neikit.preparation.";
    private static final String KEY = PREPARATION + "me.";
    private static final int LAMP_SIZE = 20;
    private static final int PANEL_WIDTH = 212;
    private static final int INSET = 8;
    private static final int CONTENT_WIDTH = PANEL_WIDTH - 2 * INSET;
    private static final int HEADER_TEXT_X = 34;
    private static final int HEADER_BUTTON_SIZE = 10;
    private static final int HEADER_BUTTON_MARGIN = 4;
    private static final int HEADER_BUTTON_GAP = 3;
    private static final int DEPOSIT_RIGHT = HEADER_BUTTON_MARGIN + HEADER_BUTTON_SIZE + HEADER_BUTTON_GAP;
    private static final int DEPOSIT_X = PANEL_WIDTH - DEPOSIT_RIGHT - HEADER_BUTTON_SIZE;
    private static final int LIST_TITLE_Y = 35;
    private static final int LIST_Y = 50;
    private static final int PAGE_SIZE = 4;
    private static final int ROW_HEIGHT = 15;
    private static final int LIST_HEIGHT = PAGE_SIZE * ROW_HEIGHT + 2;
    private static final int ROW_WIDTH = CONTENT_WIDTH - 12;
    private static final int ACTION_Y = 141;
    private static final int TEXT = 0xFF404040;
    private static final int SECONDARY_TEXT = 0xFF484848;

    private PreparationMeUi() {}

    static void attach(ModularPanel parent) {
        parent.child(new StatusButton(parent));
    }

    private static final class StatusButton extends ButtonWidget<StatusButton> {
        private Badge state = Badge.UNBOUND;

        StatusButton(ModularPanel parent) {
            IPanelHandler details = IPanelHandler.simple(parent, (panel, player) -> new Details(), true);
            name("me_status").pos(239, 5).size(LAMP_SIZE, LAMP_SIZE).invisible().excludeAreaInRecipeViewer()
                    .overlay((context, x, y, w, h, theme) -> state.lamp.draw(x, y, isHovering(), details.isPanelOpen()))
                    .onMousePressed(mouse -> {
                        if (mouse != 0 || !PreparationClient.supportsMe()) return false;
                        details.togglePanel();
                        return true;
                    })
                    .tooltipDynamic(tip -> {
                        tip.addLine(IKey.str("ME · " + state.caption()));
                        String network = PreparationClient.meNetwork();
                        if (!network.isEmpty()) tip.addLine(IKey.lang(KEY + "network", MeRefillNetwork.shortId(network)));
                        tip.addLine(IKey.lang(KEY + "open"));
                    });
            tooltip().setAutoUpdate(true);
            updateState();
        }

        @Override
        public void onUpdate() {
            super.onUpdate();
            updateState();
        }

        private void updateState() {
            boolean supported = PreparationClient.supportsMe();
            setEnabled(supported);
            if (supported) state = badge(status());
        }
    }

    private enum Lamp {
        IDLE(0xFFA7AEB3, ".....", ".....", ".###.", ".....", "....."),
        ONLINE(0xFF70E38C, "....#", "...#.", "#.#..", ".#...", "....."),
        CHECKING(0xFF80B8FF, ".....", ".....", "#.#.#", ".....", "....."),
        WAITING(0xFFFFD369, "#####", ".#.#.", "..#..", ".#.#.", "#####"),
        PAUSED(0xFFFFA063, ".....", ".#.#.", ".#.#.", ".#.#.", "....."),
        BLOCKED(0xFFFF786E, "..#..", "..#..", "..#..", ".....", "..#..");

        private final int color;
        private final String[] mark;

        Lamp(int color, String... mark) {
            this.color = color;
            this.mark = mark;
        }

        void draw(int x, int y, boolean hovered, boolean pressed) {
            Platform.setupDrawColor();
            Platform.startDrawing(Platform.DrawMode.QUADS, Platform.VertexFormat.POS_COLOR, buffer -> {
                int light = hovered ? 0xFFFFFFFF : 0xFFE8E8E8;
                int shade = 0xFF666666;
                GuiDraw.drawRectRaw(buffer, x + 1, y, x + 19, y + 20, 0xFF202020);
                GuiDraw.drawRectRaw(buffer, x, y + 1, x + 20, y + 19, 0xFF202020);
                GuiDraw.drawRectRaw(buffer, x + 1, y + 1, x + 19, y + 19, pressed ? light : shade);
                GuiDraw.drawRectRaw(buffer, x + 1, y + 1, x + 18, y + 18, pressed ? shade : light);
                GuiDraw.drawRectRaw(buffer, x + 2, y + 2, x + 18, y + 18, hovered ? 0xFFD9D9D9 : 0xFFC6C6C6);
                drawLens(buffer, x + (pressed ? 1 : 0), y + (pressed ? 1 : 0));
            });
            Platform.endDrawColor();
        }

        private void drawLens(BufferBuilder buffer, int x, int y) {
            disc(buffer, x + 3, y + 3, 14, 0xFF34373B);
            disc(buffer, x + 4, y + 4, 12, 0xFF171A1E);
            disc(buffer, x + 5, y + 5, 10, color);
            GuiDraw.drawRectRaw(buffer, x + 8, y + 6, x + 11, y + 7, 0xBFFFFFFF);
            for (int row = 0; row < mark.length; row++) {
                for (int column = 0; column < mark[row].length(); column++) {
                    if (mark[row].charAt(column) != '#') continue;
                    GuiDraw.drawRectRaw(buffer, x + 8 + column, y + 8 + row, x + 9 + column, y + 9 + row, 0xFF25292C);
                }
            }
        }

        private static void disc(BufferBuilder buffer, int x, int y, int size, int color) {
            GuiDraw.drawRectRaw(buffer, x + 3, y, x + size - 3, y + size, color);
            GuiDraw.drawRectRaw(buffer, x + 1, y + 1, x + size - 1, y + size - 1, color);
            GuiDraw.drawRectRaw(buffer, x, y + 3, x + size, y + size - 3, color);
        }
    }

    private enum Badge {
        UNBOUND("unbound", Lamp.IDLE), LINKED("linked", Lamp.ONLINE), CHECKING("checking", Lamp.CHECKING),
        WAITING("waiting", Lamp.WAITING), PAUSED("paused", Lamp.PAUSED),
        FULL("full", "clear_space"), PERMISSION("permission", "allow_extract"), POWER("power", "restore_power"),
        OFFLINE("offline", "restore_link"), TIMEOUT("timeout", "retry_hint"), ERROR("error", "");

        private final String key;
        private final Lamp lamp;
        private final String recovery;

        Badge(String key, Lamp lamp) {
            this(key, lamp, "");
        }

        Badge(String key, String recovery) {
            this(key, Lamp.BLOCKED, recovery);
        }

        Badge(String key, Lamp lamp, String recovery) {
            this.key = key;
            this.lamp = lamp;
            this.recovery = recovery;
        }

        String caption() {
            return I18n.format(KEY + "caption." + key);
        }
    }

    private static Badge badge(String status) {
        if (PreparationClient.meLinking()) return Badge.CHECKING;
        switch (status) {
            case "me_full": return Badge.FULL;
            case "me_permission": return Badge.PERMISSION;
            case "me_power": return Badge.POWER;
            case "me_timeout": return Badge.TIMEOUT;
            case "me_network":
            case "me_terminal":
            case "me_range": return Badge.OFFLINE;
            case "me_waiting":
            case "": break;
            default: return Badge.ERROR;
        }
        if (PreparationClient.meNetwork().isEmpty()) return Badge.UNBOUND;
        if (!MeContinuation.autoRefillEnabled()) return Badge.PAUSED;
        return status.equals("me_waiting") ? Badge.WAITING : Badge.LINKED;
    }

    private static String status() {
        String status = PreparationClient.meStatus();
        return status.isEmpty() && !PreparationClient.meNetwork().isEmpty() ? MeContinuation.status() : status;
    }

    private static String networkId() {
        String network = PreparationClient.meNetwork();
        return network.isEmpty() ? "" : "#" + MeRefillNetwork.shortId(network);
    }

    private static void drawDepositIcon(int x, int y, int color) {
        Platform.setupDrawColor();
        Platform.startDrawing(Platform.DrawMode.QUADS, Platform.VertexFormat.POS_COLOR, buffer -> {
            GuiDraw.drawRectRaw(buffer, x + 2, y, x + 4, y + 2, color);
            GuiDraw.drawRectRaw(buffer, x + 1, y + 2, x + 5, y + 3, color);
            GuiDraw.drawRectRaw(buffer, x + 2, y + 3, x + 4, y + 4, color);
            GuiDraw.drawRectRaw(buffer, x, y + 5, x + 1, y + 7, color);
            GuiDraw.drawRectRaw(buffer, x + 5, y + 5, x + 6, y + 7, color);
            GuiDraw.drawRectRaw(buffer, x, y + 7, x + 6, y + 8, color);
        });
        Platform.endDrawColor();
    }

    private static void drawMaterial(String label, int x, int y, int width, int height) {
        FontRenderer font = Minecraft.getMinecraft().fontRenderer;
        int split = Math.max(label.lastIndexOf(" × "), label.lastIndexOf(" · "));
        String amount = split < 0 ? "" : label.substring(split + 3);
        String name = split < 0 ? label : label.substring(0, split);
        int amountX = x + width - font.getStringWidth(amount);
        int nameWidth = amount.isEmpty() ? width : amountX - x - 6;
        if (font.getStringWidth(name) > nameWidth) {
            name = font.trimStringToWidth(name, nameWidth - font.getStringWidth("…")) + "…";
        }
        int baseline = y + (height - font.FONT_HEIGHT) / 2;
        Platform.setupDrawFont();
        font.drawString(name, x, baseline, TEXT);
        if (!amount.isEmpty()) font.drawString(amount, amountX, baseline, TEXT);
    }

    private static final class Details extends ModularPanel {
        private boolean choosing;
        private int page;
        private List<String> entries = Collections.emptyList();
        private String reason = "";
        private Badge state = Badge.UNBOUND;

        Details() {
            super("me_details");
            size(PANEL_WIDTH, 165);
            child(new Widget<>().pos(INSET, 8).size(LAMP_SIZE, LAMP_SIZE)
                    .overlay((context, x, y, w, h, theme) -> state.lamp.draw(x, y, false, false)));
            child(IKey.lang(KEY + "title").style(IKey.BOLD).asWidget().color(TEXT)
                    .pos(HEADER_TEXT_X, 7).size(DEPOSIT_X - HEADER_TEXT_X - 4, 12));
            child(IKey.dynamic(() -> state.caption()).asWidget().color(TEXT).pos(HEADER_TEXT_X, 19).size(100, 12));
            child(IKey.dynamic(PreparationMeUi::networkId).asWidget().color(SECONDARY_TEXT)
                    .textAlign(Alignment.CenterRight).pos(140, 19).size(64, 12));
            child(new DepositButton());
            child(ButtonWidget.panelCloseButton().top(HEADER_BUTTON_MARGIN).right(HEADER_BUTTON_MARGIN)
                    .size(HEADER_BUTTON_SIZE, HEADER_BUTTON_SIZE).tooltip(tip -> tip.addLine(IKey.lang("gui.done"))));
            child(IKey.dynamic(() -> choosing ? I18n.format(KEY + "choose")
                    : I18n.format(KEY + "pending", entries.size())).asWidget().color(TEXT)
                    .pos(INSET, LIST_TITLE_Y).size(120, 13));
            child(pager("‹", 132, -1));
            child(IKey.dynamic(() -> (page + 1) + "/" + pages()).asWidget().color(SECONDARY_TEXT)
                    .textAlign(Alignment.Center).pos(146, LIST_TITLE_Y).size(44, 13)
                    .setEnabledIf(widget -> pages() > 1));
            child(pager("›", 190, 1));
            child(new Widget<>().pos(INSET, LIST_Y).size(CONTENT_WIDTH, LIST_HEIGHT)
                    .background((context, x, y, w, h, theme) -> {
                        GuiDraw.drawRect(x, y, w, h, 0xFFF1F1F1);
                        GuiDraw.drawRect(x, y, w - 1, h - 1, 0xFF828282);
                        GuiDraw.drawRect(x + 1, y + 1, w - 2, h - 2, 0xFFB5B5B5);
                    }));
            child(IKey.dynamic(this::emptyListText).asWidget().color(SECONDARY_TEXT).textAlign(Alignment.CenterLeft)
                    .pos(INSET + 6, LIST_Y + 1).size(ROW_WIDTH, LIST_HEIGHT - 2)
                    .setEnabledIf(widget -> entries.isEmpty()));
            for (int i = 0; i < PAGE_SIZE; i++) addRow(i);
            child(IKey.dynamic(this::guidance).asWidget().color(SECONDARY_TEXT).textAlign(Alignment.TopLeft)
                    .pos(INSET, 118).size(CONTENT_WIDTH, 20).setEnabledIf(widget -> !choosing && !entries.isEmpty()));
            child(action("switch", 8, () -> !choosing && otherNetworks(), () -> true, () -> {
                showNetworks(true);
                return true;
            }));
            child(action("retry", 74, this::canManage, () -> !PreparationClient.meLinking(),
                    () -> request(PreparationClient::refreshMe)));
            child(action("disconnect", 140, this::canManage, () -> !PreparationClient.meLinking(),
                    () -> request(PreparationClient::unbindMe)));
            child(action("back", 8, () -> choosing, () -> true, () -> {
                showNetworks(false);
                return true;
            }));
            onCloseAction(() -> showNetworks(false));
        }

        private String emptyListText() {
            if (choosing) return I18n.format(KEY + "no_networks");
            String hint = guidance();
            return hint.isEmpty() ? I18n.format(KEY + "no_pending") : hint;
        }

        private String guidance() {
            if (state == Badge.UNBOUND) {
                return I18n.format(KEY + "bind_automatic") + "\n" + I18n.format(KEY + "bind_command");
            }
            if (state == Badge.PAUSED) return I18n.format(KEY + "enable_refill");
            if (state == Badge.ERROR) return I18n.format(PREPARATION + reason);
            return state.recovery.isEmpty() ? "" : I18n.format(KEY + state.recovery);
        }

        private void addRow(int row) {
            int y = LIST_Y + 1 + row * ROW_HEIGHT;
            Widget<?> text = new Widget<>().name("me_material_" + row).pos(INSET + 6, y).size(ROW_WIDTH, ROW_HEIGHT)
                    .overlay((context, x, lineY, w, h, theme) -> drawMaterial(material(row), x, lineY, w, h))
                    .setEnabledIf(widget -> !choosing && !entry(row).isEmpty())
                    .tooltipDynamic(tip -> {
                        String material = material(row);
                        if (!material.isEmpty()) tip.addLine(IKey.str(material));
                    });
            text.tooltip().setAutoUpdate(true);
            child(text);
            child(button(IKey.dynamic(() -> networkLabel(entry(row))), () -> !PreparationClient.meLinking())
                    .name("me_network_" + row).pos(INSET + 1, y).size(CONTENT_WIDTH - 2, ROW_HEIGHT)
                    .setEnabledIf(widget -> choosing && !entry(row).isEmpty())
                    .onMousePressed(mouse -> mouse == 0 && choose(entry(row))));
        }

        private String material(int row) {
            return EnumChatFormatting.getTextWithoutFormattingCodes(entry(row));
        }

        private String networkLabel(String id) {
            return I18n.format(KEY + (id.equals(PreparationClient.meNetwork()) ? "current" : "network"),
                    MeRefillNetwork.shortId(id));
        }

        private boolean choose(String id) {
            if (!choosing || id.isEmpty() || PreparationClient.meLinking()) return false;
            showNetworks(false);
            return id.equals(PreparationClient.meNetwork()) || request(() -> PreparationClient.selectMe(id));
        }

        private void showNetworks(boolean choosing) {
            this.choosing = choosing;
            page = 0;
            updateEntries();
        }

        private void updateEntries() {
            entries = choosing ? PreparationClient.meNetworks() : MeContinuation.pendingMaterials();
            page = Math.min(page, pages() - 1);
        }

        private String entry(int row) {
            int index = page * PAGE_SIZE + row;
            return index < entries.size() ? entries.get(index) : "";
        }

        private int pages() {
            return Math.max(1, (entries.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        }

        @Override
        public void onUpdate() {
            super.onUpdate();
            if (!PreparationClient.supportsMe()) {
                closeIfOpen();
                return;
            }
            reason = status();
            state = badge(reason);
            updateEntries();
        }

        private ButtonWidget<?> pager(String symbol, int x, int direction) {
            return button(IKey.str(symbol), () -> page + direction >= 0 && page + direction < pages())
                    .name(direction > 0 ? "me_next" : "me_previous").pos(x, LIST_TITLE_Y).size(14, 13)
                    .setEnabledIf(widget -> pages() > 1)
                    .onMousePressed(mouse -> {
                        int next = page + direction;
                        if (mouse != 0 || next < 0 || next >= pages()) return false;
                        page = next;
                        return true;
                    });
        }

        private final class DepositButton extends ButtonWidget<DepositButton> {
            DepositButton() {
                name("me_deposit").widgetTheme(IThemeApi.CLOSE_BUTTON)
                        .top(HEADER_BUTTON_MARGIN).right(DEPOSIT_RIGHT).size(HEADER_BUTTON_SIZE, HEADER_BUTTON_SIZE)
                        .overlay((context, x, y, w, h, theme) -> {
                            int color = !canDeposit() ? 0xFFBDBDBD : isHovering() ? 0xFFB7E9F8 : 0xFFF4F4F4;
                            drawDepositIcon(x + 2, y + 1, color);
                        })
                        .tooltip(tip -> {
                            tip.addLine(IKey.lang(KEY + "deposit"));
                            tip.addLine(IKey.lang(KEY + "deposit_remainder"));
                        });
            }

            @Override
            public boolean isHoveringFor(int ticks) {
                return super.isHoveringFor(ticks) && GuiScreen.isShiftKeyDown() && canDeposit();
            }

            @Override
            public IDrawable getThemeBackground(WidgetThemeEntry<?> theme, WidgetTheme activeTheme) {
                return canDeposit() ? super.getThemeBackground(theme, activeTheme) : GuiTextures.MC_BUTTON_DISABLED;
            }

            @Override
            public Result onMousePressed(int mouse) {
                if (mouse == 0 && canDeposit() && GuiScreen.isShiftKeyDown() && request(PreparationClient::depositMe)) {
                    playClickSound();
                }
                // Keep the press and release inside the details panel even when the action is unavailable.
                return Result.SUCCESS;
            }

            @Override
            public boolean onMouseRelease(int mouse) {
                return true;
            }
        }

        private boolean canDeposit() {
            if (!canManage() || PreparationClient.meLinking()) return false;
            String status = PreparationClient.meStatus();
            return status.isEmpty() || status.equals("me_permission");
        }

        private ButtonWidget<?> action(String key, int x, BooleanSupplier visible, BooleanSupplier available,
                BooleanSupplier click) {
            IKey label = IKey.lang(key.equals("back") ? "gui.back" : KEY + key);
            return button(label, available).name("me_" + key).pos(x, ACTION_Y).size(64, 16)
                    .setEnabledIf(widget -> visible.getAsBoolean())
                    .onMousePressed(mouse -> mouse == 0 && visible.getAsBoolean() && available.getAsBoolean()
                            && click.getAsBoolean());
        }

        private ButtonWidget<?> button(IKey label, BooleanSupplier available) {
            IKey muted = label.color(0xFFBDBDBD);
            return new ButtonWidget<>().overlay((context, x, y, w, h, theme) -> {
                if (available.getAsBoolean()) label.draw(context, x, y, w, h, theme);
                else {
                    GuiTextures.MC_BUTTON_DISABLED.draw(context, x, y, w, h, theme);
                    muted.draw(context, x, y, w, h, theme);
                }
            });
        }

        private boolean canManage() {
            return !choosing && !PreparationClient.meNetwork().isEmpty();
        }

        private boolean otherNetworks() {
            return PreparationClient.meNetworks().stream().anyMatch(id -> !id.equals(PreparationClient.meNetwork()));
        }

        private boolean request(BooleanSupplier send) {
            if (PreparationClient.meLinking()) return false;
            if (!send.getAsBoolean()) PreparationClient.notice("me_request_failed");
            return true;
        }

        @Override
        public boolean onKeyPressed(char typedChar, int keyCode) {
            if (keyCode != Keyboard.KEY_ESCAPE) return super.onKeyPressed(typedChar, keyCode);
            if (choosing) showNetworks(false);
            else closeIfOpen();
            return true;
        }

        @Override
        public boolean isDraggable() {
            return false;
        }

        @Override
        public boolean disablePanelsBelow() {
            return true;
        }

        @Override
        public boolean closeOnOutOfBoundsClick() {
            return true;
        }
    }
}
