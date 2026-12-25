package cr.chromapie.neikit;

import java.util.Arrays;
import java.util.Collections;
import java.util.Set;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraftforge.common.config.ConfigElement;

import cpw.mods.fml.client.IModGuiFactory;
import cpw.mods.fml.client.config.GuiConfig;
import cpw.mods.fml.client.config.GuiConfigEntries;
import cpw.mods.fml.client.config.IConfigElement;
import cpw.mods.fml.common.Loader;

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
                    recipeTabs(),
                    new ConfigElement<>(Settings.file.getCategory(Settings.PREPARATION))), NeiKit.MOD_ID, false, false, "NEI Kit");
        }

        private static ConfigElement<?> recipeTabs() {
            if (Loader.isModLoaded("modularui2")) {
                Settings.file.getCategory(Settings.RECIPE_TABS).setConfigEntryClass(RecipeTabsEntry.class);
            }
            return new ConfigElement<>(Settings.file.getCategory(Settings.RECIPE_TABS));
        }

        @Override
        public boolean doesGuiPauseGame() {
            return false;
        }
    }

    public static final class RecipeTabsEntry extends GuiConfigEntries.CategoryEntry {
        private RecipeTabRules pending = Settings.recipeTabs;

        public RecipeTabsEntry(GuiConfig screen, GuiConfigEntries list, IConfigElement<?> element) {
            super(screen, list, element);
        }

        @Override
        protected GuiScreen buildChildScreen() {
            return null;
        }

        @Override
        public boolean mousePressed(int index, int x, int y, int button, int relativeX, int relativeY) {
            if (!btnSelectCategory.mousePressed(mc, x, y)) {
                return super.mousePressed(index, x, y, button, relativeX, relativeY);
            }
            btnSelectCategory.func_146113_a(mc.getSoundHandler());
            RecipeTabEditor.open(pending, tabs -> pending = tabs);
            return true;
        }

        @Override
        public boolean isDefault() {
            return pending.sameAs(RecipeTabRules.EMPTY);
        }

        @Override
        public void setToDefault() {
            pending = RecipeTabRules.EMPTY;
        }

        @Override
        public boolean isChanged() {
            return !pending.sameAs(Settings.recipeTabs);
        }

        @Override
        public void undoChanges() {
            pending = Settings.recipeTabs;
        }

        @Override
        public boolean saveConfigElement() {
            Settings.storeRecipeTabs(pending);
            return false;
        }
    }
}
