package cr.chromapie.neikit.preparation;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.InventoryBasic;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.inventory.Slot;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.ShapedRecipes;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.fluids.FluidContainerRegistry;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.ItemFluidContainer;
import net.minecraftforge.oredict.OreDictionary;

import codechicken.nei.ItemStackAmount;
import codechicken.nei.PositionedStack;
import codechicken.nei.bookmark.BookmarkItem;
import codechicken.nei.bookmark.BookmarkItem.BookmarkItemType;
import codechicken.nei.item.ItemFluidDisplay;
import codechicken.nei.recipe.GuiOverlayButton.ItemOverlayState;
import codechicken.nei.recipe.Recipe.RecipeId;
import codechicken.nei.recipe.chain.RecipeChainMath;
import cpw.mods.fml.relauncher.FMLRelaunchLog;
import cpw.mods.fml.relauncher.ReflectionHelper;
import cpw.mods.fml.relauncher.Side;
import cr.chromapie.neikit.MachineFluids;
import cr.chromapie.neikit.preparation.PreparationLayout.Cell;
import cr.chromapie.neikit.preparation.PreparationReadiness.Demand;
import cr.chromapie.neikit.preparation.PreparationReadiness.MaterialStatus;
import cr.chromapie.neikit.preparation.PreparationReadiness.Step;
import ganymedes01.etfuturum.inventory.ContainerChestGeneric;

public final class PreparationLayoutChecks {
    private static int checks;

    private PreparationLayoutChecks() {}

    private static void checkBarrel() {
        Container barrel = new ContainerChestGeneric();
        check(PreparationSources.supports(barrel, "codechicken.nei.DefaultBookmarkContainerHandler"),
                "NEI default barrel pulls route through preparation");
        check(!PreparationSources.supports(barrel, "unknown"), "Unknown barrel handlers retain their own routing");
        Predicate<Slot> storage = PreparationSources.storageSlots(barrel);
        InventoryBasic contents = new InventoryBasic("barrel", false, 27);
        check(storage != null && storage.test(new Slot(contents, 0, 0, 0)),
                "The server can extract barrel storage slots");
        check(!storage.test(new Slot(new InventoryPlayer(null), 0, 0, 0)),
                "Barrel pulls never extract player slots");
    }

    public static void run() {
        checkBarrel();
        checkReorder();
        ItemStack iron = new ItemStack(Items.iron_ingot);
        ItemStack coal = new ItemStack(Items.coal);
        ItemStack[] staged = {iron, coal};
        check(!PreparationStock.planBatch(staged.clone(), new ItemStack[1], 64, Arrays.asList(iron, coal))
                && staged[0] == iron && iron.stackSize == 1, "A full backpack leaves both real stacks intact");
        check(!PreparationStock.planBatch(staged.clone(), new ItemStack[2], 64, Arrays.asList(iron, iron)),
                "Overlapping requests cannot spend staged items twice");
        ItemStack[] bag = new ItemStack[2];
        check(PreparationStock.planBatch(staged, bag, 64, Arrays.asList(iron, coal))
                && staged[0] == null && staged[1] == null && StockMoves.sameItem(bag[0], iron)
                && StockMoves.sameItem(bag[1], coal), "A complete batch moves both inputs");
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

        Cell[] filtered = PreparationLayout.build(stored, 27, ingredients, Collections.emptyList(),
                Collections.emptyMap(), first.getHandlerName()).get(0);
        check(filtered[0].amount == 4 && filtered[1].amount == 7 && filtered[11] == null,
                "Machine filtering retains assigned shares and hides loose stock");

        RecipeId press = RecipeId.of(new ItemStack(Items.minecart), "press", Arrays.asList(iron, coal));
        List<BookmarkItem> mixed = Arrays.asList(ingredient(first, iron, 4), ingredient(press, iron, 7),
                ingredient(press, coal, 9));
        stored[1] = StockMoves.copyWithCount(iron, 11);
        Cell[] pressPage = PreparationLayout.build(stored, 27, mixed, Collections.emptyList(),
                Collections.emptyMap(), "press").get(0);
        check(press.equals(pressPage[0].recipe) && pressPage[0].source == 1 && pressPage[1].source == 2
                && pressPage[10] == null, "Filtering before allocation exposes shared inputs to the selected machine");
        check(pressPage[0].amount == 7 && pressPage[0].required == 7 && pressPage[0].available == 11,
                "The selected recipe shows only its share alongside total stock");
        Cell[] craftingPage = PreparationLayout.build(stored, 27, mixed, Collections.emptyList(),
                Collections.emptyMap(), "crafting").get(0);
        check(first.equals(craftingPage[0].recipe) && craftingPage[0].amount == 4
                && craftingPage[0].available == 11 && craftingPage[1] == null,
                "Switching machines hides inputs unique to the previous machine");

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
        checkChainInventory();
        checkRepeatedIngredients();
        checkTerminalIngredients();
        checkFinalRecipeMaterials();
        checkStepOutputs();
        checkStepShortages();
        checkAlternatives();
        checkSharedIntermediate();
        checkFluidContainers();
        checkNativeFluids();
        System.out.println(checks + " preparation checks passed");
    }

    private static void checkNativeFluids() {
        PreparationStock stock = new PreparationStock();
        stock.expansion.setInventorySlotContents(0, new ItemStack(Blocks.chest));
        FluidStack first = new FluidStack(FluidRegistry.WATER, 1000, new NBTTagCompound());
        first.tag.setInteger("grade", 1);
        FluidStack second = first.copy();
        second.tag.setInteger("grade", 2);
        stock.changeFluid(first, 64_001);
        stock.changeFluid(second, 1000);
        check(stock.used() == 3 && stock.fluidAmount(first) == 64_001 && stock.fluidAmount(second) == 1000,
                "Native fluid capacity is rounded per registered fluid and NBT");
        NBTTagCompound saved = new NBTTagCompound();
        stock.saveNBTData(saved);
        PreparationStock reloaded = new PreparationStock();
        reloaded.loadNBTData(saved);
        check(PreparationStock.sameFluids(stock.fluids(), reloaded.fluids()) && reloaded.used() == 3,
                "Fluid names, quantities and NBT survive a save round trip");
        saved.getCompoundTag("neikit.preparation").removeTag("Fluids");
        PreparationStock older = new PreparationStock();
        older.loadNBTData(saved);
        check(older.fluids().isEmpty() && older.capacity() == stock.capacity(), "Old saves load with empty native fluid stock");
        stock.changeFluid(first, -1);
        check(stock.used() == 2, "Withdrawing the last mB frees a capacity slot");
    }

    private static void checkReorder() {
        ItemStack[] bag = new ItemStack[37];
        ItemStack iron = new ItemStack(Items.iron_ingot);
        ItemStack coal = new ItemStack(Items.coal);
        bag[0] = bag[35] = iron;
        bag[9] = bag[36] = coal;
        int[] order = new int[27];
        for (int i = 0; i < order.length; i++) order[i] = 26 - i;
        ItemStack[] expected = Arrays.copyOfRange(bag, 9, 36);
        check(StockMoves.reorder(bag, order, expected) && bag[9] == iron && bag[35] == coal
                && bag[0] == iron && bag[36] == coal, "Sorting is confined to the 27 backpack slots");
        check(!StockMoves.reorder(bag, order, expected) && bag[9] == iron, "Stale sort requests are rejected");
        order[26] = order[0];
        check(!StockMoves.reorder(bag, order, Arrays.copyOfRange(bag, 9, 36)) && bag[9] == iron,
                "Duplicate sort indices leave the backpack intact");
    }

    private static void checkChainInventory() {
        ItemStack iron = new ItemStack(Items.iron_ingot);
        ItemStack[] slots = new ItemStack[PreparationStock.SIZE];
        slots[0] = StockMoves.copyWithCount(iron, 2);
        slots[slots.length - 1] = StockMoves.copyWithCount(iron, 3);
        PreparationInventory staged = new PreparationInventory(slots);
        ItemStackAmount bag = ItemStackAmount.of(Collections.singletonList(iron));
        ItemStackAmount planned = staged.plan(ItemStackAmount.of(bag), false);
        check(planned.get(iron) == 6 && bag.get(iron) == 1, "The bag preview counts every staged page");
        check(staged.plan(planned, true).get(iron) == 6, "A workbench snapshot already includes preparation stock");

        List<ItemStack> network = Collections.singletonList(StockMoves.copyWithCount(iron, 7));
        ItemStackAmount cache = ItemStackAmount.of(network);
        ItemStackAmount visible = ItemStackAmount.of(bag);
        visible.addAll(staged.terminalItems(network, () -> {
            throw new AssertionError("An active terminal supplied its ME items already");
        }));
        ItemStackAmount covered = ItemStackAmount.of(bag);
        covered.addAll(staged.terminalItems(Collections.emptyList(), () -> cache));
        check(visible.equals(covered) && staged.plan(covered, true).get(iron) == 13,
                "A tree over the terminal sees the same bag, preparation and ME counts as the terminal");
        check(cache.get(iron) == 7 && network.get(0).stackSize == 7, "The ME cache stays independent of staged stock");
        check(ItemStackAmount.of(staged.terminalItems(Collections.emptyList(), () -> null)).get(iron) == 5,
                "An empty ME network still exposes preparation stock");

        ItemStack bucket = new ItemStack(Items.bucket);
        RecipeId recipe = recipe(bucket, iron);
        RecipeChainMath chain = RecipeChainMath.of(Arrays.asList(result(recipe, bucket), ingredient(recipe, iron, 14)),
                Collections.emptySet());
        for (ItemStack stack : covered.values()) chain.initialItems.add(BookmarkItem.of(-1, stack));
        chain.refresh();
        check(chain.requiredAmount.getOrDefault(chain.recipeIngredients.get(0), 0L) == 1,
                "NEI reports exactly one missing ingot when a recipe requires fourteen and thirteen are available");
    }

    private static void checkRepeatedIngredients() {
        ItemStack iron = new ItemStack(Items.iron_ingot);
        PositionedStack slot = new PositionedStack(iron, 25, 6, false);
        List<PositionedStack> recipe = Collections.nCopies(4, slot);
        PreparationInventory staged = new PreparationInventory(new ItemStack[] { iron });
        List<ItemStack> player = Collections.singletonList(iron);
        ItemStackAmount network = ItemStackAmount.of(player);
        List<ItemOverlayState> matches = staged.terminalPresence(recipe, player, network);
        check(matches.stream().filter(ItemOverlayState::isPresent).count() == 3,
                "Four identical slots cannot reuse a single ME item after the bag and staged items run out");
        network.put(iron, 2);
        check(staged.terminalPresence(recipe, player, network).stream().allMatch(ItemOverlayState::isPresent)
                && network.get(iron) == 2 && iron.stackSize == 1,
                "Each source contributes its own quantity without changing the source stacks");
        network.put(iron, 0);
        matches = staged.terminalPresence(recipe, player, network);
        check(matches.stream().filter(ItemOverlayState::isPresent).count() == 2,
                "Craftable-only ME entries contribute no stored items");
    }

    private static void checkTerminalIngredients() {
        // OreDictionary initializes Forge logging outside the usual game launch sequence.
        ReflectionHelper.setPrivateValue(FMLRelaunchLog.class, null, Side.SERVER, "side");
        ItemStack iron = new ItemStack(Items.iron_ingot, 2);
        check(StockMoves.needsRefill(null) && StockMoves.needsRefill(new ItemStack(Items.iron_ingot))
                && !StockMoves.needsRefill(iron), "Only empty or depleted terminal slots request a staged item");
        Item tool = new Item() {
            @Override
            public boolean doesContainerItemLeaveCraftingGrid(ItemStack stack) {
                return false;
            }
        };
        tool.setContainerItem(tool);
        check(!StockMoves.needsRefill(new ItemStack(tool)), "A tool remaining in the matrix needs no staged spare");
        ItemStack[] staged = { iron };
        ItemStack[] matrix = { iron };
        ItemStack[] bag = { iron };
        ItemStack selected = StockMoves.reserveIngredient(staged, matrix, bag, iron, 1, true);
        check(selected.stackSize == 1 && staged[0].stackSize == 1 && matrix[0] == iron && bag[0] == iron,
                "The workbench takes staged stock before identical grid and player stacks");
        selected = StockMoves.reserveIngredient(staged, matrix, bag, iron, 4, true);
        check(selected.stackSize == 4 && staged[0] == null && matrix[0] == null && bag[0].stackSize == 1
                && iron.stackSize == 2, "A batch reserves each physical ingredient once without editing live stacks");

        PreparationStock stock = new PreparationStock();
        InventoryCrafting grid = new InventoryCrafting(new Container() {
            @Override
            public boolean canInteractWith(EntityPlayer player) {
                return true;
            }
        }, 3, 3);
        ItemStack oak = new ItemStack(Blocks.planks);
        ItemStack spruce = new ItemStack(Blocks.planks, 1, 1);
        PositionedStack wood = new PositionedStack(new ItemStack[] { oak, spruce }, 25, 6, false);
        PreparationInventory variants = new PreparationInventory(new ItemStack[] { spruce });
        ItemStack[] layout = { oak, oak };
        variants.preferStaged(Arrays.asList(wood, wood), new int[] { 0, 1 }, layout, 1);
        check(StockMoves.sameItem(layout[0], spruce) && layout[1] == oak && spruce.stackSize == 1,
                "One staged spruce plank takes priority over more abundant oak in exactly one slot");
        layout = new ItemStack[] { oak, spruce };
        variants.preferStaged(Arrays.asList(wood, new PositionedStack(spruce, 25, 24, false)),
                new int[] { 0, 1 }, layout, 1);
        check(layout[0] == oak && layout[1] == spruce, "A flexible slot leaves the only required spruce plank reserved");
        layout = new ItemStack[] { oak };
        variants.preferStaged(Collections.singletonList(wood), new int[] { 0 }, layout, 8);
        check(layout[0] == oak, "One spare plank cannot replace a stack needed to fill eight batches");
        ItemStack sticks = new ItemStack(Items.stick, 4);
        grid.setInventorySlotContents(0, oak);
        grid.setInventorySlotContents(3, oak.copy());
        ItemStack planks = new ItemStack(Blocks.planks, 1, 32767);
        ShapedRecipes recipe = new ShapedRecipes(1, 2, new ItemStack[] { planks, planks }, sticks);
        stock.items.setInventorySlotContents(0, spruce.copy());
        stock.items.setInventorySlotContents(4, oak.copy());
        ItemStack taken = stock.takeIngredient(grid, 0, oak, recipe, sticks, null);
        check(StockMoves.sameItem(taken, oak) && stock.used() == 1, "An exact staged item is used before ME extraction");
        check(stock.takeIngredient(grid, 0, oak, recipe, new ItemStack(Items.coal), null) == null
                && stock.used() == 1 && grid.getStackInSlot(0) == oak, "A different output rejects the substitution");
        taken = stock.takeIngredient(grid, 0, oak, recipe, sticks, null);
        check(taken != null && taken.getItemDamage() == 1 && stock.used() == 0 && grid.getStackInSlot(0) == oak,
                "A valid staged alternative supplies the next ingredient and preserves the recipe template");
        check(stock.takeIngredient(grid, 0, oak, recipe, sticks, null) == null,
                "An exhausted preparation area falls through to the terminal");
        ItemStack alternate = new ItemStack(Blocks.log);
        OreDictionary.registerOre("neikitTestWood", oak.copy());
        OreDictionary.registerOre("neikitTestWood", alternate.copy());
        stock.items.setInventorySlotContents(1, alternate);
        check(stock.takeIngredient(grid, 0, oak, recipe, sticks, null) == null && stock.used() == 1,
                "A shared ore name alone cannot override the server recipe");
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
        RecipeId mixer = RecipeId.of(ice, "mixer", Collections.singletonList(water));
        RecipeId washer = RecipeId.of(snow, "washer", Collections.singletonList(water));
        ItemStack[] bucket = { new ItemStack(Items.water_bucket) };
        List<BookmarkItem> shared = Arrays.asList(result(mixer, ice), ingredient(mixer, water, 1000),
                result(washer, snow), ingredient(washer, water, 1000));
        for (RecipeId recipe : Arrays.asList(mixer, washer)) {
            Demand filtered = new Demand(shared, Collections.emptySet(), recipe.getHandlerName());
            filtered.count(new ItemStackAmount(), Arrays.asList(bucket), MachineFluids.EMPTY, Collections.emptyList());
            Cell cellView = PreparationLayout.build(bucket, 27, shared.subList(1, 4), Collections.emptyList(),
                    filtered.fluidUses, recipe.getHandlerName()).get(0)[0];
            check(cellView != null && cellView.recipe.equals(recipe) && cellView.fluidUse == 1000 && cellView.amount == 1,
                    "Each machine filter can allocate the same physical water bucket independently");
        }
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
