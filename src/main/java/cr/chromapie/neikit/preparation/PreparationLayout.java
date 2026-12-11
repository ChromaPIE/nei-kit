package cr.chromapie.neikit.preparation;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.item.ItemStack;

import codechicken.nei.bookmark.BookmarkItem;
import codechicken.nei.recipe.Recipe.RecipeId;

final class PreparationLayout {
    static final int COLUMNS = 9;
    static final int ROWS = PreparationStock.PAGE_SIZE / COLUMNS;

    private PreparationLayout() {}

    static List<Page> build(ItemStack[] stock, int capacity, List<BookmarkItem> ingredients) {
        Map<RecipeId, List<Integer>> groups = new LinkedHashMap<>();
        Map<String, List<BookmarkItem>> variants = new HashMap<>();
        Map<BookmarkItem, Long> remaining = new IdentityHashMap<>();
        for (BookmarkItem input : ingredients) {
            if (input.recipeId == null || input.emptyFactor()) continue;
            groups.computeIfAbsent(input.recipeId, key -> new ArrayList<>());
            remaining.put(input, input.getStackSize());
            for (String key : input.permutations.keySet()) {
                variants.computeIfAbsent(key, ignored -> new ArrayList<>()).add(input);
            }
        }

        List<Integer> loose = new ArrayList<>();
        int occupied = 0;
        for (int index = 0; index < stock.length; index++) {
            ItemStack stack = stock[index];
            if (stack == null) continue;
            occupied++;
            RecipeId recipe = assign(stack, variants, remaining);
            (recipe == null ? loose : groups.get(recipe)).add(index);
        }

        List<Page> pages = new ArrayList<>();
        pages.add(new Page());
        int cell = 0;
        for (Map.Entry<RecipeId, List<Integer>> group : groups.entrySet()) {
            if (group.getValue().isEmpty()) continue;
            for (int slot : group.getValue()) {
                if (cell % COLUMNS == 0) {
                    pageAt(pages, cell).recipes[cell % PreparationStock.PAGE_SIZE / COLUMNS] = group.getKey();
                    cell++;
                }
                pageAt(pages, cell).slots[cell++ % PreparationStock.PAGE_SIZE] = slot;
            }
            cell = (cell + COLUMNS - 1) / COLUMNS * COLUMNS;
        }
        for (int slot : loose) {
            pageAt(pages, cell).slots[cell++ % PreparationStock.PAGE_SIZE] = slot;
        }
        int empty = capacity - occupied;
        for (int index = 0; index < stock.length && empty > 0; index++) {
            if (stock[index] == null) {
                pageAt(pages, cell).slots[cell++ % PreparationStock.PAGE_SIZE] = index;
                empty--;
            }
        }
        return pages;
    }

    private static RecipeId assign(ItemStack stack, Map<String, List<BookmarkItem>> variants,
            Map<BookmarkItem, Long> remaining) {
        if (variants.isEmpty()) return null;
        Set<BookmarkItem> matches = new LinkedHashSet<>();
        for (String key : BookmarkItem.of(-1, stack).permutations.keySet()) {
            List<BookmarkItem> inputs = variants.get(key);
            if (inputs != null) matches.addAll(inputs);
        }
        RecipeId first = null;
        int amount = stack.stackSize;
        RecipeId assigned = null;
        // A shared stack can help several recipes, but it has only one clickable slot.
        for (BookmarkItem match : matches) {
            if (first == null) first = match.recipeId;
            long needed = remaining.get(match);
            if (needed <= 0) continue;
            if (assigned == null) assigned = match.recipeId;
            int used = (int) Math.min(needed, amount);
            remaining.put(match, needed - used);
            amount -= used;
            if (amount <= 0) break;
        }
        return assigned == null ? first : assigned;
    }

    private static Page pageAt(List<Page> pages, int cell) {
        int index = cell / PreparationStock.PAGE_SIZE;
        if (index == pages.size()) pages.add(new Page());
        return pages.get(index);
    }

    static final class Page {
        final int[] slots = new int[PreparationStock.PAGE_SIZE];
        final RecipeId[] recipes = new RecipeId[ROWS];

        Page() {
            Arrays.fill(slots, -1);
        }
    }
}
