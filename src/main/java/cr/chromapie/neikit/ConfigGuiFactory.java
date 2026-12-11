package cr.chromapie.neikit;

import java.util.Arrays;
import java.util.Collections;
import java.util.Set;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraftforge.common.config.ConfigElement;

import cpw.mods.fml.client.IModGuiFactory;
import cpw.mods.fml.client.config.GuiConfig;

public final class ConfigGuiFactory implements IModGuiFactory {
    @Override
    public void initialize(Minecraft minecraft) {}

    @Override
    public Class<? extends GuiScreen> mainConfigGuiClass() {
        return Screen.class;
    }

    @Override
    public Set<RuntimeOptionCategoryElement> runtimeGuiCategories() {
        return Collections.emptySet();
    }

    @Override
    public RuntimeOptionGuiHandler getHandlerFor(RuntimeOptionCategoryElement category) {
        return null;
    }

    public static final class Screen extends GuiConfig {
        public Screen(GuiScreen parent) {
            super(parent, Arrays.asList(new ConfigElement<>(Settings.file.getCategory("hud")),
                    new ConfigElement<>(Settings.file.getCategory("lan")),
                    new ConfigElement<>(Settings.file.getCategory(Settings.MACHINES)),
                    new ConfigElement<>(Settings.file.getCategory(Settings.RECIPE_TABS)),
                    new ConfigElement<>(Settings.file.getCategory(Settings.PREPARATION))), NeiKit.MOD_ID, false, false, "NEI Kit");
        }

        @Override
        public boolean doesGuiPauseGame() {
            return false;
        }
    }
}
