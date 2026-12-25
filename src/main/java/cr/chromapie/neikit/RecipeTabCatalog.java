package cr.chromapie.neikit;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicBoolean;

import net.minecraft.client.resources.I18n;
import net.minecraft.util.EnumChatFormatting;

import codechicken.nei.NEIClientConfig;
import codechicken.nei.recipe.GuiCraftingRecipe;
import codechicken.nei.recipe.GuiUsageRecipe;
import codechicken.nei.recipe.IRecipeHandler;

final class RecipeTabCatalog {
    static final String FILE_NAME = "neikit-recipe-tabs.txt";
    private static final int REGISTRY_CHECK_TICKS = 20;

    private final Path path;
    private final AtomicBoolean dirty = new AtomicBoolean(true);
    private List<IRecipeHandler> registered = Collections.emptyList();
    private Map<String, String> names = Collections.emptyMap();
    private String language;
    private int ticksUntilCheck;

    RecipeTabCatalog(Path path) {
        this.path = path.resolve(FILE_NAME);
    }

    void invalidate() {
        dirty.set(true);
    }

    void tick(String language) {
        boolean refresh = dirty.getAndSet(false) || !language.equals(this.language);
        if (refresh || --ticksUntilCheck <= 0) {
            ticksUntilCheck = REGISTRY_CHECK_TICKS;
            update(language, refresh);
        }
    }

    Set<String> refresh(String language) {
        update(language, true);
        return names.keySet();
    }

    static Map<String, IRecipeHandler> tabs() {
        List<IRecipeHandler> handlers = handlers();
        handlers.sort(NEIClientConfig.HANDLER_COMPARATOR);
        Map<String, IRecipeHandler> tabs = new LinkedHashMap<>();
        for (IRecipeHandler handler : handlers) tabs.putIfAbsent(RecipeTabRules.id(handler), handler);
        return tabs;
    }

    private static List<IRecipeHandler> handlers() {
        List<IRecipeHandler> handlers = new ArrayList<>();
        copyHandlers(handlers, GuiCraftingRecipe.serialCraftingHandlers);
        copyHandlers(handlers, GuiCraftingRecipe.craftinghandlers);
        copyHandlers(handlers, GuiUsageRecipe.serialUsageHandlers);
        copyHandlers(handlers, GuiUsageRecipe.usagehandlers);
        return handlers;
    }

    private void update(String language, boolean refresh) {
        List<IRecipeHandler> handlers = handlers();
        if (!refresh && registered.equals(handlers)) {
            return;
        }

        Map<String, String> current = new TreeMap<>();
        for (IRecipeHandler handler : handlers) {
            String id = RecipeTabRules.id(handler);
            current.computeIfAbsent(id, key -> displayName(handler, key));
        }
        boolean write = this.language == null || !current.equals(names) || refresh && Files.notExists(path);
        registered = handlers;
        names = current;
        this.language = language;
        if (write) {
            writeReference();
        }
    }

    private static void copyHandlers(List<IRecipeHandler> target, List<? extends IRecipeHandler> source) {
        // NEI's plugin loader registers handlers under the same list monitor.
        synchronized (source) {
            target.addAll(source);
        }
    }

    static String displayName(IRecipeHandler handler, String id) {
        try {
            String name = EnumChatFormatting.getTextWithoutFormattingCodes(handler.getRecipeTabName());
            return name == null || name.trim().isEmpty() ? I18n.format(id) : name.replace('\n', ' ').replace('\r', ' ').trim();
        } catch (RuntimeException e) {
            NeiKit.LOG.debug("Could not read NEI tab name for {}", id, e);
            return I18n.format(id);
        }
    }

    private void writeReference() {
        List<String> lines = new ArrayList<>(names.size());
        names.forEach((id, name) -> lines.add(id + " - " + name));
        try {
            Files.write(path, lines, StandardCharsets.UTF_8);
        } catch (IOException e) {
            NeiKit.LOG.warn("Could not write NEI recipe tab names to {}", path, e);
        }
    }
}
