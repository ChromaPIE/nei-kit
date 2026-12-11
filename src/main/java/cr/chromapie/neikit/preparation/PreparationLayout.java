package cr.chromapie.neikit.preparation;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.item.ItemStack;

import codechicken.nei.bookmark.BookmarkItem;
import codechicken.nei.recipe.Recipe.RecipeId;

final class PreparationLayout {
    static final int COLUMNS = 9;

    private PreparationLayout() {}

    static List<Cell[]> build(ItemStack[] stock, int capacity, List<BookmarkItem> ingredients, List<Credit> taken) {
        Map<RecipeId, List<Cell>> groups = new LinkedHashMap<>();
        Map<String, List<Ingredient>> variants = new HashMap<>();
        for (BookmarkItem input : ingredients) {
            if (input.recipeId == null || input.getMultiplier() <= 0) continue;
            Ingredient ingredient = new Ingredient(input);
            groups.computeIfAbsent(input.recipeId, key -> new ArrayList<>());
            for (String variant : input.permutations.keySet()) {
                variants.computeIfAbsent(variant, key -> new ArrayList<>()).add(ingredient);
            }
        }
        for (Credit credit : taken) {
            allocate(credit.stack, variants, credit.recipe, null);
        }

        List<Cell> loose = new ArrayList<>();
        for (int source = 0; source < stock.length; source++) {
            ItemStack stack = stock[source];
            if (stack == null) continue;
            Map<RecipeId, Integer> portions = new LinkedHashMap<>();
            int amount = allocate(stack, variants, null, portions);
            for (Map.Entry<RecipeId, Integer> portion : portions.entrySet()) {
                groups.get(portion.getKey()).add(new Cell(source, stack, portion.getValue(), portion.getKey()));
            }
            if (amount > 0) loose.add(new Cell(source, stack, amount, null));
        }

        List<Cell> cells = new ArrayList<>();
        for (List<Cell> group : groups.values()) cells.addAll(group);
        cells.addAll(loose);
        while (cells.size() < capacity) cells.add(Cell.EMPTY);
        List<Cell[]> pages = new ArrayList<>();
        for (int start = 0; start < cells.size() || start == 0; start += PreparationStock.PAGE_SIZE) {
            Cell[] page = new Cell[PreparationStock.PAGE_SIZE];
            int end = Math.min(start + page.length, cells.size());
            for (int i = start; i < end; i++) page[i - start] = cells.get(i);
            pages.add(page);
        }
        return pages;
    }

    private static int allocate(ItemStack stack, Map<String, List<Ingredient>> variants, RecipeId onlyRecipe,
            Map<RecipeId, Integer> portions) {
        int amount = stack.stackSize;
        if (variants.isEmpty()) return amount;
        BookmarkItem stored = BookmarkItem.of(-1, stack);
        int units = stored.fluidCellAmount;
        RecipeId matchingRecipe = null;
        boolean shared = false;
        for (String variant : stored.permutations.keySet()) {
            for (Ingredient input : variants.getOrDefault(variant, Collections.emptyList())) {
                if (portions != null) {
                    if (matchingRecipe == null) matchingRecipe = input.recipe;
                    else if (!matchingRecipe.equals(input.recipe)) shared = true;
                }
                if (input.remaining <= 0 || onlyRecipe != null && !onlyRecipe.equals(input.recipe)) continue;
                int used = (int) Math.min(amount, 1 + (input.remaining - 1) / units);
                if (portions != null) portions.merge(input.recipe, used, Integer::sum);
                input.remaining -= (long) used * units;
                amount -= used;
                if (amount == 0) return 0;
            }
        }
        if (portions != null && matchingRecipe != null && !shared) {
            portions.merge(matchingRecipe, amount, Integer::sum);
            return 0;
        }
        return amount;
    }

    static final class Cell {
        static final Cell EMPTY = new Cell(-1, null, 0, null);
        final int source;
        final ItemStack stack;
        int amount;
        final RecipeId recipe;

        Cell(int source, ItemStack stack, int amount, RecipeId recipe) {
            this.source = source;
            this.stack = stack;
            this.amount = amount;
            this.recipe = recipe;
        }
    }

    static final class Credit {
        final RecipeId recipe;
        final ItemStack stack;

        Credit(RecipeId recipe, ItemStack stack) {
            this.recipe = recipe;
            this.stack = stack;
        }
    }

    private static final class Ingredient {
        final RecipeId recipe;
        long remaining;

        Ingredient(BookmarkItem input) {
            recipe = input.recipeId;
            remaining = input.emptyFactor() ? input.fluidCellAmount : input.getAmount();
        }
    }
}
