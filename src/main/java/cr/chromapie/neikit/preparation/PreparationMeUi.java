package cr.chromapie.neikit.preparation;

import java.util.Collections;
import java.util.List;
import java.util.function.BooleanSupplier;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.resources.I18n;
import net.minecraft.util.EnumChatFormatting;

import org.lwjgl.input.Keyboard;

import com.cleanroommc.modularui.api.IPanelHandler;
import com.cleanroommc.modularui.api.drawable.IKey;
import com.cleanroommc.modularui.screen.ModularPanel;
import com.cleanroommc.modularui.utils.Alignment;
import com.cleanroommc.modularui.widgets.ButtonWidget;
import com.cleanroommc.modularui.widgets.TextWidget;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import cr.chromapie.neikit.MeContinuation;

@SideOnly(Side.CLIENT)
final class PreparationMeUi {
    private static final String PREPARATION = "neikit.preparation.";
    private static final String KEY = PREPARATION + "me.";
    private static final int BUTTON_WIDTH = 54;
    private static final int PANEL_WIDTH = 212;
    private static final int INSET = 8;
    private static final int CONTENT_WIDTH = PANEL_WIDTH - 2 * INSET;
    private static final int PAGER_Y = 86;
    private static final int PAGE_SIZE = 4;
    private static final int ROW_HEIGHT = 13;
    private static final int TEXT = 0xFF404040;

    private PreparationMeUi() {}

    static void attach(ModularPanel parent) {
        parent.child(new StatusButton(parent));
    }

    private static final class StatusButton extends ButtonWidget<StatusButton> {
        private int count;

        StatusButton(ModularPanel parent) {
            IPanelHandler details = IPanelHandler.simple(parent, (panel, player) -> new Details(), true);
            name("me_status").pos(179, 78).size(BUTTON_WIDTH, 15)
                    .overlay((context, x, y, w, h, theme) -> {
                        Badge badge = badge(status(), count);
                        String caption = badge.caption(count);
                        float scale = Math.min(1, (BUTTON_WIDTH - 4f) / Math.max(1, font().getStringWidth(caption)));
                        IKey.str(caption).color(badge.color).scale(scale).draw(context, x, y, w, h, theme);
                    })
                    .onMousePressed(mouse -> {
                        if (mouse != 0 || !PreparationClient.supportsMe()) return false;
                        details.togglePanel();
                        return true;
                    })
                    .tooltipDynamic(tip -> tip.addLine(IKey.str(connection()))
                            .addLine(IKey.str(guidance())).addLine(IKey.lang(KEY + "open")));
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
            count = supported ? MeContinuation.pendingMaterials().size() : 0;
        }
    }

    private enum Badge {
        UNBOUND("unbound", 0xFFE8E8E8), LINKED("linked", 0xFFAEF3AB), CHECKING("checking", 0xFFC4E8FF),
        WAITING("waiting", 0xFFFFE394), CONFIRMING("confirming", 0xFFFFE394), PAUSED("paused", 0xFFFFE394),
        FULL("full", "clear_space"),
        PERMISSION("permission", "allow_extract"), POWER("power", "restore_power"),
        OFFLINE("offline", "restore_link"), ERROR("error", "");

        private final String key;
        private final int color;
        private final String recovery;

        Badge(String key, int color) {
            this(key, color, "");
        }

        Badge(String key, String recovery) {
            this(key, 0xFFFFAF9A, recovery);
        }

        Badge(String key, int color, String recovery) {
            this.key = key;
            this.color = color;
            this.recovery = recovery;
        }

        String caption(int count) {
            if (this == WAITING && count > 0) {
                return I18n.format(KEY + "caption.pending", count > 999 ? "999+" : Integer.toString(count));
            }
            return I18n.format(KEY + "caption." + key);
        }
    }

    private static Badge badge(String status, int count) {
        if (PreparationClient.meLinking()) return Badge.CHECKING;
        switch (status) {
            case "me_full": return Badge.FULL;
            case "me_permission": return Badge.PERMISSION;
            case "me_power": return Badge.POWER;
            case "me_network":
            case "me_terminal":
            case "me_range": return Badge.OFFLINE;
            case "me_confirming":
            case "me_waiting":
            case "me_timeout":
            case "": break;
            default: return Badge.ERROR;
        }
        if (!MeContinuation.autoRefillEnabled()) return Badge.PAUSED;
        if (PreparationClient.meNetwork().isEmpty()) return Badge.UNBOUND;
        if (status.equals("me_confirming")) return Badge.CONFIRMING;
        return count > 0 || !status.isEmpty() ? Badge.WAITING : Badge.LINKED;
    }

    private static String status() {
        String status = PreparationClient.meStatus();
        return status.isEmpty() && !PreparationClient.meNetwork().isEmpty() ? MeContinuation.status() : status;
    }

    private static String connection() {
        String network = PreparationClient.meNetwork();
        return network.isEmpty() ? I18n.format(KEY + "unbound") : I18n.format(KEY + "network", PreparationClient.shortId(network));
    }

    private static String guidance() {
        if (PreparationClient.meLinking()) return I18n.format(KEY + "checking");
        String status = status();
        boolean paused = !MeContinuation.autoRefillEnabled();
        if (PreparationClient.meNetwork().isEmpty()) {
            String bind = I18n.format(KEY + (paused ? "bind_paused_hint" : "bind_hint"));
            return status.isEmpty() ? bind : I18n.format(PREPARATION + status) + "\n" + bind;
        }
        String refill = I18n.format(KEY + (paused ? "enable_refill" : "linked_hint"));
        if (status.isEmpty()) {
            return paused || MeContinuation.pendingMaterials().isEmpty() ? refill : I18n.format(KEY + "waiting_hint");
        }
        String recovery = badge(status, 0).recovery;
        String text = I18n.format(PREPARATION + status);
        if (!recovery.isEmpty()) text += "\n" + I18n.format(KEY + recovery);
        return paused ? text + "\n" + refill : text;
    }

    private static FontRenderer font() {
        return Minecraft.getMinecraft().fontRenderer;
    }

    private static String fitMaterial(String label) {
        int maxWidth = CONTENT_WIDTH - 4;
        FontRenderer font = font();
        if (font.getStringWidth(label) <= maxWidth) return label;
        // Keep the exact amount and unit visible when the material name is long.
        int split = Math.max(label.lastIndexOf(" × "), label.lastIndexOf(" · "));
        String suffix = split < 0 ? "…" : "…" + label.substring(split);
        return font.trimStringToWidth(label, maxWidth - font.getStringWidth(suffix)) + suffix;
    }

    private static final class Details extends ModularPanel {
        private boolean choosing;
        private int page;
        private List<String> entries = Collections.emptyList();

        Details() {
            super("me_details");
            size(PANEL_WIDTH, 181);
            child(IKey.lang(() -> KEY + (choosing ? "choose" : "title")).style(IKey.BOLD).asWidget()
                    .color(TEXT).pos(INSET, 6).size(CONTENT_WIDTH - 18, 13));
            child(ButtonWidget.panelCloseButton().tooltip(tip -> tip.addLine(IKey.lang("gui.done"))));
            child(IKey.dynamic(PreparationMeUi::connection).asWidget().color(TEXT).pos(INSET, 23)
                    .size(CONTENT_WIDTH, 12));
            child(IKey.dynamic(() -> choosing ? I18n.format(KEY + "choose_hint") : guidance()).asWidget()
                    .color(TEXT).textAlign(Alignment.TopLeft).pos(INSET, 38).size(CONTENT_WIDTH, 45));
            child(IKey.dynamic(() -> choosing ? I18n.format(KEY + "verified")
                    : I18n.format(KEY + "pending", entries.size())).asWidget().color(TEXT).pos(INSET, PAGER_Y)
                    .size(CONTENT_WIDTH - 75, 13));
            child(pager("‹", 132, -1));
            child(IKey.dynamic(() -> (page + 1) + "/" + pages()).asWidget().color(TEXT)
                    .textAlign(Alignment.Center).pos(146, PAGER_Y).size(44, 13).setEnabledIf(widget -> pages() > 1));
            child(pager("›", 190, 1));
            for (int i = 0; i < PAGE_SIZE; i++) addRow(i);
            child(action(IKey.lang(KEY + "switch"), 8, () -> !choosing && otherNetworks(), () -> {
                showNetworks(true);
                return true;
            }));
            child(action(IKey.lang(KEY + "retry"), 74, this::canManage,
                    () -> request(PreparationClient::refreshMe)));
            child(action(IKey.lang(KEY + "disconnect"), 140, this::canManage,
                    () -> request(PreparationClient::unbindMe)));
            child(action(IKey.lang("gui.back"), 8, () -> choosing, () -> {
                showNetworks(false);
                return true;
            }));
            onCloseAction(() -> showNetworks(false));
        }

        private void addRow(int row) {
            int y = 100 + row * ROW_HEIGHT;
            TextWidget<?> text = IKey.dynamic(() -> fitMaterial(material(row))).asWidget().color(TEXT).pos(INSET + 2, y)
                    .size(CONTENT_WIDTH - 4, ROW_HEIGHT).setEnabledIf(widget -> !choosing && !entry(row).isEmpty())
                    .tooltipDynamic(tip -> tip.addLine(IKey.str(material(row))));
            text.tooltip().setAutoUpdate(true);
            child(text);
            child(new ButtonWidget<>().pos(INSET, y).size(CONTENT_WIDTH, ROW_HEIGHT)
                    .overlay(IKey.dynamic(() -> networkLabel(entry(row))))
                    .setEnabledIf(widget -> choosing && !entry(row).isEmpty())
                    .onMousePressed(mouse -> mouse == 0 && choose(entry(row))));
        }

        private String material(int row) {
            return EnumChatFormatting.getTextWithoutFormattingCodes(entry(row));
        }

        private String networkLabel(String id) {
            return I18n.format(KEY + (id.equals(PreparationClient.meNetwork()) ? "current" : "option"),
                    PreparationClient.shortId(id));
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
            if (!PreparationClient.supportsMe()) closeIfOpen();
            updateEntries();
        }

        private ButtonWidget<?> pager(String symbol, int x, int direction) {
            return new ButtonWidget<>().pos(x, PAGER_Y).size(14, 13).overlay(IKey.str(symbol))
                    .setEnabledIf(widget -> pages() > 1)
                    .onMousePressed(mouse -> {
                        int next = page + direction;
                        if (mouse != 0 || next < 0 || next >= pages()) return false;
                        page = next;
                        return true;
                    });
        }

        private ButtonWidget<?> action(IKey label, int x, BooleanSupplier visible, BooleanSupplier click) {
            return new ButtonWidget<>().pos(x, 157).size(64, 16).overlay(label)
                    .setEnabledIf(widget -> visible.getAsBoolean())
                    .onMousePressed(mouse -> mouse == 0 && visible.getAsBoolean() && click.getAsBoolean());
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
