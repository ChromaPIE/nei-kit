package cr.chromapie.neikit.preparation;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraftforge.fluids.FluidContainerRegistry;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.ItemFluidContainer;

import codechicken.nei.ItemStackAmount;
import codechicken.nei.bookmark.BookmarkItem;
import codechicken.nei.bookmark.BookmarkItem.BookmarkItemType;
import codechicken.nei.item.ItemFluidDisplay;
import codechicken.nei.recipe.Recipe.RecipeId;
import cr.chromapie.neikit.MachineFluids;
import cr.chromapie.neikit.preparation.PreparationLayout.Cell;
import cr.chromapie.neikit.preparation.PreparationReadiness.Demand;
import cr.chromapie.neikit.preparation.PreparationReadiness.MaterialStatus;
import cr.chromapie.neikit.preparation.PreparationReadiness.Step;

public final class PreparationLayoutChecks {
    private static int checks;

    private PreparationLayoutChecks() {}

    public static void run() {
        ItemStack iron = new ItemStack(Items.iron_ingot);
        ItemStack coal = new ItemStack(Items.coal);
        ItemStack[] inventory = new ItemStack[37];
        Arrays.fill(inventory, 0, 36, coal);
        check(StockMoves.playerRoom(inventory, iron, 64) == 0
                && !StockMoves.storeInPlayer(inventory, iron, 64) && inventory[36] == null,
                "An empty Backhand offhand cannot receive overflow");
        inventory[36] = iron;
        inventory[35] = null;
        check(StockMoves.playerRoom(inventory, iron, 64) == 64
                && StockMoves.storeInPlayer(inventory, iron, 64)
                && StockMoves.sameItem(inventory[35], iron) && inventory[36] == iron && iron.stackSize == 1,
                "The last backpack slot receives items even when the offhand holds a matching stack");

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
        checkStepShortages();
        checkAlternatives();
        checkSharedIntermediate();
        checkFluidContainers();
        System.out.println(checks + " preparation checks passed");
    }

    private static void checkStepOutputs() {
        ItemStack iron = new ItemStack(Items.iron_ingot);
        ItemStack bucket = new ItemStack(Items.bucket);
        ItemStack cart = new ItemStack(Items.minecart);
        RecipeId first = recipe(bucket, iron);
        RecipeId last = recipe(null, bucket);
        List<BookmarkItem> chain = Arrays.asList(result(first, new ItemStack(Items.gold_nugget)), result(first, bucket),
                ingredient(first, iron, 3), result(last, cart), ingredient(last, bucket, 1));
        Demand demand = new Demand(chain, Collections.emptySet());
        ItemStack icon = demand.steps.get(first).result;
        check(StockMoves.sameItem(icon, bucket) && icon.stackSize == 1 && first.getResult().stackSize == 0,
                "The badge uses one primary output and preserves NEI's recipe identity");
        check(StockMoves.sameItem(demand.steps.get(last).result, cart),
                "A recipe without an output in its ID uses the tree's result");
    }

    private static void checkStepShortages() {
        ItemStack iron = new ItemStack(Items.iron_ingot);
        ItemStack coal = new ItemStack(Items.coal);
        ItemStack bucket = new ItemStack(Items.bucket);
        ItemStack cart = new ItemStack(Items.minecart);
        RecipeId first = recipe(bucket, iron);
        RecipeId last = recipe(cart, iron, bucket, coal);
        List<BookmarkItem> chain = Arrays.asList(result(first, bucket), ingredient(first, iron, 3), result(last, cart),
                ingredient(last, iron, 5), ingredient(last, bucket, 1), ingredient(last, coal, 4));
        Demand demand = new Demand(chain, Collections.emptySet());
        ItemStack[] staged = { StockMoves.copyWithCount(iron, 6), coal };
        Cell[] page = PreparationLayout.build(staged, 27, demand.recipeIngredients, Collections.emptyList()).get(0);
        ItemStackAmount combined = ItemStackAmount.of(Arrays.asList(staged));
        demand.count(combined, Collections.emptyList(), MachineFluids.EMPTY, Collections.emptyList());
        Step component = demand.steps.get(page[0].recipe);
        Step target = demand.steps.get(page[1].recipe);
        check(component.missing(page[0].variant) == 2 && target.missing(page[1].variant) == 0,
                "Shared iron is counted once in NEI's processing order and reported per step");
        check(component.color(page[0].variant) != target.color(page[1].variant),
                "Two shares of the same physical stack can have different readiness colors");
        String bucketId = variant(bucket);
        check(target.missing(page[2].variant) == 3 && target.missing(bucketId) == 1,
                "The target is short three coal and one uncrafted bucket, excluding the bucket's raw inputs");
        check(target.materialStatus(page[1].variant) == MaterialStatus.BASE
                        && target.materialStatus(bucketId) == MaterialStatus.MISSING,
                "Raw iron and a bucket with missing inputs have distinct statuses within the same step");
        combined.add(StockMoves.copyWithCount(iron, 2));
        demand.count(combined, Collections.emptyList(), MachineFluids.EMPTY, Collections.emptyList());
        check(target.missing(bucketId) == 1 && target.materialStatus(bucketId) == MaterialStatus.READY
                        && target.missing(page[2].variant) == 3,
                "The bucket's inputs are ready even though the bucket and the target's coal are missing");
        combined.add(bucket);
        combined.add(StockMoves.copyWithCount(coal, 3));
        demand.count(combined, Collections.emptyList(), MachineFluids.EMPTY, Collections.emptyList());
        check(target.missing(bucketId) == 0 && target.materialStatus(bucketId) == MaterialStatus.READY
                        && target.missing(page[2].variant) == 0 && component.color(page[0].variant) == 0,
                "An owned intermediate keeps its recipe link when its inputs are no longer needed");
        demand.count(ItemStackAmount.of(Arrays.asList(staged)), Collections.emptyList(), MachineFluids.EMPTY, Collections.emptyList());
        check(target.materialStatus(bucketId) == MaterialStatus.MISSING && component.missing(page[0].variant) == 2,
                "Consuming inventory restores shortages without accumulating the previous calculation");
    }

    private static void checkAlternatives() {
        ItemStack coal = new ItemStack(Items.coal);
        ItemStack charcoal = new ItemStack(Items.coal, 1, 1);
        ItemStack torch = new ItemStack(Blocks.torch);
        RecipeId recipe = recipe(torch, coal);
        Map<String, ItemStack> fuels = new HashMap<>(BookmarkItem.Builder.generatePermutations(coal));
        fuels.putAll(BookmarkItem.Builder.generatePermutations(charcoal));
        BookmarkItem fuel = BookmarkItem.builder(ingredient(recipe, coal, 6)).permutations(fuels).build();
        ItemStack log = new ItemStack(Blocks.log);
        RecipeId kiln = recipe(charcoal, log);
        Demand demand = new Demand(Arrays.asList(result(recipe, torch), fuel, result(kiln, charcoal),
                ingredient(kiln, log, 1)), Collections.emptySet());
        ItemStack[] staged = { coal, charcoal };
        demand.count(ItemStackAmount.of(Arrays.asList(staged)), Collections.emptyList(), MachineFluids.EMPTY, Collections.emptyList());
        Step step = demand.steps.get(recipe);
        Cell[] page = PreparationLayout.build(staged, 27, demand.recipeIngredients, Collections.emptyList()).get(0);
        check(step.missing(page[0].variant) == 4 && step.missing(page[1].variant) == 4,
                "Alternative ingredients share the same shortage");
        check(step.materialStatus(page[0].variant) == MaterialStatus.BASE
                        && step.materialStatus(page[1].variant) == MaterialStatus.MISSING,
                "Only charcoal has a production recipe in this tree, even though coal can replace it");
    }

    private static void checkSharedIntermediate() {
        ItemStack iron = new ItemStack(Items.iron_ingot);
        ItemStack bucket = new ItemStack(Items.bucket);
        ItemStack cart = new ItemStack(Items.minecart);
        ItemStack hopper = new ItemStack(Blocks.hopper);
        RecipeId common = recipe(bucket, iron);
        RecipeId first = recipe(cart, bucket);
        RecipeId second = recipe(hopper, bucket, cart);
        Demand demand = new Demand(Arrays.asList(result(common, bucket), ingredient(common, iron, 3),
                result(first, cart), ingredient(first, bucket, 1), result(second, hopper), ingredient(second, bucket, 1),
                ingredient(second, cart, 1)), Collections.emptySet());
        demand.count(ItemStackAmount.of(Collections.singletonList(iron)), Collections.emptyList(), MachineFluids.EMPTY, Collections.emptyList());
        check(demand.steps.get(common).missing(variant(iron)) == 5,
                "Two paths to the same intermediate share the available iron");
        check(demand.steps.get(first).materialStatus(variant(bucket)) == MaterialStatus.MISSING
                        && demand.steps.get(second).materialStatus(variant(bucket)) == MaterialStatus.MISSING,
                "Both consumers report the same producer's readiness");
        demand.count(ItemStackAmount.of(Collections.singletonList(StockMoves.copyWithCount(iron, 6))), Collections.emptyList(), MachineFluids.EMPTY, Collections.emptyList());
        check(demand.steps.get(second).materialStatus(variant(bucket)) == MaterialStatus.READY
                        && demand.steps.get(second).materialStatus(variant(cart)) == MaterialStatus.MISSING,
                "A step reports the readiness of its direct inputs even when deeper inputs are ready");
    }

    private static void checkFluidContainers() {
        ItemStack water = new ItemStack(Items.water_bucket);
        ItemStack output = new ItemStack(Blocks.ice);
        RecipeId recipe = recipe(output, water);
        BookmarkItem input = ingredient(recipe, water, 3);
        Demand demand = new Demand(Arrays.asList(result(recipe, output), input), Collections.emptySet());
        demand.count(ItemStackAmount.of(Collections.singletonList(water)), Collections.emptyList(), MachineFluids.EMPTY, Collections.emptyList());
        Step step = demand.steps.get(recipe);
        check(input.fluidCellAmount == 1000 && step.missing(PreparationLayout.materialKey(input, variant(water))) == 2,
                "Missing water buckets are counted as containers instead of millibuckets");
    }

    public static void checkFluidShares(ItemStack can, MachineFluids fluids) {
        ItemStack water = ItemFluidDisplay.createStack(FluidRegistry.WATER, 1);
        ItemStack iron = new ItemStack(Items.iron_ingot);
        Item cell = new ItemFluidContainer(0, 1000);
        Item.itemRegistry.addObject(23101, "neikit:test_cell", cell);
        ItemStack filledCell = new ItemStack(cell);
        FluidContainerRegistry.registerFluidContainer(new FluidStack(FluidRegistry.WATER, 1000), filledCell,
                new ItemStack(cell, 1, 1));
        ItemStack ice = new ItemStack(Blocks.ice);
        ItemStack snow = new ItemStack(Blocks.snow);
        RecipeId first = RecipeId.of(ice, "mixer", Collections.singletonList(water));
        RecipeId second = RecipeId.of(snow, "mixer", Arrays.asList(iron, water));
        List<BookmarkItem> chain = Arrays.asList(result(first, ice), ingredient(first, water, 600),
                result(second, snow), ingredient(second, iron, 1), ingredient(second, water, 1100));
        Demand demand = new Demand(chain, Collections.emptySet());
        List<BookmarkItem> definition = Arrays.asList(chain.get(1), chain.get(3), chain.get(4));
        ItemStack[] staged = { can };
        demand.count(new ItemStackAmount(), Arrays.asList(staged), MachineFluids.EMPTY, Collections.emptyList());
        List<Cell[]> pages = PreparationLayout.build(staged, 27, definition, Collections.emptyList(), demand.fluidUses);
        Cell[] page = pages.get(0);
        check(page[0].source == 0 && page[1].source == 0 && page[0].fluidUse == 600 && page[1].fluidUse == 1100,
                "A shared canister displays the actual fluid amount for each recipe");
        PreparationLayout.taken(pages, page[1], 1);
        check(page[0].amount == 0 && page[1].amount == 0 && can.stackSize == 1,
                "Taking the second reference clears both views without modifying the physical stack");
        demand.count(new ItemStackAmount(), Arrays.asList(staged), fluids, Collections.emptyList());
        check(demand.fluidUses.get(0).values().stream().mapToLong(Long::longValue).sum() == 200,
                "A tank supplying 1500 mB leaves only 200 mB assigned to the canister");
        staged[0] = StockMoves.copyWithCount(filledCell, 3);
        demand.count(new ItemStackAmount(), Arrays.asList(staged), MachineFluids.EMPTY, Collections.emptyList());
        pages = PreparationLayout.build(staged, 27, definition, Collections.emptyList(), demand.fluidUses);
        page = pages.get(0);
        check(page[0].amount == 1 && page[0].fluidUse == 600 && page[1].amount == 2 && page[1].fluidUse == 1100,
                "Fixed containers form separate whole stacks for the two steps");
        PreparationLayout.taken(pages, page[0], 1);
        check(page[0].amount == 0 && page[1].amount == 2, "Taking a fixed share preserves the other stack");
        ItemStack withdrawn = StockMoves.copyWithCount(filledCell, 2);
        List<PreparationLayout.Credit> taken = Collections.singletonList(new PreparationLayout.Credit(second, withdrawn));
        demand.count(ItemStackAmount.of(Collections.singletonList(withdrawn)), Collections.singletonList(filledCell),
                MachineFluids.EMPTY, taken);
        check(demand.fluidUses.get(0).equals(Collections.singletonMap(first, 600L)),
                "The remaining cell stays with the first recipe after withdrawing the second recipe's two cells");
        demand = new Demand(chain.subList(2, 5), Collections.emptySet());
        staged[0] = filledCell;
        demand.count(new ItemStackAmount(), Arrays.asList(staged), MachineFluids.EMPTY, Collections.emptyList());
        Step step = demand.steps.get(second);
        check(step.missing(variant(filledCell)) == 100, "Missing fluid is measured in mB after assigning the last unit");

        RecipeId mixed = recipe(ice, water, filledCell);
        List<BookmarkItem> ingredients = Arrays.asList(ingredient(mixed, water, 1500), ingredient(mixed, filledCell, 1));
        demand = new Demand(Arrays.asList(result(mixed, ice), ingredients.get(0), ingredients.get(1)), Collections.emptySet());
        staged[0] = StockMoves.copyWithCount(filledCell, 2);
        demand.count(new ItemStackAmount(), Arrays.asList(staged), MachineFluids.EMPTY, Collections.emptyList());
        page = PreparationLayout.build(staged, 27, ingredients, Collections.emptyList(), demand.fluidUses).get(0);
        step = demand.steps.get(mixed);
        check(page[0].fluidUse == 1000 && step.missing(page[0].variant) == 500
                        && page[1].fluidUse == 0 && step.missing(page[1].variant) == 0,
                "A physical cell and tank water in the same recipe retain separate counts and units");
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
        Demand demand = new Demand(chain, Collections.emptySet());
        ItemStack[] stored = { component, tool };
        List<PreparationLayout.Credit> taken = Collections.singletonList(new PreparationLayout.Credit(last, component));
        Cell[] page = PreparationLayout.build(stored, 27, demand.recipeIngredients, taken).get(0);
        check(last.equals(page[0].recipe), "Restaged components keep the target recipe after its share was withdrawn");
        check(last.equals(page[1].recipe), "Nonconsumed inputs belong to the final recipe");
        demand.count(ItemStackAmount.of(Arrays.asList(stored)), Collections.emptyList(), MachineFluids.EMPTY, Collections.emptyList());
        Step target = demand.steps.get(last);
        check(target.materialStatus(page[0].variant) == MaterialStatus.READY
                        && target.materialStatus(page[1].variant) == MaterialStatus.BASE,
                "Only the restaged component has a recipe when both it and a nonconsumed tool are on hand");
    }

    private static RecipeId recipe(ItemStack result, ItemStack... inputs) {
        return RecipeId.of(result, "crafting", Arrays.asList(inputs));
    }

    private static String variant(ItemStack stack) {
        return BookmarkItem.Builder.generatePermutations(stack).keySet().iterator().next();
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
        checks++;
    }
}
