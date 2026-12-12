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
import codechicken.nei.recipe.chain.RecipeChainMath;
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
        checkFinalRecipeMaterials();
        checkStepOutputs();
        System.out.println("13 preparation layout checks passed");
    }

    private static void checkStepOutputs() {
        ItemStack iron = new ItemStack(Items.iron_ingot);
        ItemStack bucket = new ItemStack(Items.bucket);
        ItemStack cart = new ItemStack(Items.minecart);
        RecipeId first = recipe(bucket, iron);
        RecipeId last = recipe(null, bucket);
        List<BookmarkItem> chain = Arrays.asList(result(first, iron), result(first, bucket), ingredient(first, iron, 3),
                result(last, cart), ingredient(last, bucket, 1));
        PreparationReadiness.Demand demand = new PreparationReadiness.Demand(chain, Collections.emptySet());
        ItemStack icon = demand.steps.get(first).result;
        check(StockMoves.sameItem(icon, bucket) && icon.stackSize == 1 && first.getResult().stackSize == 0,
                "The badge uses one primary output and preserves NEI's recipe identity");
        check(StockMoves.sameItem(demand.steps.get(last).result, cart),
                "A recipe without an output in its ID uses the tree's result");
    }

    private static void checkFinalRecipeMaterials() {
        ItemStack iron = new ItemStack(Items.iron_ingot);
        ItemStack component = new ItemStack(Items.bucket);
        ItemStack tool = new ItemStack(Items.stick);
        ItemStack result = new ItemStack(Items.minecart);
        RecipeId first = recipe(component, iron);
        RecipeId last = recipe(result, component, tool);
        List<BookmarkItem> chain = Arrays.asList(result(first, component), ingredient(first, iron, 3),
                result(last, result), ingredient(last, component, 1), ingredient(last, tool, 0));
        List<BookmarkItem> ingredients = RecipeChainMath.of(chain, Collections.emptySet()).refresh().recipeIngredients;
        ItemStack[] stored = { component, tool };
        List<PreparationLayout.Credit> taken = Collections.singletonList(new PreparationLayout.Credit(last, component));
        Cell[] page = PreparationLayout.build(stored, 27, ingredients, taken).get(0);
        check(last.equals(page[0].recipe), "Restaged components keep the target recipe after its share was withdrawn");
        check(last.equals(page[1].recipe), "Nonconsumed inputs belong to the final recipe");
    }

    private static RecipeId recipe(ItemStack result, ItemStack... inputs) {
        return RecipeId.of(result, "crafting", Arrays.asList(inputs));
    }

    private static BookmarkItem ingredient(RecipeId recipe, ItemStack stack, int count) {
        return BookmarkItem.builder(0, stack).recipeId(recipe).type(BookmarkItemType.INGREDIENT)
                .factor(count).multiplier(1).permutations(BookmarkItem.Builder.generatePermutations(stack)).build();
    }

    private static BookmarkItem result(RecipeId recipe, ItemStack stack) {
        return BookmarkItem.builder(0, stack).recipeId(recipe).type(BookmarkItemType.RESULT)
                .factor(1).multiplier(1).permutations(BookmarkItem.Builder.generatePermutations(stack)).build();
    }

    private static void check(boolean passed, String description) {
        if (!passed) throw new AssertionError(description);
    }
}
