package cr.chromapie.neikit.preparation;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;

import codechicken.nei.bookmark.BookmarkItem;
import codechicken.nei.bookmark.BookmarkItem.BookmarkItemType;
import codechicken.nei.recipe.Recipe.RecipeId;
import cr.chromapie.neikit.preparation.PreparationLayout.Cell;

public final class PreparationLayoutChecks {
    private PreparationLayoutChecks() {}

    public static void run() {
        ItemStack iron = new ItemStack(Items.iron_ingot);
        ItemStack coal = new ItemStack(Items.coal);
        RecipeId first = recipe(new ItemStack(Items.bucket), iron);
        RecipeId second = recipe(new ItemStack(Items.minecart), iron, coal);
        List<BookmarkItem> ingredients = Arrays.asList(ingredient(first, iron, 4), ingredient(second, iron, 7),
                ingredient(second, coal, 9));
        ItemStack[] stored = new ItemStack[11];
        stored[0] = new ItemStack(Items.stick);
        stored[1] = StockMoves.copyWithCount(iron, 12);
        Arrays.fill(stored, 2, stored.length, coal);

        Cell[] page = PreparationLayout.build(stored, 27, ingredients, Collections.emptyList()).get(0);
        check(page[0].source == 1 && page[0].amount == 4 && first.equals(page[0].recipe),
                "The first recipe starts with its share of the iron");
        check(page[1].source == 1 && page[1].amount == 7 && second.equals(page[1].recipe),
                "The next recipe starts immediately with its own iron");
        check(page[8].source == 8 && page[9].source == 9 && second.equals(page[8].recipe)
                        && second.equals(page[9].recipe),
                "A recipe continues across the end of the row");
        check(page[11].source == 0 && page[12].source == 1 && page[12].amount == 1 && page[12].recipe == null,
                "Unassigned stock follows the recipe groups");

        stored[1] = StockMoves.copyWithCount(iron, 8);
        page = PreparationLayout.build(stored, 27, ingredients,
                Collections.singletonList(new PreparationLayout.Credit(first, StockMoves.copyWithCount(iron, 4))))
                .get(0);
        check(page[0].source == 1 && page[0].amount == 7 && second.equals(page[0].recipe),
                "Taking the first share leaves the second assigned to its original recipe");

        ItemStack[] full = new ItemStack[PreparationStock.PAGE_SIZE];
        Arrays.fill(full, new ItemStack(Items.stick));
        full[0] = StockMoves.copyWithCount(iron, 12);
        List<Cell[]> pages = PreparationLayout.build(full, full.length, ingredients, Collections.emptyList());
        check(pages.size() == 2 && pages.get(1)[0].source == 52 && pages.get(1)[1].source == 53,
                "Split stacks can extend a full inventory onto the next page");

        PreparationStock stock = new PreparationStock();
        stock.expansion.setInventorySlotContents(0, new ItemStack(Blocks.chest, PreparationStock.CHESTS));
        stock.store(StockMoves.copyWithCount(iron, 4));
        pages = PreparationLayout.build(stock.slots(), stock.capacity(), ingredients, Collections.emptyList());
        check(pages.size() == 16, "Thirty-two chests provide sixteen pages");
        stock.store(StockMoves.copyWithCount(iron, 7));
        pages = PreparationLayout.build(stock.slots(), stock.capacity(), ingredients, Collections.emptyList());
        check(stock.used() == 1 && pages.size() == 16,
                "Splitting one physical stack after a transfer does not create an empty seventeenth page");
        check(pages.get(0)[0].amount == 4 && pages.get(0)[1].amount == 7,
                "Both recipe shares are still visible after the transfer");
        System.out.println("9 preparation layout checks passed");
    }

    private static RecipeId recipe(ItemStack result, ItemStack... inputs) {
        return RecipeId.of(result, "crafting", Arrays.asList(inputs));
    }

    private static BookmarkItem ingredient(RecipeId recipe, ItemStack stack, int count) {
        return BookmarkItem.builder(0, stack).recipeId(recipe).type(BookmarkItemType.INGREDIENT)
                .factor(count).multiplier(1).permutations(BookmarkItem.Builder.generatePermutations(stack)).build();
    }

    private static void check(boolean passed, String description) {
        if (!passed) throw new AssertionError(description);
    }
}
