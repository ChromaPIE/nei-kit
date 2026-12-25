package cr.chromapie.neikit;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.resources.I18n;

import com.cleanroommc.modularui.api.drawable.IKey;
import com.cleanroommc.modularui.api.widget.Interactable;
import com.cleanroommc.modularui.drawable.GuiTextures;
import com.cleanroommc.modularui.drawable.Icon;
import com.cleanroommc.modularui.factory.ClientGUI;
import com.cleanroommc.modularui.screen.ModularPanel;
import com.cleanroommc.modularui.screen.ModularScreen;
import com.cleanroommc.modularui.screen.viewport.ModularGuiContext;
import com.cleanroommc.modularui.theme.WidgetTheme;
import com.cleanroommc.modularui.theme.WidgetThemeEntry;
import com.cleanroommc.modularui.value.StringValue;
import com.cleanroommc.modularui.widget.ScrollWidget;
import com.cleanroommc.modularui.widget.scroll.VerticalScrollData;
import com.cleanroommc.modularui.widget.sizer.Unit;
import com.cleanroommc.modularui.widgets.ButtonWidget;
import com.cleanroommc.modularui.widgets.textfield.TextFieldWidget;

import codechicken.nei.recipe.GuiRecipeTab;
import codechicken.nei.recipe.HandlerInfo;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import cr.chromapie.neikit.preparation.PreparationIcons;

@SideOnly(Side.CLIENT)
final class RecipeTabEditor {
    private static final String KEY = "neikit.config.recipetabs.";
    private static final int ROW = 22;
    private static final int EYE = 20;
    private static final int EDGE = 18;
    private final Map<String, String> names = new LinkedHashMap<>();
    private final Map<String, Icon> icons = new HashMap<>();
    private final RecipeTabLists lists;
    private final TabList left;
    private final TabList right;
    private String search = "";
    private String dragged;
    private int pressX, pressY;

    static void open(RecipeTabRules rules, Consumer<RecipeTabRules> save) {
        RecipeTabEditor editor = new RecipeTabEditor(rules);
        ClientGUI.open(new ModularScreen(NeiKit.MOD_ID, editor.panel(save)) {
            @Override
            public boolean onMouseRelease(int button) {
                boolean handled = super.onMouseRelease(button);
                if (button != 0 || editor.dragged == null) return handled;
                editor.drop();
                return true;
            }
        }.openParentOnClose(Minecraft.getMinecraft().currentScreen != null));
    }

    private RecipeTabEditor(RecipeTabRules rules) {
        RecipeTabCatalog.tabs().forEach((id, handler) -> {
            names.put(id, RecipeTabCatalog.displayName(handler, id));
            HandlerInfo info = GuiRecipeTab.getHandlerInfo(handler);
            if (info.hasImageOrItem()) icons.put(id, PreparationIcons.tab(info).size(16));
        });
        lists = new RecipeTabLists(rules, names);
        left = new TabList(true);
        right = new TabList(false);
    }

    private ModularPanel panel(Consumer<RecipeTabRules> save) {
        ModularPanel panel = new ModularPanel("recipe_tabs");
        panel.width(() -> Math.min(512, panel.getScreen().getScreenArea().w() - 12), Unit.Measure.PIXEL)
                .height(() -> Math.min(352, panel.getScreen().getScreenArea().h() - 12), Unit.Measure.PIXEL);
        panel.child(IKey.lang(KEY + "order").asWidget().pos(10, 11))
                .child(IKey.lang(KEY + "tailOrder").asWidget().leftRel(0.5F, 6, 0).top(11))
                .child(new TextFieldWidget().right(8).top(7).widthRelOffset(0.5F, -78).height(16)
                        .hintText(I18n.format(KEY + "search")).autoUpdateOnChange(true)
                        .value(new StringValue.Dynamic(() -> search, this::search)))
                .child(left.left(8))
                .child(right.right(8))
                .child(new ButtonWidget<>().size(100, 20).leftRel(0.5F).bottom(7).overlay(IKey.lang("gui.done"))
                        .onMousePressed(button -> {
                            if (button != 0) return false;
                            save.accept(lists.rules());
                            panel.closeIfOpen();
                            return true;
                        }));
        return panel;
    }

    private void search(String text) {
        if (search.equals(text)) return;
        search = text;
        lists.search(text);
        right.refresh();
        right.getScrollArea().getScrollY().scrollTo(right.getScrollArea(), 0);
    }

    private boolean dragging(ModularGuiContext context) {
        return dragged != null && (Math.abs(context.getAbsMouseX() - pressX) > 2
                || Math.abs(context.getAbsMouseY() - pressY) > 2);
    }

    private void drop() {
        TabList target = left.containsMouse() ? left : right;
        if (dragging(target.getContext()) && target.containsMouse()) {
            lists.drop(dragged, target.pinned, target.insertion());
            left.refresh();
            right.refresh();
        }
        dragged = null;
    }

    private final class TabList extends ScrollWidget<TabList> {
        private final boolean pinned;

        TabList(boolean pinned) {
            super(new VerticalScrollData(false, 6));
            this.pinned = pinned;
            top(27).bottom(32).widthRelOffset(0.5F, -11);
            getScrollArea().getScrollY().setScrollSpeed(ROW * 2);
            showScrollShadows(false);
            tooltip().setAutoUpdate(true).tooltipBuilder(tooltip -> {
                int row = hoveredRow();
                if (row < 0 || row >= rows().size()) return;
                String id = rows().get(row);
                String name = names.getOrDefault(id, id);
                if (Minecraft.getMinecraft().fontRenderer.getStringWidth(name) > rowWidth() - EYE - 24) {
                    tooltip.addLine(IKey.str(name));
                }
            });
            refresh();
        }

        private List<String> rows() {
            return lists.rows(pinned);
        }

        void refresh() {
            getScrollArea().getScrollY().setScrollSize(rows().size() * ROW);
            getScrollArea().getScrollY().clamp(getScrollArea());
        }

        @Override
        public void postResize() {
            super.postResize();
            refresh();
        }

        private int rowWidth() {
            return getArea().w() - (getScrollArea().isScrollBarYActive() ? getScrollArea().getScrollY().getThickness() : 0);
        }

        private int mouseX() {
            return getContext().getAbsMouseX() - getArea().x;
        }

        private int mouseY() {
            return getContext().getAbsMouseY() - getArea().y;
        }

        private boolean containsMouse() {
            return mouseX() >= 0 && mouseX() < getArea().w() && mouseY() >= 0 && mouseY() < getArea().h();
        }

        private int insertion() {
            return Math.min(rows().size(), (mouseY() + getScrollY() + ROW / 2) / ROW);
        }

        private int hoveredRow() {
            return containsMouse() && mouseX() < rowWidth() ? (mouseY() + getScrollY()) / ROW : -1;
        }

        @Override
        public Interactable.Result onMousePressed(int button) {
            if (button != 0 || dragged != null || !containsMouse()) return Interactable.Result.IGNORE;
            if (mouseX() >= rowWidth()) return super.onMousePressed(button);
            int row = hoveredRow();
            if (row >= rows().size()) return Interactable.Result.STOP;
            String id = rows().get(row);
            if (mouseX() >= rowWidth() - EYE) {
                lists.toggle(id);
                Interactable.playButtonClickSound();
            } else {
                dragged = id;
                pressX = getContext().getAbsMouseX();
                pressY = getContext().getAbsMouseY();
            }
            return Interactable.Result.SUCCESS;
        }

        @Override
        public void onUpdate() {
            super.onUpdate();
            if (!dragging(getContext()) || !containsMouse()) return;
            int y = mouseY();
            int distance = Math.min(y, getArea().h() - 1 - y);
            if (distance < EDGE) {
                int speed = 2 + (EDGE - distance) / 2;
                getScrollArea().getScrollY().scrollBy(getScrollArea(), y < EDGE ? -speed : speed);
            }
        }

        @Override
        public void draw(ModularGuiContext context, WidgetThemeEntry<?> theme) {
            Gui.drawRect(0, 0, getArea().w(), getArea().h(), 0xFF373737);
        }

        @Override
        public void preDraw(ModularGuiContext context, boolean transformed) {
            super.preDraw(context, transformed);
            if (!transformed) return;
            // MUI clips the viewport and translates the origin by the current scroll offset.
            int limit = getScrollY() + getArea().h();
            boolean moving = dragging(context);
            int hovered = moving ? -1 : hoveredRow();
            for (int i = getScrollY() / ROW; i < rows().size() && i * ROW < limit; i++) {
                String id = rows().get(i);
                drawRow(context, id, 0, i * ROW, rowWidth(), i == hovered);
                if (moving && id.equals(dragged)) Gui.drawRect(0, i * ROW, rowWidth(), (i + 1) * ROW, 0x99000000);
            }
            if (moving && containsMouse()) {
                if (!pinned && lists.filtering()) {
                    if (lists.rows(true).contains(dragged)) Gui.drawRect(0, getScrollY(), rowWidth(), limit, 0x3348FF80);
                } else {
                    int line = Math.max(getScrollY(), Math.min(limit - 2, insertion() * ROW - 1));
                    Gui.drawRect(0, line, rowWidth(), line + 2, 0xFFFFFF70);
                }
            }
        }

        @Override
        public void drawForeground(ModularGuiContext context) {
            if (!dragging(context)) {
                super.drawForeground(context);
            } else if (pinned) {
                int x = Math.min(context.getAbsMouseX() + 8, context.getScreenArea().w() - rowWidth());
                int y = Math.min(context.getAbsMouseY() + 12, context.getScreenArea().h() - ROW);
                context.queueForegroundRender(() -> drawRow(context, dragged, x, y, rowWidth(), true));
            }
        }

        private void drawRow(ModularGuiContext context, String id, int x, int y, int width, boolean hover) {
            WidgetTheme theme = getPanel().getTheme().getButtonTheme().getTheme(hover);
            (hover ? GuiTextures.MC_BUTTON_HOVERED : GuiTextures.MC_BUTTON).draw(context, x, y, width, ROW, theme);
            FontRenderer font = Minecraft.getMinecraft().fontRenderer;
            String name = names.getOrDefault(id, id);
            int textY = y + (ROW - font.FONT_HEIGHT) / 2;
            Icon icon = icons.get(id);
            if (icon != null) {
                icon.draw(context, x + 3, y + 3, 16, 16, theme);
            } else {
                font.drawStringWithShadow(font.trimStringToWidth(name, 16), x + 3, textY, 0xFFFFFF);
            }
            boolean hidden = lists.isHidden(id);
            String label = HudOverlay.fit(font, name, width - EYE - 24);
            font.drawStringWithShadow(label, x + 22, textY, hidden ? 0xAAAAAA : 0xFFFFFF);
            int eyeX = x + width - EYE;
            if (hover && mouseX() >= width - EYE) Gui.drawRect(eyeX, y + 2, eyeX + EYE - 2, y + ROW - 2, 0x50FFFFFF);
            (hidden ? GuiTextures.INVISIBLE : GuiTextures.VISIBLE).draw(context, eyeX + 1, y + 3, 16, 16, theme);
        }
    }
}
