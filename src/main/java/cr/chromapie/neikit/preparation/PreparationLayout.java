package cr.chromapie.neikit.preparation;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.item.ItemStack;
import net.minecraftforge.fluids.FluidStack;

import codechicken.nei.bookmark.BookmarkItem;
import codechicken.nei.item.ItemFluidDisplay;
import codechicken.nei.recipe.Recipe.RecipeId;
import codechicken.nei.recipe.StackInfo;
import cr.chromapie.neikit.MaterialChain;
import cr.chromapie.neikit.RecipeForms;

final class PreparationLayout {
    static final int COLUMNS = 9;

    private PreparationLayout() {}

    static List<Cell[]> build(ItemStack[] stock, int capacity, List<BookmarkItem> ingredients, List<Credit> taken) {
        return build(stock, capacity, ingredients, taken, Collections.emptyMap());
    }

    static List<Cell[]> build(ItemStack[] stock, int capacity, List<BookmarkItem> ingredients, List<Credit> taken,
            Map<Integer, Map<RecipeId, Long>> fluidUses) {
        return build(stock, capacity, ingredients, taken, fluidUses, null);
    }

    static List<Cell[]> build(ItemStack[] stock, int capacity, List<BookmarkItem> ingredients, List<Credit> taken,
            Map<Integer, Map<RecipeId, Long>> fluidUses, String machine) {
        return build(stock, Collections.emptyList(), capacity, ingredients, taken, fluidUses, machine);
    }

    static List<Cell[]> build(ItemStack[] stock, List<FluidStack> fluids, int capacity, List<BookmarkItem> ingredients,
            List<Credit> taken, Map<Integer, Map<RecipeId, Long>> fluidUses, String machine) {
        Map<RecipeId, List<Cell>> groups = new LinkedHashMap<>();
        Map<String, List<Ingredient>> variants = new HashMap<>();
        for (BookmarkItem input : ingredients) {
            if (input.recipeId == null || input.getMultiplier() <= 0) continue;
            if (machine != null && !machine.equals(input.recipeId.getHandlerName())) continue;
            groups.computeIfAbsent(input.recipeId, key -> new ArrayList<>());
            if (StackInfo.isFluidDisplayItem(input.itemStack)) continue;
            Ingredient ingredient = new Ingredient(input);
            Set<String> keys = new HashSet<>();
            if (RecipeForms.physicalIngredient(input)) {
                for (ItemStack variant : input.permutations.values()) keys.add(variant(variant));
            } else {
                keys.addAll(input.permutations.keySet());
            }
            for (String variant : keys) variants.computeIfAbsent(variant, key -> new ArrayList<>()).add(ingredient);
        }
        for (Credit credit : taken) {
            BookmarkItem stored = BookmarkItem.of(-1, credit.stack);
            allocate(stored, credit.stack.stackSize, variants.get(variant(stored)), credit.recipe, null, false);
        }

        List<Cell> loose = new ArrayList<>();
        Map<String, Integer> available = new HashMap<>();
        for (int source = 0; source < stock.length; source++) {
            ItemStack stack = stock[source];
            if (stack == null) continue;
            int amount = stack.stackSize;
            Map<RecipeId, Long> uses = fluidUses.get(source);
            if (uses != null || !variants.isEmpty()) {
                BookmarkItem stored = BookmarkItem.of(-1, stack);
                String variant = variant(stored);
                String key = materialKey(stored, variant);
                if (machine != null) available.merge(key, amount, Integer::sum);
                if (uses != null) {
                    for (Map.Entry<RecipeId, Long> use : uses.entrySet()) {
                        List<Cell> group = groups.get(use.getKey());
                        if (group == null) continue;
                        int count = (int) stored.getStackSize(use.getValue());
                        group.add(new Cell(source, stack, count, use.getKey(), variant, use.getValue()));
                        amount = Math.max(0, amount - count);
                    }
                    if (amount == 0) continue;
                }
                Map<RecipeId, Integer> portions = new LinkedHashMap<>();
                List<Ingredient> matching = variants.get(variant);
                amount = allocate(stored, amount, matching, null, portions, machine == null);
                for (Map.Entry<RecipeId, Integer> portion : portions.entrySet()) {
                    Cell cell = new Cell(source, stack, portion.getValue(), portion.getKey(), key);
                    if (machine != null) {
                        for (Ingredient input : matching) {
                            if (cell.recipe.equals(input.item.recipeId)
                                    && MaterialChain.acceptsContainer(input.item, stack)) {
                                cell.required += input.item.emptyFactor() ? 1 : input.item.getStackSize();
                            }
                        }
                    }
                    groups.get(cell.recipe).add(cell);
                }
            }
            if (amount > 0 && machine == null) loose.add(new Cell(source, stack, amount, null, null));
        }
        for (int i = 0; i < fluids.size(); i++) {
            FluidStack fluid = fluids.get(i);
            int remaining = fluid.amount;
            for (Map.Entry<RecipeId, Long> use : fluidUses.getOrDefault(stock.length + i, Collections.emptyMap()).entrySet()) {
                List<Cell> group = groups.get(use.getKey());
                if (group == null) continue;
                int amount = (int) Math.min(remaining, use.getValue());
                if (amount <= 0) continue;
                group.add(new Cell(new FluidStack(fluid, amount), use.getKey(), fluidVariant(ingredients, fluid, use.getKey())));
                remaining -= amount;
            }
            if (remaining > 0 && machine == null) loose.add(new Cell(new FluidStack(fluid, remaining), null, null));
        }

        List<Cell> cells = new ArrayList<>();
        for (List<Cell> group : groups.values()) cells.addAll(group);
        if (machine != null) {
            for (Cell cell : cells) cell.available = available.getOrDefault(cell.variant, 0);
        }
        if (machine == null) {
            cells.addAll(loose);
            while (cells.size() < capacity) cells.add(Cell.EMPTY);
        }
        List<Cell[]> pages = new ArrayList<>();
        for (int start = 0; start < cells.size() || start == 0; start += PreparationStock.PAGE_SIZE) {
            Cell[] page = new Cell[PreparationStock.PAGE_SIZE];
            int end = Math.min(start + page.length, cells.size());
            for (int i = start; i < end; i++) page[i - start] = cells.get(i);
            pages.add(page);
        }
        return pages;
    }

    private static String fluidVariant(List<BookmarkItem> ingredients, FluidStack fluid, RecipeId recipe) {
        for (BookmarkItem input : ingredients) {
            if (!recipe.equals(input.recipeId) || !StackInfo.isFluidDisplayItem(input.itemStack)) continue;
            for (Map.Entry<String, ItemStack> variant : input.permutations.entrySet()) {
                if (fluid.isFluidEqual(StackInfo.getFluid(variant.getValue()))) return materialKey(input, variant.getKey());
            }
        }
        return null;
    }

    static void taken(List<Cell[]> pages, Cell cell, int count) {
        cell.amount -= count;
        if (cell.fluidUse == 0 || cell.stack.stackSize != 1) return;
        for (Cell[] page : pages) {
            for (Cell other : page) {
                if (other != null && other.source == cell.source) other.amount = 0;
            }
        }
    }

    private static String variant(BookmarkItem stored) {
        return stored.permutations.keySet().iterator().next();
    }

    private static String variant(ItemStack stack) {
        return BookmarkItem.Builder.generatePermutations(stack).keySet().iterator().next();
    }

    static String materialKey(BookmarkItem input, String variant) {
        ItemStack stack = input.permutations.get(variant);
        if (stack == null) stack = input.itemStack;
        if (RecipeForms.filled(stack)) return RecipeForms.itemKey(stack);
        return RecipeForms.physicalIngredient(input) ? variant(stack) : variant;
    }

    private static int allocate(BookmarkItem stored, int amount, List<Ingredient> matching, RecipeId onlyRecipe,
            Map<RecipeId, Integer> portions, boolean includeSurplus) {
        if (matching == null) return amount;
        RecipeId matchingRecipe = null;
        boolean shared = false;
        for (Ingredient input : matching) {
            if (!MaterialChain.acceptsContainer(input.item, stored.itemStack)) continue;
            RecipeId recipe = input.item.recipeId;
            if (matchingRecipe == null) matchingRecipe = recipe;
            else if (!matchingRecipe.equals(recipe)) shared = true;
            if (input.remaining <= 0 || onlyRecipe != null && !onlyRecipe.equals(recipe)) continue;
            int used = (int) Math.min(amount, input.remaining);
            if (portions != null) portions.merge(recipe, used, Integer::sum);
            input.remaining -= used;
            amount -= used;
            if (amount == 0) return 0;
        }
        if (includeSurplus && matchingRecipe != null && !shared) {
            portions.merge(matchingRecipe, amount, Integer::sum);
            return 0;
        }
        return amount;
    }

    static final class Cell {
        static final Cell EMPTY = new Cell(-1, null, 0, null, null);
        final int source;
        final ItemStack stack;
        int amount;
        long required;
        int available;
        final RecipeId recipe;
        final String variant;
        final long fluidUse;
        final FluidStack fluid;

        Cell(int source, ItemStack stack, int amount, RecipeId recipe, String variant) {
            this(source, stack, amount, recipe, variant, 0);
        }

        Cell(int source, ItemStack stack, int amount, RecipeId recipe, String variant, long fluidUse) {
            this(source, stack, amount, recipe, variant, fluidUse, null);
        }

        Cell(FluidStack fluid, RecipeId recipe, String variant) {
            this(-1, ItemFluidDisplay.createStack(fluid), 1, recipe, variant, fluid.amount, fluid);
        }

        private Cell(int source, ItemStack stack, int amount, RecipeId recipe, String variant, long fluidUse, FluidStack fluid) {
            this.source = source;
            this.stack = stack;
            this.amount = amount;
            this.recipe = recipe;
            this.variant = variant;
            this.fluidUse = fluidUse;
            this.fluid = fluid;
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
        final BookmarkItem item;
        long remaining;

        Ingredient(BookmarkItem input) {
            item = input;
            remaining = input.emptyFactor() ? 1 : input.getStackSize();
        }
    }
}
