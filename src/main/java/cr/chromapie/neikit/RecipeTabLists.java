package cr.chromapie.neikit;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;

final class RecipeTabLists {
    private static final BiPredicate<String, String> PINYIN = pinyinMatcher();
    private final Map<String, String> names;
    private final List<String> pinned;
    private final List<String> available;
    private final List<String> matches = new ArrayList<>();
    private final Set<String> hidden;
    private boolean customTail;
    private String query = "";

    RecipeTabLists(RecipeTabRules rules, Map<String, String> names) {
        this.names = names;
        pinned = new ArrayList<>(rules.order);
        hidden = new LinkedHashSet<>(rules.hidden);
        customTail = !rules.tail.isEmpty();
        Set<String> remaining = new LinkedHashSet<>(rules.tail);
        remaining.addAll(names.keySet());
        remaining.addAll(hidden);
        remaining.removeAll(pinned);
        available = new ArrayList<>(remaining);
    }

    List<String> rows(boolean left) {
        return left ? pinned : filtering() ? matches : available;
    }

    boolean filtering() {
        return !query.isEmpty();
    }

    // NEI Guess and NECH expose the same optional search API.
    private static BiPredicate<String, String> pinyinMatcher() {
        try {
            Class<?> api = Class.forName("com.asdflj.nech.API");
            Object instance = api.getField("INSTANCE").get(null);
            Method contains = api.getMethod("contains", String.class, String.class);
            return (name, query) -> {
                try {
                    return (boolean) contains.invoke(instance, name, query);
                } catch (ReflectiveOperationException | LinkageError e) {
                    return false;
                }
            };
        } catch (ReflectiveOperationException | LinkageError e) {
            return (name, query) -> false;
        }
    }

    void search(String text) {
        query = text.trim().toLowerCase(Locale.ROOT);
        matches.clear();
        if (!filtering()) return;
        for (String id : available) {
            String name = names.getOrDefault(id, id);
            if (id.toLowerCase(Locale.ROOT).contains(query) || name.toLowerCase(Locale.ROOT).contains(query)
                    || PINYIN.test(name, query)) {
                matches.add(id);
            }
        }
    }

    boolean isHidden(String id) {
        return hidden.contains(id);
    }

    void toggle(String id) {
        if (!hidden.remove(id)) hidden.add(id);
    }

    void drop(String id, boolean left, int slot) {
        List<String> target = left ? pinned : available;
        int previous = target.indexOf(id);
        if (!left && filtering()) {
            if (previous >= 0) return;
            slot = available.size();
        }
        if (previous >= 0) {
            if (slot > previous) slot--;
            if (slot == previous) return;
            target.remove(previous);
        } else {
            (left ? available : pinned).remove(id);
        }
        target.add(slot, id);
        if (!left) customTail = true;
        search(query);
    }

    RecipeTabRules rules() {
        return new RecipeTabRules(pinned, customTail ? available : Collections.emptyList(), hidden);
    }
}
