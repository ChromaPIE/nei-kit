package cr.chromapie.neikit;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import codechicken.nei.recipe.GuiRecipeTab;
import codechicken.nei.recipe.HandlerInfo;
import codechicken.nei.recipe.IRecipeHandler;

public final class RecipeTabRules {
    static final RecipeTabRules EMPTY = new RecipeTabRules(new String[0], new String[0]);

    final Map<String, Integer> order = new LinkedHashMap<>();
    final Set<String> hidden = new LinkedHashSet<>();

    RecipeTabRules(String[] order, String[] hidden) {
        for (String entry : order) {
            String id = entry.trim();
            if (!id.isEmpty()) {
                this.order.putIfAbsent(id, this.order.size());
            }
        }
        for (String entry : hidden) {
            String id = entry.trim();
            if (!id.isEmpty()) {
                this.hidden.add(id);
            }
        }
    }

    public static RecipeTabRules current() {
        return Settings.recipeTabs;
    }

    public boolean isEmpty() {
        return order.isEmpty() && hidden.isEmpty();
    }

    static String id(IRecipeHandler handler) {
        HandlerInfo info = GuiRecipeTab.getHandlerInfo(handler);
        return info == GuiRecipeTab.DEFAULT_HANDLER_INFO ? handler.getHandlerId() : info.getHandlerName();
    }

    public int[] tabIndices(List<? extends IRecipeHandler> handlers) {
        int[] priorities = new int[handlers.size()];
        List<Integer> indices = new ArrayList<>(handlers.size());
        for (int index = 0; index < handlers.size(); index++) {
            String id = id(handlers.get(index));
            if (!hidden.contains(id)) {
                priorities[index] = order.getOrDefault(id, Integer.MAX_VALUE);
                indices.add(index);
            }
        }
        // The stable sort preserves NEI's order for unlisted handlers.
        indices.sort(Comparator.comparingInt(index -> priorities[index]));
        return indices.stream().mapToInt(Integer::intValue).toArray();
    }
}
