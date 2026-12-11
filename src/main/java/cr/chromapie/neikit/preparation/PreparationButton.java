package cr.chromapie.neikit.preparation;

import java.util.List;
import java.util.function.Supplier;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.resources.I18n;
import net.minecraft.util.EnumChatFormatting;

import codechicken.nei.Button;
import codechicken.nei.NEIClientUtils;

final class PreparationButton extends Button {
    private final Supplier<PullPriority> priority;
    private final Runnable cycle;

    PreparationButton(Supplier<PullPriority> priority, Runnable cycle) {
        this.priority = priority;
        this.cycle = cycle;
    }

    @Override
    public boolean onButtonPress(boolean rightClick) {
        if (rightClick || !PreparationClient.available()) return false;
        if (NEIClientUtils.controlKey()) cycle.run();
        else PreparationUi.FACTORY.openClient();
        return true;
    }

    @Override
    public void addTooltips(List<String> lines) {
        PullPriority mode = priority.get();
        lines.add(I18n.format("neikit.preparation.title"));
        EnumChatFormatting color = mode == PullPriority.PREPARATION_FIRST ? EnumChatFormatting.AQUA
                : mode == PullPriority.PLAYER_FIRST ? EnumChatFormatting.GRAY : EnumChatFormatting.RED;
        lines.add(color + I18n.format("neikit.preparation.priority." + mode.name()));
        lines.add(I18n.format("neikit.preparation.cycle",
                NEIClientUtils.translate(Minecraft.isRunningOnMac ? "key.ctrl.mac" : "key.ctrl")));
    }

    @Override
    public void draw(int mouseX, int mouseY) {
        super.draw(mouseX, mouseY);
        int left = x + (w - 12) / 2;
        int top = y + (h - 10) / 2;
        int color = priority.get().color;
        Gui.drawRect(left + 1, top, left + 11, top + 1, shade(color, 0.50F));
        Gui.drawRect(left, top + 1, left + 12, top + 10, shade(color, 0.50F));
        Gui.drawRect(left + 2, top + 1, left + 10, top + 2, shade(color, 1.24F));
        Gui.drawRect(left + 1, top + 2, left + 11, top + 5, shade(color, 1.12F));
        Gui.drawRect(left + 1, top + 6, left + 11, top + 9, shade(color, 0.88F));
        Gui.drawRect(left + 10, top + 6, left + 11, top + 9, shade(color, 0.68F));
        Gui.drawRect(left + 5, top + 4, left + 7, top + 7, 0xFFE2D7B3);
        Gui.drawRect(left + 5, top + 7, left + 7, top + 8, 0xFF8B826B);
    }

    private static int shade(int color, float factor) {
        return 0xFF000000 | channel(color >> 16, factor) << 16 | channel(color >> 8, factor) << 8
                | channel(color, factor);
    }

    private static int channel(int color, float factor) {
        return Math.min(255, Math.round((color & 255) * factor));
    }
}
