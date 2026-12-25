package cr.chromapie.neikit;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import codechicken.nei.recipe.GuiRecipeTab;
import codechicken.nei.recipe.HandlerInfo;
import codechicken.nei.recipe.IRecipeHandler;

public final class RecipeTabRules {
    static final RecipeTabRules EMPTY = new RecipeTabRules(Collections.emptyList(), Collections.emptyList(),
            Collections.emptySet());

    final List<String> order;
    final List<String> tail;
    final Set<String> hidden;
    private final Map<String, Integer> priorities = new HashMap<>();

    RecipeTabRules(String[] order, String[] tail, String[] hidden) {
        this(ids(order), ids(tail), ids(hidden));
    }

    RecipeTabRules(Collection<String> order, Collection<String> tail, Set<String> hidden) {
        this.order = new ArrayList<>(order);
        this.tail = new ArrayList<>(tail);
        this.hidden = new LinkedHashSet<>(hidden);
        if (!order.isEmpty()) {
            for (String id : order) priorities.put(id, priorities.size());
            for (String id : tail) priorities.putIfAbsent(id, priorities.size());
        }
    }

    private static Set<String> ids(String[] entries) {
        Set<String> ids = new LinkedHashSet<>();
        for (String entry : entries) {
            String id = entry.trim();
            if (!id.isEmpty()) ids.add(id);
        }
        return ids;
    }

    boolean sameAs(RecipeTabRules rules) {
        return order.equals(rules.order) && tail.equals(rules.tail) && hidden.equals(rules.hidden);
    }

    public static RecipeTabRules current() {
        return Settings.recipeTabs;
    }

    public boolean isHidden(String id) {
        return hidden.contains(id);
    }

    static String id(IRecipeHandler handler) {
        HandlerInfo info = GuiRecipeTab.getHandlerInfo(handler);
        return info == GuiRecipeTab.DEFAULT_HANDLER_INFO ? handler.getHandlerId() : info.getHandlerName();
    }

    public <H extends IRecipeHandler> ArrayList<H> apply(ArrayList<H> handlers, String target) {
        return apply(handlers, RecipeTabRules::id, target);
    }

    <H> ArrayList<H> apply(ArrayList<H> handlers, Function<H, String> tabId, String target) {
        if (!hidden.isEmpty()) {
            handlers.removeIf(handler -> {
                String id = tabId.apply(handler);
                return hidden.contains(id) && !id.equals(target);
            });
        }
        if (!priorities.isEmpty()) {
            // Stable sorting keeps NEI's order for handlers with equal priority.
            handlers.sort(Comparator.comparingInt(handler -> priorities.getOrDefault(tabId.apply(handler), Integer.MAX_VALUE)));
        }
        return handlers;
    }
}
