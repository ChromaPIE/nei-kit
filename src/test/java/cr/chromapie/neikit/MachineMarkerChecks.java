package cr.chromapie.neikit;

import java.awt.geom.Path2D;
import java.awt.geom.PathIterator;
import java.io.File;
import java.io.IOException;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import net.minecraft.client.resources.LanguageManager;
import net.minecraft.client.resources.Locale;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.InventoryBasic;
import net.minecraft.inventory.Slot;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.launchwrapper.IClassTransformer;
import net.minecraft.launchwrapper.Launch;
import net.minecraft.launchwrapper.LaunchClassLoader;
import net.minecraft.world.ChunkPosition;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.ItemFluidContainer;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.Opcodes;

import codechicken.nei.ItemStackAmount;
import codechicken.nei.PositionedStack;
import codechicken.nei.bookmark.BookmarkItem;
import codechicken.nei.bookmark.BookmarkItem.BookmarkItemType;
import codechicken.nei.config.ConfigSet;
import codechicken.nei.item.ItemFluidDisplay;
import codechicken.nei.recipe.Recipe.RecipeId;
import codechicken.nei.recipe.StackInfo;
import codechicken.nei.recipe.chain.RecipeChainIterator;
import codechicken.nei.recipe.chain.RecipeChainMath;
import cpw.mods.fml.common.Loader;
import cpw.mods.fml.common.network.internal.FMLProxyPacket;
import cpw.mods.fml.relauncher.FMLInjectionData;
import cpw.mods.fml.relauncher.ReflectionHelper;
import cr.chromapie.neikit.preparation.MeRefill;
import cr.chromapie.neikit.preparation.PreparationLayoutChecks;
import cr.chromapie.neikit.CraftableMaterialPull.Batch;
import cr.chromapie.neikit.transfer.TransferChecks;
import io.netty.buffer.ByteBuf;

public final class MachineMarkerChecks {
    private static final ChunkPosition LEFT = new ChunkPosition(4, 64, -7);
    private static final ChunkPosition RIGHT = new ChunkPosition(8, 64, -7);
    private static Fluid A;
    private static Fluid B;
    private static int checks;

    private MachineMarkerChecks() {}

    public static void main(String[] args) throws ReflectiveOperationException, IOException {
        if (MachineMarkerChecks.class.getClassLoader() != Launch.classLoader) {
            URLClassLoader app = (URLClassLoader) MachineMarkerChecks.class.getClassLoader();
            Launch.classLoader = new LaunchClassLoader(app.getURLs());
            Launch.classLoader.registerTransformer(NeiTestAccess.class.getName());
            Launch.blackboard = new HashMap<>();
            Thread.currentThread().setContextClassLoader(Launch.classLoader);
            Launch.classLoader.loadClass(MachineMarkerChecks.class.getName()).getMethod("main", String[].class)
                    .invoke(null, (Object) args);
            return;
        }
        Loader.injectData("7", "10", "99", "99", "1.7.10", "9.05", new File("."), Collections.emptyList());
        Bootstrap.func_151354_b();
        A = fluid("neikit_check_a");
        B = fluid("neikit_check_b");
        check(MachineReadiness.evaluate(step(demand(1000, 600, A)), machine(port(LEFT, -1, false, stock(A, 600))))
                .status == Plan.Status.READY, "Machine stock covers the shortage after player inventory");
        check(MachineReadiness.evaluate(step(demand(1000, 600, A)), machine(port(LEFT, -1, false, stock(A, 599))))
                .status == Plan.Status.WAITING, "Partially covered shortages remain waiting");
        check(MachineReadiness.evaluate(step(demand(400, 400, A, B), demand(400, 400, A)),
                machine(port(LEFT, -1, false, stock(A, 400)), port(RIGHT, -1, false, stock(B, 400))))
                .status == Plan.Status.READY, "The flexible ingredient can yield the only matching fluid to another ingredient");
        check(MachineReadiness.evaluate(step(demand(400, 400, A), demand(400, 400, A)),
                machine(port(LEFT, -1, false, stock(A, 400))))
                .status == Plan.Status.WAITING, "The same physical stock is counted once per craft");
        check(MachineReadiness.evaluate(step(demand(400, 400, A), demand(400, 400, B)),
                machine(port(LEFT, 1, false, stock(A, 400)), port(RIGHT, 2, false, stock(B, 400))))
                .status == Plan.Status.WAITING, "Separated hatch colors cannot pool stock");
        check(MachineReadiness.evaluate(step(demand(600, 600, A)),
                machine(port(LEFT, -1, true, stock(A, 400)), port(RIGHT, -1, true, stock(A, 400))))
                .status == Plan.Status.WAITING, "Two ME views of a resource cannot double the amount");
        check(MachineReadiness.evaluate(step(demand(400, 400, A), demand(400, 400, B)),
                machine(port(LEFT, -1, false), port(RIGHT, -1, false))).routes.size() == 2,
                "Two distinct fluids are sent to different single-tank hatches");
        check(MachineReadiness.evaluate(step(demand(400, 400, A)),
                machine(port(LEFT, -1, false, stock(B, 400)), port(RIGHT, -1, false))).routes.containsKey(RIGHT),
                "A hatch occupied by a different fluid is skipped");
        check(MachineReadiness.evaluate(step(demand(1000, 600, A)),
                new MachineSnapshot(false, false, Collections.emptyList(), Collections.emptyList()))
                .status == Plan.Status.WAITING, "An unformed structure remains waiting");

        MachineShape shape = new MachineShape(LEFT, Arrays.asList(LEFT, RIGHT));
        check(shape.x == 6.5, "Structure label is centered between the physical members");
        check(shape.inRange(8.9, 64.5, -6.5, 0.01), "A structure is in range from a far extremity");
        check(!shape.inRange(6.5, 64.5, -6.5, 0.01), "The interior gap does not count as a structure block");
        checkOrderedInputs();
        checkCombinedInputs();
        checkInputFocus();
        checkPacket();
        checkSilhouettes();
        checkCraftingCompletion();
        checkCraftableMaterialPull();
        checkRecipeBatches();
        checkFluidPull();
        checkStagedReadiness();
        checkUnlinkedCraftCount();
        checkMeProgress();
        checkInventoryDisplay();
        checkQuantityMatch();
        checkSharedRecipeFocus();
        checkTrackerPriority();
        checkExtractedRecipe();
        checkInputHints();
        checkSharedFluidHints();
        checkFavorites();
        checkRecipeTabs();
        checkInputIcons();
        System.out.println(checks + " crafting tracker and machine marker checks passed");
        PreparationLayoutChecks.run();
        TransferChecks.run();
    }

    public static final class NeiTestAccess implements IClassTransformer {
        @Override
        public byte[] transform(String name, String transformedName, byte[] bytes) {
            String field;
            if ("net.minecraft.nbt.NBTTagCompound".equals(name)) {
                field = "tagMap";
            } else if ("net.minecraft.nbt.NBTTagList".equals(name)) {
                field = "tagList";
            } else {
                return bytes;
            }
            // Apply NEI's NBT access rules in this standalone test.
            ClassWriter writer = new ClassWriter(0);
            new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM5, writer) {
                @Override
                public FieldVisitor visitField(int access, String name, String descriptor, String signature, Object value) {
                    if (field.equals(name)) {
                        access = (access & ~(Opcodes.ACC_PRIVATE | Opcodes.ACC_PROTECTED)) | Opcodes.ACC_PUBLIC;
                    }
                    return super.visitField(access, name, descriptor, signature, value);
                }
            }, 0);
            return writer.toByteArray();
        }
    }

    private static void checkCraftingCompletion() {
        new LanguageManager(null, "en_US");
        Locale locale = ReflectionHelper.getPrivateValue(LanguageManager.class, null, "currentLocale");
        Map<String, String> translations = ReflectionHelper.getPrivateValue(Locale.class, locale, "field_135032_a");
        translations.put("item.iron_ingot.name", "Iron Ingot");
        translations.put("item.gold_ingot.name", "Gold Ingot");
        ItemStack result = new ItemStack(Items.iron_ingot);
        ItemStack ingredient = new ItemStack(Items.gold_ingot);
        RecipeId recipe = RecipeId.of(result, "item.iron_ingot.name", Collections.singletonList(ingredient));
        BookmarkItem output = BookmarkItem.builder(0, result).recipeId(recipe).type(BookmarkItemType.RESULT)
                .factor(1).multiplier(2).build();
        BookmarkItem input = BookmarkItem.builder(0, ingredient).recipeId(recipe).type(BookmarkItemType.INGREDIENT)
                .factor(1).permutations(BookmarkItem.Builder.generatePermutations(ingredient)).build();
        Map<Integer, BookmarkItem> tree = new HashMap<>();
        tree.put(10, input);
        tree.put(11, output);
        InventoryBasic inventory = new InventoryBasic("neikit.test", false, 1);
        Container container = new Container() {
            {
                addSlotToContainer(new Slot(inventory, 0, 0, 0));
            }

            @Override
            public boolean canInteractWith(EntityPlayer player) {
                return true;
            }
        };
        CraftingPlanTracker tracker = new CraftingPlanTracker();
        tracker.updateTree(tree, Collections.emptySet());
        tracker.updateInventory(container);
        check(tracker.refresh("en_US", true).state == Plan.State.ACTIVE, "A new tree with missing targets starts active");

        ItemStack acquired = result.copy();
        inventory.setInventorySlotContents(0, acquired);
        check(tracker.updateInventory(container) && tracker.refresh("en_US", false) == null && !tracker.isComplete(),
                "Partial output does not clear the overlays or bypass the regular plan refresh");
        acquired.stackSize = 2;
        check(tracker.updateInventory(container) && tracker.refresh("en_US", false) == Plan.COMPLETE,
                "An in-place stack increase completes the full order before the scheduled refresh");

        inventory.setInventorySlotContents(0, null);
        check(!tracker.updateInventory(container), "A completed session no longer reads or recalculates inventory");
        tracker.discardInventory();
        check(tracker.refresh("zh_CN", true) == Plan.COMPLETE,
                "Removing the output, disabling the snapshot, and changing language preserve completion");

        Map<Integer, BookmarkItem> reindexed = new HashMap<>();
        reindexed.put(23, input.copy());
        reindexed.put(24, output.copy());
        tracker.updateTree(reindexed, Collections.emptySet());
        check(tracker.isComplete(), "Moving another bookmark group leaves the active tree completed");

        output.multiplier = 3;
        tracker.updateTree(tree, Collections.emptySet());
        tracker.updateInventory(container);
        check(tracker.refresh("en_US", true).state == Plan.State.ACTIVE,
                "Editing the target quantity starts tracking from the current empty inventory");
        ItemStack remaining = result.copy();
        remaining.stackSize = 3;
        inventory.setInventorySlotContents(0, remaining);
        tracker.updateInventory(container);
        check(tracker.refresh("en_US", false) == Plan.COMPLETE, "The edited quantity can complete again");

        input.itemStack.setStackDisplayName("Edited ingredient");
        tracker.updateTree(tree, Collections.emptySet());
        check(!tracker.isComplete(), "In-place changes to an ingredient's NBT reset completion");

        inventory.setInventorySlotContents(0, null);
        CraftingPlanTracker reopened = new CraftingPlanTracker();
        reopened.updateTree(tree, Collections.emptySet());
        reopened.updateInventory(container);
        check(reopened.refresh("en_US", true).state == Plan.State.ACTIVE,
                "Reopening the same tree starts a new session after the output was consumed");
    }

    private static void checkUnlinkedCraftCount() {
        List<BookmarkItem> chain = new ArrayList<>();
        ItemStack product = new ItemStack(Items.iron_ingot);
        ItemStack material = new ItemStack(Items.redstone);
        addPullRecipe(chain, "item.iron_ingot.name", product, 1, material);
        RecipeId recipe = chain.get(0).recipeId;
        RecipeChainMath math = RecipeChainMath.of(chain, Collections.emptySet());
        boolean refillSetting = Settings.autoRefill;
        Settings.autoRefill = false;
        try {
            MeContinuation.preparingTask(math);
            math.createMasterRoot();
            MeContinuation.beginTask();
            ItemStackAmount stock = new ItemStackAmount();
            stock.add(material, 2L);
            RecipeChainIterator iterator = new RecipeChainIterator(math, Collections.emptyList());
            iterator.updateInventory(stock);
            int requested = Math.toIntExact(iterator.next().getOrDefault(recipe, 0L));
            check(requested == 1 && MeContinuation.remaining(recipe, requested) == 1,
                    "An unlinked one-craft order allows one craft from two sets of ingredients");

            MeContinuation.Task task = MeContinuation.processingTask();
            check(MeContinuation.reserve(task, recipe, 1, 1) == 1 && MeContinuation.remaining(recipe, 1) == 0,
                    "A pending processing request reserves its quota before the server receipt");
            MeContinuation.release(task, 1);
            check(MeContinuation.reserve(task, recipe, 1, 1) == 1,
                    "A failed send releases the reservation for the same recipe");
            MeContinuation.recorded(task, recipe, 1, 0);
            check(MeContinuation.remaining(recipe, 1) == 1 && MeContinuation.reserve(task, recipe, 2, 1) == 1,
                    "A failed machine run releases the reservation without crediting a craft");
            MeContinuation.recorded(task, recipe, 2, 1);
            stock = ItemStackAmount.of(Collections.singletonList(material));
            iterator = new RecipeChainIterator(math, Collections.emptyList());
            iterator.updateInventory(stock);
            requested = Math.toIntExact(iterator.next().getOrDefault(recipe, 0L));
            check(requested == 1 && MeContinuation.remaining(recipe, requested) == 0,
                    "The receipt closes the order when NEI requests another craft and the output is outside visible stock");

            stock.add(product, 1L);
            iterator = new RecipeChainIterator(math, Collections.emptyList());
            iterator.updateInventory(stock);
            requested = Math.toIntExact(iterator.next().getOrDefault(recipe, 0L));
            check(requested == 0 && MeContinuation.remaining(recipe, requested) == 0,
                    "Visible output also leaves the order complete");
        } finally {
            MeContinuation.preparingTask(null);
            MeContinuation.beginTask();
            Settings.autoRefill = refillSetting;
        }
    }

    private static void checkMeProgress() {
        List<BookmarkItem> chain = new ArrayList<>();
        ItemStack intermediate = new ItemStack(Items.iron_ingot, 6);
        ItemStack product = new ItemStack(Items.diamond);
        addPullRecipe(chain, "item.iron_ingot.name", new ItemStack(Items.iron_ingot), 1, new ItemStack(Items.redstone));
        addPullRecipe(chain, "item.gold_ingot.name", product, 1, intermediate);
        addPullRecipe(chain, "item.gold_ingot.name", new ItemStack(Items.stick), 1, new ItemStack(Items.emerald));
        addPullRecipe(chain, "item.gold_ingot.name", new ItemStack(Items.brick), 1, new ItemStack(Items.coal));
        RecipeId producer = chain.get(0).recipeId;
        RecipeId consumer = chain.get(2).recipeId;
        RecipeId independent = chain.get(4).recipeId;
        ItemStackAmount staged = new ItemStackAmount();
        staged.add(intermediate, 2L);
        RecipeChainMath math = RecipeChainMath.of(chain, Collections.emptySet());
        math.createMasterRoot();
        RecipeChainIterator iterator = new RecipeChainIterator(math, Collections.emptyList());
        iterator.updateInventory(staged);
        iterator.next();
        MeContinuation.Job job = new MeContinuation.Job(null, 1, null, 0);
        job.target(math);
        MeContinuation.Job partial = new MeContinuation.Job(null, 1, null, 0);
        partial.target(math);
        check(job.progress.remaining(producer) == 4 && job.progress.remaining(consumer) == 1,
                "Use the first NEI inventory calculation to establish the job's craft counts");
        MeContinuation.Job selected = new MeContinuation.Job(null, 1, null, 0);
        PlanSolver solver = new PlanSolver(chain, Collections.emptySet());
        ItemStackAmount empty = new ItemStackAmount();
        Plan fullTree = solver.calculate(empty, staged);
        selected.tick(fullTree, Collections.emptyMap(), null, 0, 0);
        selected.start(Collections.singletonMap(producer, 4L));
        selected.record(producer, 4, 4);
        selected.start(Collections.singletonMap(consumer, 1L));
        check(selected.progress.done.get(producer) == 4 && selected.progress.remaining(consumer) == 1,
                "A single-recipe execution leaves upstream receipts active for the rest of the tracked tree");
        Plan stillWaiting = solver.calculate(empty, staged, Collections.emptyList(), null, selected.progress);
        check(MeContinuation.refills(stillWaiting, Collections.emptyMap(), selected.progress, null).size() == 1,
                "Starting the consumer before its materials arrive keeps the refill request");

        job.record(producer, 1, 4);
        job.record(producer, 1, 4);
        check(job.progress.done.get(producer) == 4 && job.progress.remaining(producer) == 0,
                "Replaying a processing receipt only records the four crafts once");
        for (int received = 0; received <= 4; received += 2) {
            Plan plan = solver.calculate(empty, staged, Collections.emptyList(), null, job.progress);
            Plan.Step upstream = plan.steps.stream().filter(step -> producer.equals(step.recipe)).findFirst().get();
            Plan.Step downstream = plan.steps.stream().filter(step -> consumer.equals(step.recipe)).findFirst().get();
            check(upstream.crafts == 0 && upstream.processedCrafts == 4 && upstream.status == Plan.Status.PROCESSED,
                    "A completed producer stays processed while its output is in transit");
            check(downstream.crafts == 1 && downstream.machineDemands.get(0).requested == 6
                            && downstream.machineDemands.get(0).shortfall == 4 - received
                            && downstream.status == (received == 4 ? Plan.Status.STAGED : Plan.Status.WAITING),
                    "Only real staged stock reduces the second step's missing quantity");
            if (received < 4) staged.add(intermediate, 2L);
        }
        job.record(consumer, 2, 1);
        ItemStackAmount outsideMe = ItemStackAmount.of(Collections.singletonList(new ItemStack(Items.emerald)));
        Plan plan = solver.calculate(outsideMe, empty, Collections.emptyList(), null, job.progress);
        Plan.Step downstream = plan.steps.stream().filter(step -> consumer.equals(step.recipe)).findFirst().get();
        check(downstream.status == Plan.Status.PROCESSED && downstream.crafts == 0
                        && MeContinuation.refills(plan, Collections.emptyMap(), job.progress, null).isEmpty(),
                "A final processing receipt needs no stock or ME request");
        Plan.Step next = plan.steps.stream().filter(step -> independent.equals(step.recipe)).findFirst().get();
        check(next.status == Plan.Status.READY && next.crafts == 1
                        && independent.equals(plan.forMachine(Collections.singletonList(next), consumer).preview),
                "An independent machine remains ready and takes focus after the selected step is processed");
        job.connectionChanged("another-network");
        check(job.progress.done.get(consumer) == 1, "Changing ME networks preserves machine receipts");
        job.record(independent, 3, 1);
        job.record(chain.get(6).recipeId, 4, 1);
        plan = solver.calculate(empty, empty, Collections.emptyList(), null, job.progress);
        check(plan == Plan.COMPLETE, "All final processing receipts complete the tree with empty local and ME stock");
        job.tick(plan, Collections.emptyMap(), null, 0, 0);
        job.target(math);
        check(job.progress.done.isEmpty() && job.progress.remaining(producer) == 4 && job.progress.remaining(consumer) == 1,
                "Starting a new order restores the quotas with the previous output outside local stock");

        staged = new ItemStackAmount();
        staged.add(intermediate, 2L);
        for (int produced = 1; produced <= 4; produced++) {
            partial.record(producer, produced, 1);
            plan = solver.calculate(empty, staged, Collections.emptyList(), null, partial.progress);
            List<MeRefill> needs = MeContinuation.refills(plan, Collections.emptyMap(), partial.progress, null);
            check(needs.size() == 1 && Integer.valueOf(2 + produced).equals(
                    ReflectionHelper.getPrivateValue(MeRefill.class, needs.get(0), "target"))
                    && Integer.valueOf(1).equals(ReflectionHelper.getPrivateValue(MeRefill.class, needs.get(0), "maxPull")),
                    "The refill target grows by one with each completed upstream craft");
            staged.add(intermediate, 1L);
            plan = solver.calculate(empty, staged, Collections.emptyList(), null, partial.progress);
            check(partial.progress.remaining(producer) == 4 - produced
                            && MeContinuation.refills(plan, Collections.emptyMap(), partial.progress, null).isEmpty(),
                    "Receipt stock clears the wait while any unprocessed upstream crafts remain available");
        }
    }

    private static void checkRecipeBatches() {
        List<BookmarkItem> chain = new ArrayList<>();
        ItemStack iron = new ItemStack(Items.iron_ingot, 3);
        ItemStack gold = new ItemStack(Items.gold_ingot, 2);
        addPullRecipe(chain, "item.iron_ingot.name", new ItemStack(Items.diamond), 100, iron, gold);
        addPullRecipe(chain, "item.gold_ingot.name", new ItemStack(Items.emerald), 4, new ItemStack(Items.stick));
        ItemStack[] inventory = new ItemStack[36];
        Arrays.fill(inventory, new ItemStack(Items.coal, 64));
        inventory[9] = null;
        inventory[10] = null;
        ItemStackAmount stock = ItemStackAmount.of(Arrays.asList(new ItemStack(Items.iron_ingot, 300),
                new ItemStack(Items.gold_ingot, 200), new ItemStack(Items.stick, 20)));
        Batch batch = CraftableMaterialPull.select(new MaterialChain(chain, Collections.emptySet()),
                ItemStackAmount.of(Arrays.asList(inventory)), stock, MachineFluids.EMPTY, "item.iron_ingot.name", inventory);
        ItemStackAmount result = batch.materials;
        check(batch.crafts == 21 && result.size() == 2 && result.getOrDefault(iron, 0) == 63 && result.getOrDefault(gold, 0) == 42,
                "Two free slots fit exactly 21 complete rounds of the press recipe");
        ItemStackAmount remaining = ItemStackAmount.of(Arrays.asList(new ItemStack(Items.iron_ingot, 237),
                new ItemStack(Items.gold_ingot, 158)));
        Plan plan = new PlanSolver(chain, Collections.emptySet()).calculate(result, remaining, batch);
        Plan.Step press = plan.displaySteps.get(0);
        check(press.crafts == 100 && press.batchCrafts == 21 && press.status == Plan.Status.STAGED,
                "A carried batch leaves the full plan and its staged status intact");
        InputAllocation allocation = new InputAllocation(result.values(), null);
        allocation.allocate(machine(directDualPort(LEFT, Collections.emptyList(), Collections.emptyList())), LEFT,
                Collections.singletonList(press));
        check(allocation.hints.size() == 2 && allocation.hints.entrySet().stream()
                .allMatch(entry -> entry.getValue().get(0).amount == entry.getKey().stackSize),
                "Hand loading covers the selected 63 iron and 42 gold");
        inventory[9] = new ItemStack(Items.iron_ingot, 63);
        batch = CraftableMaterialPull.select(new MaterialChain(chain, Collections.emptySet()),
                ItemStackAmount.of(Arrays.asList(inventory)), stock, MachineFluids.EMPTY, "item.iron_ingot.name", inventory);
        check(batch.crafts == 21 && batch.materials.size() == 1 && batch.materials.getOrDefault(gold, 0) == 42,
                "An existing stack of 63 iron leaves only 42 gold to transfer");
        List<ItemStack> full = Arrays.asList(inventory[9], new ItemStack(Items.gold_ingot, 42));
        for (int first = 0; first < full.size(); first++) {
            List<ItemStack> dropped = Collections.singletonList(full.get(first));
            List<ItemStack> carried = Collections.singletonList(full.get(1 - first));
            ItemStackAmount carriedAmount = ItemStackAmount.of(carried);
            check(batch.hasMaterials(carriedAmount), "Either remaining material keeps the batch active");
            Plan.Step step = new PlanSolver(chain, Collections.emptySet()).calculate(carriedAmount, remaining, batch)
                    .displaySteps.get(0);
            InputAllocation hints = new InputAllocation(carried, null);
            hints.allocate(machine(directDualPort(LEFT, dropped, Collections.emptyList())), LEFT,
                    Collections.singletonList(step));
            check(step.batchCrafts == 21 && hints.hints.get(carried.get(0)).get(0).amount == carried.get(0).stackSize,
                    "Both loading orders keep 21 rounds and the remaining material hint");
        }
        inventory[9] = null;
        result = CraftableMaterialPull.select(new MaterialChain(chain, Collections.emptySet()),
                ItemStackAmount.of(Arrays.asList(inventory)), stock, MachineFluids.EMPTY, "item.gold_ingot.name", inventory).materials;
        check(result.size() == 1 && result.getOrDefault(new ItemStack(Items.stick), 0) == 4,
                "The filter selects only the mixer recipe");

        chain.clear();
        addPullRecipe(chain, "press", new ItemStack(Items.diamond), 4, new ItemStack(Items.iron_ingot));
        addPullRecipe(chain, "mixer", new ItemStack(Items.emerald), 7, new ItemStack(Items.iron_ingot));
        MaterialChain shared = new MaterialChain(chain, Collections.emptySet());
        ItemStackAmount held = new ItemStackAmount();
        stock = ItemStackAmount.of(Collections.singletonList(new ItemStack(Items.iron_ingot, 11)));
        check(CraftableMaterialPull.select(shared, held, stock, MachineFluids.EMPTY).getOrDefault(iron, 0) == 11
                && CraftableMaterialPull.select(shared, held, stock, MachineFluids.EMPTY, "mixer", null)
                        .materials.getOrDefault(iron, 0) == 7,
                "Aggregate pulls reserve shared stock cumulatively and honor the machine filter");
        check(CraftableMaterialPull.select(shared, held, stock, MachineFluids.EMPTY, null, inventory)
                .materials.getOrDefault(iron, 0) == 4, "A single pull stops at the first matching recipe");
        inventory[9] = new ItemStack(Items.iron_ingot, 4);
        held = ItemStackAmount.of(Arrays.asList(inventory));
        stock = ItemStackAmount.of(Collections.singletonList(new ItemStack(Items.iron_ingot, 7)));
        check(CraftableMaterialPull.select(shared, held, stock, MachineFluids.EMPTY).getOrDefault(iron, 0) == 7
                && CraftableMaterialPull.select(shared, held, stock, MachineFluids.EMPTY, null, inventory)
                        .materials.getOrDefault(iron, 0) == 3,
                "Four carried iron cover the first recipe and offset only the single-recipe pull for the next");
    }

    private static void checkCraftableMaterialPull() {
        ItemStack log = new ItemStack(Blocks.log);
        ItemStack planks = new ItemStack(Blocks.planks);
        ItemStack sticks = new ItemStack(Items.stick);
        ItemStack diamonds = new ItemStack(Items.diamond);
        List<BookmarkItem> chain = new ArrayList<>();
        addPullRecipe(chain, new ItemStack(Items.diamond_pickaxe), 1, new ItemStack(Items.diamond, 3),
                new ItemStack(Items.stick, 2));
        addPullRecipe(chain, new ItemStack(Items.stick, 4), 1, new ItemStack(Blocks.planks, 2));
        addPullRecipe(chain, new ItemStack(Blocks.planks, 4), 1, log);
        ItemStackAmount result = pulled(chain, Collections.emptyList(), log, new ItemStack(Items.diamond, 3));
        check(result.size() == 1 && result.getOrDefault(log, 0) == 1,
                "Diamond pickaxe pulls only the log before planks and sticks exist");
        result = pulled(chain, Collections.emptyList(), new ItemStack(Items.diamond, 3), new ItemStack(Items.stick, 2));
        check(result.size() == 2 && result.getOrDefault(diamonds, 0) == 3 && result.getOrDefault(sticks, 0) == 2,
                "Intermediates already in the container make the pickaxe directly craftable");

        result = pulled(chain, Arrays.asList(new ItemStack(Items.diamond, 3), new ItemStack(Items.stick, 2)),
                new ItemStack(Items.diamond, 3), new ItemStack(Items.stick, 2), log);
        check(result.isEmpty(), "Materials already in the player inventory are not pulled again");
        result = pulled(chain, Arrays.asList(diamonds, new ItemStack(Items.stick, 2)), new ItemStack(Items.diamond, 3), log);
        check(result.size() == 1 && result.getOrDefault(diamonds, 0) == 2,
                "Player stock is reserved before matching storage and only the missing diamonds are pulled");

        chain.clear();
        addPullRecipe(chain, new ItemStack(Items.wooden_pickaxe), 2, new ItemStack(Blocks.planks, 3),
                new ItemStack(Items.stick, 2));
        addPullRecipe(chain, new ItemStack(Items.stick, 4), 1, new ItemStack(Blocks.planks, 2));
        result = pulled(chain, Collections.emptyList(), new ItemStack(Blocks.planks, 3));
        check(result.size() == 1 && result.getOrDefault(planks, 0) == 2,
                "The woodworking step takes two planks and leaves the remainder for the blocked pickaxe");
        result = pulled(chain, Collections.singletonList(new ItemStack(Items.stick, 2)), new ItemStack(Blocks.planks, 4));
        check(result.size() == 1 && result.getOrDefault(planks, 0) == 2,
                "The upstream craft gets first use of shared stock and no incomplete batch is taken");
        result = pulled(chain, Collections.singletonList(new ItemStack(Items.stick, 2)), new ItemStack(Blocks.planks, 5));
        check(result.size() == 1 && result.getOrDefault(planks, 0) == 5,
                "After the upstream craft, enough real stock can cover one complete pickaxe");
        result = pulled(chain, Collections.singletonList(planks), new ItemStack(Blocks.planks, 3));
        check(result.size() == 1 && result.getOrDefault(planks, 0) == 1,
                "Only the difference for a full batch is pulled when the player has some materials");
        check(pulled(chain, Collections.emptyList(), planks).isEmpty(), "No material is pulled for a partial batch");
    }

    private static ItemStackAmount pulled(List<BookmarkItem> chain, List<ItemStack> player, ItemStack... storage) {
        return CraftableMaterialPull.select(new MaterialChain(chain, Collections.emptySet()),
                ItemStackAmount.of(player), ItemStackAmount.of(Arrays.asList(storage)), MachineFluids.EMPTY);
    }

    private static void checkFluidPull() {
        new ItemFluidDisplay();
        List<BookmarkItem> nativeChain = new ArrayList<>();
        addPullRecipe(nativeChain, "mixer", new ItemStack(Items.diamond), 1,
                ItemFluidDisplay.createStack(FluidRegistry.WATER, 1500));
        MachineFluids prefilled = mixer(machine(port(LEFT, -1, false, stock(FluidRegistry.WATER, 500))));
        Batch nativePull = CraftableMaterialPull.select(new MaterialChain(nativeChain, Collections.emptySet()),
                new ItemStackAmount(), new ItemStackAmount(), Collections.emptyList(), Collections.singletonList(stock(FluidRegistry.WATER, 2000)),
                prefilled, null, null);
        check(nativePull.materials.isEmpty() && nativePull.fluids.size() == 1 && nativePull.fluids.get(0).amount == 1000,
                "Pull only the 1000 mB missing from the tank, with no display-item request");
        ItemStackAmount container = ItemStackAmount.of(Collections.singletonList(new ItemStack(Items.water_bucket)));
        nativePull = CraftableMaterialPull.select(new MaterialChain(nativeChain, Collections.emptySet()),
                new ItemStackAmount(), container, Collections.emptyList(), Collections.singletonList(stock(FluidRegistry.WATER, 2000)),
                prefilled, null, null);
        check(nativePull.materials.isEmpty() && nativePull.fluids.get(0).amount == 1000,
                "A native fluid and its bucket share the same machine requirement");
        List<BookmarkItem> chain = new ArrayList<>();
        ItemStack iron = new ItemStack(Items.iron_ingot);
        ItemStack gold = new ItemStack(Items.gold_ingot);
        ItemStack bucket = new ItemStack(Items.water_bucket);
        ItemStack water = ItemFluidDisplay.createStack(FluidRegistry.WATER, 750);
        addPullRecipe(chain, "mixer", new ItemStack(Items.diamond), 4, iron, gold, water);
        MaterialChain recipe = new MaterialChain(chain, Collections.emptySet());
        ItemStackAmount held = new ItemStackAmount();
        held.put(iron, 4);
        ItemStackAmount source = new ItemStackAmount();
        source.put(gold, 4);
        MachineSnapshot half = machine(port(LEFT, -1, false, stock(FluidRegistry.WATER, 1500)));
        MachineFluids fluids = mixer(half);
        check(CraftableMaterialPull.select(recipe, held, source, MachineFluids.EMPTY).isEmpty(),
                "No batch is possible without water");
        ItemStackAmount result = CraftableMaterialPull.select(recipe, held, source, fluids);
        check(result.size() == 1 && result.getOrDefault(gold, 0) == 2,
                "Machine fluid enables two batches with one item held and the other in storage");
        check(CraftableMaterialPull.select(recipe, held, source, MachineFluids.EMPTY).isEmpty(),
                "Removing the tank immediately invalidates the previous craft");
        source.put(bucket, 4);
        result = CraftableMaterialPull.select(recipe, held, source, fluids);
        check(result.size() == 2 && result.getOrDefault(gold, 0) == 4 && result.getOrDefault(bucket, 0) == 2,
                "Only whole containers needed to cover the remaining 1500 mB are pulled");
        held.add(bucket);
        result = CraftableMaterialPull.select(recipe, held, source, fluids);
        check(result.getOrDefault(bucket, 0) == 1, "A held bucket covers 1000 mB of the residual demand");
        held.put(gold, 4);
        check(CraftableMaterialPull.select(recipe, held, source, mixer(machine(port(LEFT, -1, false,
                stock(FluidRegistry.WATER, 3000))))).isEmpty(), "A fully stocked recipe pulls nothing extra");
        held.remove(gold);
        held.remove(bucket);
        source.remove(bucket);
        MachineSnapshot other = machine(port(RIGHT, -1, false, stock(FluidRegistry.WATER, 1500)));
        check(CraftableMaterialPull.select(recipe, held, source, mixer(half, other)).getOrDefault(gold, 0) == 2,
                "Tanks on separate machines are not pooled");
        check(CraftableMaterialPull.select(recipe, held, source, mixer(machine(port(LEFT, 1, false,
                stock(FluidRegistry.WATER, 500)), port(RIGHT, 2, false, stock(FluidRegistry.WATER, 500))))).isEmpty(),
                "Different hatch colors cannot supply one batch");
        check(CraftableMaterialPull.select(recipe, held, source, mixer(machine(port(LEFT, -1, true,
                stock(FluidRegistry.WATER, 500)), port(RIGHT, -1, true, stock(FluidRegistry.WATER, 500))))).isEmpty(),
                "Two network views do not duplicate the same fluid");
        chain.clear();
        addPullRecipe(chain, "mixer", new ItemStack(Items.diamond), 1, gold, bucket);
        check(CraftableMaterialPull.select(new MaterialChain(chain, Collections.emptySet()), held, source, fluids).isEmpty(),
                "Tank contents cannot substitute for a recipe that consumes a physical bucket");
        chain.clear();
        addPullRecipe(chain, "mixer", new ItemStack(Items.diamond), 1, gold, water);
        addPullRecipe(chain, "mixer", new ItemStack(Items.stick), 1, iron, gold, water);
        result = CraftableMaterialPull.select(new MaterialChain(chain, Collections.emptySet()), held, source,
                mixer(machine(port(LEFT, -1, false, stock(FluidRegistry.WATER, 750)))));
        check(result.getOrDefault(gold, 0) == 1, "Two steps cannot spend the same tank twice");
        ItemFluidContainer canister = new ItemFluidContainer(0, 8000);
        canister.setMaxStackSize(1);
        Item.itemRegistry.addObject(23100, "neikit:test_canister", canister);
        ItemStack can = new ItemStack(canister);
        canister.fill(can, stock(FluidRegistry.WATER, 1900), true);
        source.put(can, 1);
        result = CraftableMaterialPull.select(new MaterialChain(chain, Collections.emptySet()), held, source,
                MachineFluids.EMPTY);
        check(result.getOrDefault(gold, 0) == 2 && result.getOrDefault(can, 0) == 1,
                "Two complete recipes share one partially filled canister and request it once");
        ItemStack low = can.copy();
        canister.drain(low, 400, true);
        source.put(low, 1);
        result = CraftableMaterialPull.select(new MaterialChain(chain, Collections.emptySet()), held, source, MachineFluids.EMPTY);
        check(result.getOrDefault(low, 0) == 1 && !result.contains(can),
                "Pull the least full matching cell before opening another");
        source.remove(low);
        source.remove(can);
        source.put(bucket, 1);
        check(CraftableMaterialPull.select(new MaterialChain(chain, Collections.emptySet()), held, source,
                MachineFluids.EMPTY).getOrDefault(gold, 0) == 1, "A fixed-volume bucket is consumed as a unit");
        chain.clear();
        addPullRecipe(chain, "mixer", new ItemStack(Items.diamond), 1, gold, bucket);
        source.remove(bucket);
        source.put(can, 1);
        check(CraftableMaterialPull.select(new MaterialChain(chain, Collections.emptySet()), held, source,
                MachineFluids.EMPTY).isEmpty(), "A canister of water is not a water bucket");
        chain.clear();
        ItemStack lava = ItemFluidDisplay.createStack(FluidRegistry.LAVA, 500);
        addPullRecipe(chain, "mixer", new ItemStack(Items.diamond), 1, gold, iron, water, lava);
        recipe = new MaterialChain(chain, Collections.emptySet());
        MachineSnapshot lavaTank = machine(port(RIGHT, -1, false, stock(FluidRegistry.LAVA, 500)));
        result = CraftableMaterialPull.select(recipe, held, source, mixer(half, lavaTank));
        check(result.getOrDefault(gold, 0) == 1 && result.getOrDefault(can, 0) == 1,
                "Prefer the machine supplying the missing fluid even when another stores more of the carried fluid");
        source.remove(can);
        check(CraftableMaterialPull.select(recipe, held, source, mixer(half, lavaTank)).isEmpty(),
                "A second machine cannot supply the other fluid for the same batch");
        MachineSnapshot dual = machine(directDualPort(LEFT, Collections.emptyList(),
                Arrays.asList(stock(FluidRegistry.WATER, 750), stock(FluidRegistry.LAVA, 500))));
        check(CraftableMaterialPull.select(recipe, held, source, mixer(dual)).getOrDefault(gold, 0) == 1,
                "One direct dual port can supply both fluids");
        check(CraftableMaterialPull.select(recipe, held, source,
                new MachineFluids(Collections.singletonMap("other", Collections.singletonList(dual)))).isEmpty(),
                "A nearby machine of an unrelated category gives no credit");
        chain.clear();
        ItemStack lavaBucket = new ItemStack(Items.lava_bucket);
        addPullRecipe(chain, "mixer", new ItemStack(Items.diamond), 1, gold, bucket,
                ItemFluidDisplay.createStack(FluidRegistry.WATER, 400), lava);
        source.add(bucket);
        source.add(lavaBucket);
        result = CraftableMaterialPull.select(new MaterialChain(chain, Collections.emptySet()), held, source,
                mixer(lavaTank, half));
        check(result.getOrDefault(bucket, 0) == 1 && result.getOrDefault(lavaBucket, 0) == 1
                        && result.getOrDefault(gold, 0) == 1,
                "Reserve the required bucket before choosing a machine to supply the remaining tank inputs");
        source.remove(bucket);
        source.remove(lavaBucket);
        chain.clear();
        addPullRecipe(chain, "mixer", new ItemStack(Items.diamond), 1, gold, iron, water);
        addPullRecipe(chain, "pump", water, 1, new ItemStack(Items.emerald));
        source.add(new ItemStack(Items.emerald));
        result = CraftableMaterialPull.select(new MaterialChain(chain, Collections.emptySet()), held, source, fluids);
        check(result.size() == 1 && result.getOrDefault(gold, 0) == 1,
                "Fluid already in a mixer removes the need to pull inputs for its upstream fluid producer");
        PreparationLayoutChecks.checkFluidShares(can, fluids);

        chain.clear();
        addPullRecipe(chain, "mixer", new ItemStack(Items.diamond), 1, bucket);
        RecipeId consumer = chain.get(0).recipeId;
        addPullRecipe(chain, "pump", water, 1, new ItemStack(Items.emerald));
        MaterialChain graph = new MaterialChain(chain, Collections.emptySet());
        check(!graph.preferredItems.containsKey(graph.inputs(consumer).get(0)),
                "A native water producer cannot supply a physical bucket");
        addPullRecipe(chain, "canner", bucket, 1, gold);
        graph = new MaterialChain(chain, Collections.emptySet());
        BookmarkItem upstream = graph.preferredItems.get(graph.inputs(consumer).get(0));
        check(upstream != null && upstream.recipeId.getHandlerName().equals("canner"),
                "The recipe that makes a filled bucket supplies the physical input");
    }

    private static MachineFluids mixer(MachineSnapshot... machines) {
        return new MachineFluids(Collections.singletonMap("mixer", Arrays.asList(machines)));
    }

    private static void checkExtractedRecipe() {
        List<BookmarkItem> chain = new ArrayList<>();
        ItemStack iron = new ItemStack(Items.iron_ingot);
        addPullRecipe(chain, "item.iron_ingot.name", new ItemStack(Items.stick), 1, iron);
        addPullRecipe(chain, "item.iron_ingot.name", new ItemStack(Items.diamond), 1, iron, new ItemStack(Items.gold_ingot));
        RecipeId picked = chain.get(2).recipeId;
        addPullRecipe(chain, "item.iron_ingot.name", new ItemStack(Items.coal), 1, new ItemStack(Items.emerald));
        PlanSolver solver = new PlanSolver(chain, Collections.emptySet());
        ItemStackAmount carried = ItemStackAmount.of(Collections.singletonList(new ItemStack(Items.iron_ingot, 2)));
        carried.add(new ItemStack(Items.gold_ingot));
        ItemStackAmount empty = new ItemStackAmount();
        check(picked.equals(solver.calculate(carried, empty).preview), "More matching kinds win over a shared input");
        RecipeId other = chain.get(0).recipeId;
        Batch batch = new Batch(other, 1, carried, carried);
        Plan explicit = solver.calculate(carried, empty, batch);
        check(other.equals(explicit.preview), "Explicit extraction beats a closer match");
        Plan automatic = solver.calculate(carried, empty);
        Plan plan = explicit.forMachine(explicit.displaySteps, picked);
        check(picked.equals(plan.preview) && plan.displaySteps.get(0) == diamondStep(plan),
                "A selected NEI recipe takes precedence over a carried batch");
        check(InputHints.preview(null) == null, "Closing inventory hides its recipe preview");
        check(InputHints.matchesPreview(plan, Collections.singletonList(Collections.singletonList(diamondStep(plan)))),
                "Matching machine shows the selected recipe");
        check(!InputHints.matchesPreview(plan, Collections.singletonList(plan.displaySteps.subList(1, plan.displaySteps.size()))),
                "Unrelated machine keeps bookmarks");
        check(InputHints.matchesPreview(automatic, Collections.singletonList(automatic.steps)),
                "A carried match also previews at the corresponding machine");
        check(MachineRecipePanel.local(36, 20, 0.5F) == 32 && MachineRecipePanel.local(19, 20, 1F) == -1,
                "Scaled hover coordinates account for panel origin and outside edges");
        check(solver.calculate(empty, empty).preview == null, "Empty inventory clears the inferred preview");
        Plan staged = solver.calculate(empty, carried);
        RecipeId outside = RecipeId.of(new ItemStack(Items.brick), other.getHandlerName(), Collections.singletonList(iron));
        List<Plan.Step> matching = Collections.singletonList(diamondStep(staged));
        Plan outsideWindow = staged.forMachine(matching, outside);
        check(outsideWindow.preview == null && outsideWindow.displaySteps.equals(staged.displaySteps)
                        && !InputHints.matchesPreview(outsideWindow, Collections.singletonList(matching)),
                "An explicit recipe outside the tree suppresses machine inference and keeps the plan order");
    }

    private static void checkInventoryDisplay() {
        codechicken.nei.Widget background = new codechicken.nei.Widget() {
            @Override public void draw(int x, int y) {}
        };
        codechicken.nei.Widget popup = new codechicken.nei.Widget() {
            @Override public void draw(int x, int y) {}
        };
        background.z = MachineRecipePanel.BACKGROUND_LAYER;
        popup.z = -1;
        check(new codechicken.nei.WidgetZOrder(false).compare(background, popup) < 0,
                "The recipe renders behind even a negative-layer control");
        check(new codechicken.nei.WidgetZOrder(true).compare(background, popup) > 0,
                "Controls receive mouse events before the recipe");

        java.awt.Rectangle shelf = new java.awt.Rectangle(2, 2, 115, 236);
        java.awt.Rectangle preview = MachineRecipePanel.reserve(shelf, 120, 18, 166, 90);
        check(preview != null && !preview.intersects(shelf) && preview.getMaxX() <= 120
                && preview.getMaxY() <= 194 && shelf.width == 115, "Narrow layout keeps bookmark columns and buttons");
        shelf = new java.awt.Rectangle(2, 2, 349, 440);
        preview = MachineRecipePanel.reserve(shelf, 353, 18, 166, 90);
        check(!preview.intersects(shelf) && preview.x > shelf.x && preview.getMaxX() <= 353
                && shelf.height == 440 && (349 - shelf.width) % 18 == 0, "Wide layout uses whole bookmark columns");
        shelf = new java.awt.Rectangle(2, 2, 115, 320);
        preview = MachineRecipePanel.reserve(shelf, 310, 18, 166, 90);
        check(!preview.intersects(shelf) && shelf.width == 115 && shelf.height == 320,
                "Existing left-side gap preserves bookmark size");
        check(MachineRecipePanel.local(52, 30 + MachineRecipePanel.HEADER, 0.5F) == 16,
                "Machine title offsets scaled recipe hover coordinates");
    }

    private static void checkQuantityMatch() {
        List<BookmarkItem> chain = new ArrayList<>();
        addPullRecipe(chain, "item.iron_ingot.name", new ItemStack(Items.stick), 1, new ItemStack(Items.iron_ingot, 2));
        addPullRecipe(chain, "item.gold_ingot.name", new ItemStack(Items.diamond), 1, new ItemStack(Items.iron_ingot, 8));
        addPullRecipe(chain, "item.iron_ingot.name", new ItemStack(Items.coal), 1, new ItemStack(Items.emerald));
        RecipeId small = chain.get(0).recipeId;
        RecipeId large = chain.get(2).recipeId;
        PlanSolver solver = new PlanSolver(chain, Collections.emptySet());
        ItemStackAmount empty = new ItemStackAmount();
        ItemStackAmount carried = ItemStackAmount.of(Collections.singletonList(new ItemStack(Items.gold_ingot)));
        check(solver.calculate(carried, empty).preview == null, "Unrelated inventory does not focus any recipe");
        carried.add(new ItemStack(Items.iron_ingot, 7));
        check(small.equals(solver.calculate(carried, empty).preview), "Craftable wins over closer insufficient stock");
        carried.add(new ItemStack(Items.iron_ingot));
        check(large.equals(solver.calculate(carried, empty).preview), "Closest quantity wins for matching kinds");
        check(small.equals(solver.calculate(carried, empty, new Batch(small, 1, carried, carried)).preview),
                "Explicit focus overrides quantity ranking");
        check(solver.calculate(empty, carried).preview == null, "Staged stock does not count as carried");

        chain.clear();
        addPullRecipe(chain, "item.gold_ingot.name", new ItemStack(Items.stick), 1, new ItemStack(Items.iron_ingot, 7));
        addPullRecipe(chain, "item.iron_ingot.name", new ItemStack(Items.diamond), 4, new ItemStack(Items.iron_ingot, 2));
        addPullRecipe(chain, "item.iron_ingot.name", new ItemStack(Items.coal), 1, new ItemStack(Items.emerald));
        Plan batches = new PlanSolver(chain, Collections.emptySet()).calculate(carried, empty);
        check(batches.preview.equals(chain.get(2).recipeId), "Four exact rounds outrank a closer single craft");
    }

    private static void checkSharedRecipeFocus() {
        List<BookmarkItem> chain = new ArrayList<>();
        ItemStack iron = new ItemStack(Items.iron_ingot);
        ItemStack gold = new ItemStack(Items.gold_ingot);
        ItemStack stick = new ItemStack(Items.stick);
        String handler = "item.iron_ingot.name";
        addPullRecipe(chain, handler, new ItemStack(Items.emerald), 1, gold, iron);
        addPullRecipe(chain, handler, new ItemStack(Items.diamond), 1, stick, iron);
        addPullRecipe(chain, handler, new ItemStack(Items.coal), 1, new ItemStack(Items.brick));
        ItemStackAmount carried = ItemStackAmount.of(Arrays.asList(gold, iron, stick));
        ItemStackAmount staged = ItemStackAmount.of(Collections.singletonList(iron));
        ItemStackAmount extracted = ItemStackAmount.of(Collections.singletonList(stick));
        Batch batch = new Batch(chain.get(3).recipeId, 1, extracted, extracted);
        Plan plan = new PlanSolver(chain, Collections.emptySet()).calculate(carried, staged, batch);
        Plan.Step first = plan.displaySteps.get(0);
        Plan.Step other = plan.steps.stream().filter(step -> chain.get(0).recipeId.equals(step.recipe)).findFirst().get();
        check(first.recipe.hashCode() == other.recipe.hashCode() && first.recipeColor != other.recipeColor,
                "Equal handler and input count still produce distinct colors");
        List<Plan.Step> recipes = Arrays.asList(first, other);
        InputAllocation allocation = new InputAllocation(Arrays.asList(gold, iron, stick), null);
        allocation.allocate(machine(directDualPort(LEFT, Collections.emptyList(), Collections.emptyList())), LEFT, recipes);
        check(allocation.hints.get(iron).get(0).product.getItem() == Items.diamond && !allocation.hints.containsKey(gold),
                "The focused recipe claims the shared iron before the other recipe");
    }

    private static void checkTrackerPriority() {
        List<BookmarkItem> chain = new ArrayList<>();
        ItemStack iron = new ItemStack(Items.iron_ingot, 2);
        ItemStack gold = new ItemStack(Items.gold_ingot);
        addPullRecipe(chain, "item.iron_ingot.name", new ItemStack(Items.stick), 1, new ItemStack(Items.emerald));
        addPullRecipe(chain, "item.iron_ingot.name", new ItemStack(Items.diamond), 8, iron, gold);
        PlanSolver solver = new PlanSolver(chain, Collections.emptySet());
        ItemStackAmount carried = new ItemStackAmount();
        ItemStackAmount staged = ItemStackAmount.of(Arrays.asList(new ItemStack(Items.iron_ingot, 16),
                new ItemStack(Items.gold_ingot, 8)));
        Plan plan = solver.calculate(carried, staged);
        check(plan.displaySteps.equals(plan.steps), "Staged items alone preserve tracker order");
        carried.add(iron);
        plan = solver.calculate(carried, staged);
        check(plan.preview.equals(diamondStep(plan).recipe) && plan.displaySteps.equals(plan.steps),
                "A partial carried match selects the reference and preserves tracker order");
        carried.add(gold);
        plan = solver.calculate(carried, staged);
        check(plan.preview.equals(diamondStep(plan).recipe) && plan.displaySteps.get(0).status == Plan.Status.GATHER,
                "One carried batch selects the reference while missing materials stay in plan order");
        plan = solver.calculate(carried, new ItemStackAmount());
        check(plan.preview.equals(diamondStep(plan).recipe) && diamondStep(plan).status == Plan.Status.WAITING,
                "A partial order remains craftable even without staged stock");
        carried.add(new ItemStack(Items.iron_ingot, 14));
        carried.add(new ItemStack(Items.gold_ingot, 7));
        plan = solver.calculate(carried, staged);
        check(diamondStep(plan).status == Plan.Status.READY && plan.displaySteps.equals(plan.steps),
                "A fully carried order is ready in dependency order");
        plan = solver.calculate(new ItemStackAmount(), staged);
        check(plan.displaySteps.equals(plan.steps), "Removing carried ingredients restores the original order");
    }

    private static void checkStagedReadiness() {
        List<BookmarkItem> chain = new ArrayList<>();
        ItemStack iron = new ItemStack(Items.iron_ingot, 2);
        ItemStack gold = new ItemStack(Items.gold_ingot);
        addPullRecipe(chain, "item.iron_ingot.name", new ItemStack(Items.diamond), 1, iron, gold);
        // Keep a separate step pending so the standalone check does not load the recipe GUI.
        addPullRecipe(chain, "item.iron_ingot.name", new ItemStack(Items.stick), 1, new ItemStack(Items.emerald));
        PlanSolver solver = new PlanSolver(chain, Collections.emptySet());
        ItemStackAmount player = ItemStackAmount.of(Collections.singletonList(gold));
        ItemStackAmount staged = ItemStackAmount.of(Collections.singletonList(iron));
        Plan.Step recipe = diamondStep(solver.calculate(player, staged));
        check(recipe.status == Plan.Status.STAGED, "A recipe with enough stock across both inventories is purple");
        check(HudOverlay.color(recipe, true) == HudOverlay.color(Plan.Status.STAGED),
                "The workbench color preserves purple steps");
        check(MachineReadiness.evaluate(recipe, null).status == Plan.Status.STAGED,
                "Markers retain the staged status when machine inventory is unavailable");
        check(MachineReadiness.evaluate(recipe,
                machine(directDualPort(LEFT, Collections.singletonList(new ItemStack(Items.iron_ingot)),
                        Collections.emptyList()))).status == Plan.Status.STAGED,
                "A machine covering part of the staged amount still needs staged materials");
        check(MachineReadiness.evaluate(recipe,
                machine(directDualPort(LEFT, Collections.singletonList(iron), Collections.emptyList()))).status
                == Plan.Status.READY, "A machine with the staged quantity loaded no longer requires it");
        player.add(iron);
        check(diamondStep(solver.calculate(player, staged)).status == Plan.Status.READY,
                "Matching stock does not turn a recipe purple when the player already carries enough");
        player.remove(iron);
        staged.put(iron, 1);
        recipe = diamondStep(solver.calculate(player, staged));
        check(recipe.status == Plan.Status.WAITING, "Partial staged stock does not make a recipe ready");
        check(MachineReadiness.evaluate(recipe,
                machine(directDualPort(LEFT, Collections.singletonList(new ItemStack(Items.iron_ingot)),
                        Collections.emptyList()))).status == Plan.Status.STAGED,
                "Machine stock covers the true shortage before the remaining staged quantity");
    }

    private static void checkFavorites() throws IOException {
        File file = File.createTempFile("favorites", ".dat", new File("."));
        file.deleteOnExit();
        ConfigSet world = new ConfigSet(file);
        Set<String> mixer = Collections.singleton("mixer");
        MachineFavorites favorites = new MachineFavorites();
        favorites.load(world, -1);
        check(favorites.allows("mixer", RIGHT), "All compatible machines start visible");
        favorites.edit(mixer, LEFT, MachineFavorites.Edit.ADD);
        check(!favorites.allows("mixer", RIGHT) && favorites.allows("press", RIGHT),
                "A preference filters only its own recipe category");
        favorites.edit(mixer, RIGHT, MachineFavorites.Edit.ADD);
        favorites.load(world, 0);
        ChunkPosition other = new ChunkPosition(3, 64, -7);
        check(favorites.allows("mixer", other), "Preferences are local to a dimension");
        favorites.edit(mixer, other, MachineFavorites.Edit.ADD);
        favorites.load(new ConfigSet(file), -1);
        check(favorites.allows("mixer", LEFT) && favorites.allows("mixer", RIGHT) && !favorites.allows("mixer", other),
                "Multiple coordinates survive a world reload");
        RecipeMachines.Category category = new RecipeMachines.Category("mixer", Arrays.asList(
                new PositionedStack(new ItemStack(Blocks.wool, 1, 1), 0, 0),
                new PositionedStack(new ItemStack(Blocks.wool, 1, 2), 0, 0)), null);
        check(!category.matches(Blocks.wool, new ItemStack(Blocks.wool, 1, 3))
                && category.matches(Blocks.wool, new ItemStack(Blocks.wool, 1, 2)) && favorites.allows("mixer", LEFT),
                "A different compatible machine can reuse a favorite coordinate");
        favorites.edit(mixer, LEFT, MachineFavorites.Edit.ALL_OTHER);
        check(!favorites.allows("mixer", RIGHT) && favorites.allows("mixer", LEFT), "Keep only the targeted favorite");
        favorites.edit(mixer, RIGHT, MachineFavorites.Edit.ALL_OTHER);
        check(favorites.allows("mixer", other) && !favorites.edit(mixer, RIGHT, MachineFavorites.Edit.REMOVE),
                "Clearing other favorites never adds an unmarked target");
        favorites.edit(mixer, LEFT, MachineFavorites.Edit.ADD);
        favorites.edit(mixer, RIGHT, MachineFavorites.Edit.ADD);
        favorites.edit(mixer, LEFT, MachineFavorites.Edit.REMOVE);
        check(!favorites.allows("mixer", LEFT), "Removing one favorite keeps the others");
        favorites.edit(mixer, LEFT, MachineFavorites.Edit.ALL);
        check(favorites.allows("mixer", other), "Clearing a category restores automatic display");
        favorites.load(world, 0);
        check(!favorites.allows("mixer", LEFT), "Edits preserve other dimensions");
    }

    private static void checkRecipeTabs() throws IOException {
        Map<String, String> names = new LinkedHashMap<>();
        names.put("a", "Cutter");
        names.put("b", "Mixer");
        names.put("c", "Press");
        names.put("d", "Washer");
        RecipeTabLists lists = new RecipeTabLists(RecipeTabRules.EMPTY, names);
        lists.drop("c", true, 0);
        lists.drop("b", true, 0);
        lists.search("CUT");
        lists.drop("c", false, 0);
        check(lists.rows(false).equals(Collections.singletonList("a")), "Filtered drops immediately respect the search");
        lists.search("e");
        lists.drop("d", false, 0);
        lists.search("");
        check(lists.rows(false).equals(Arrays.asList("a", "d", "c")), "Filtering blocks tail reordering and preserves every row");
        lists.drop("c", false, 0);
        lists.toggle("a");
        RecipeTabRules rules = lists.rules();
        check(rules.tail.equals(Arrays.asList("c", "a", "d")), "Remaining tabs keep their custom order");

        List<String> original = Arrays.asList("a", "d", "c", "b");
        List<String> visible = rules.apply(new ArrayList<>(original), Function.identity(), null);
        check(visible.equals(Arrays.asList("b", "c", "d")),
                "A hidden first handler is absent before NEI chooses its default recipe");
        check(rules.apply(new ArrayList<>(original), Function.identity(), "a").get(2).equals("a"),
                "An explicit target gets a real tab for this query");
        check(rules.apply(new ArrayList<>(Collections.singletonList("a")), Function.identity(), null).isEmpty(),
                "An all-hidden query returns no handlers");
        lists.drop("b", false, 0);
        lists.toggle("a");
        visible = lists.rules().apply(new ArrayList<>(original), Function.identity(), null);
        check(visible.equals(original), "An empty priority list restores NEI ordering");

        File file = File.createTempFile("tabs", ".cfg", new File("."));
        file.deleteOnExit();
        Files.write(file.toPath(), Arrays.asList("machines {", "    B:manualAssign=true", "    I:radius=31", "}",
                "recipetabs {", "    S:order <", "        b", "     >", "    S:hidden <", "        a", "     >", "}"),
                StandardCharsets.UTF_8);
        ReflectionHelper.setPrivateValue(FMLInjectionData.class, null, new File("."), "minecraftHome");
        Settings.initialize(file);
        check(!Settings.file.hasKey("machines", "manualAssign") && Settings.machineRadius == 31,
                "Upgrading removes the retired machine setting and retains the marker radius");
        check(Settings.recipeTabs.order.equals(Collections.singletonList("b")) && Settings.recipeTabs.isHidden("a")
                && Settings.recipeTabs.tail.isEmpty(), "Older tab settings load with the native tail order");
        check(Settings.showReusableItems, "Reusable items are visible by default");
        Settings.storeRecipeTabs(rules);
        Settings.sync();
        Settings.reload();
        check(Settings.recipeTabs.sameAs(rules), "The tab lists and visibility survive a configuration reload");
    }

    private static void checkInputIcons() {
        Item circuit = Items.dye;
        ItemStack mold = new ItemStack(Items.brick, 0);
        List<BookmarkItem> chain = new ArrayList<>();
        addPullRecipe(chain, "item.iron_ingot.name", new ItemStack(Items.diamond), 1,
                mold, new ItemStack(Items.gold_ingot), new ItemStack(circuit, 0, 7), mold, new ItemStack(Items.glass_bottle, 0));
        PlanSolver solver = new PlanSolver(chain, Collections.emptySet());
        ReflectionHelper.setPrivateValue(PlanSolver.class, solver, circuit, "programmedCircuit");
        Plan.Step step = diamondStep(solver.calculate(new ItemStackAmount(), new ItemStackAmount()));
        List<ItemStack> icons = step.inputIcons();
        check(icons.size() == 3 && icons.get(0).getItem() == circuit && icons.get(1).getItem() == Items.brick
                && icons.get(2).getItem() == Items.glass_bottle && step.circuitSuffix.equals("[7]"),
                "Circuits precede distinct reusable items and keep their numeric suffix: " + icons + " " + step.circuitSuffix);
        check(mold.stackSize == 0 && icons.get(1).stackSize == 1, "Icon rendering preserves zero-count ingredients");
        Settings.showReusableItems = false;
        check(step.inputIcons().size() == 1 && step.inputIcons().get(0).getItem() == circuit,
                "The display toggle applies to an existing plan and preserves its circuit");
        ItemStack gold = new ItemStack(Items.gold_ingot);
        ItemStack setting = new ItemStack(circuit, 1, 7);
        ItemStack die = new ItemStack(Items.brick);
        ItemStack lens = new ItemStack(Items.glass_bottle);
        MachineSnapshot machine = machine(orderedPort(LEFT, MachineSnapshot.ITEM, 0,
                Collections.emptyList(), Collections.emptyList()));
        List<ItemStack> inventory = Arrays.asList(gold, setting, die, lens);
        InputAllocation physical = new InputAllocation(inventory, null);
        physical.allocate(machine, LEFT, Collections.singletonList(step));
        check(physical.hints.size() == 3 && !physical.hints.containsKey(setting)
                && physical.hints.get(die).get(0).amount == 1 && physical.hints.containsKey(lens),
                "The circuit is virtual and repeated tools are suggested once even when HUD icons are off");
        List<ItemStack> circuits = physical.hints.get(gold).get(0).circuits;
        check(circuits.size() == 1 && circuits.get(0).getItemDamage() == 7 && circuits.get(0).getItem() == circuit,
                "The hint keeps the programmed circuit setting separate from reusable tools");
        InputAllocation selector = new InputAllocation(inventory, null, Collections.singletonList(mold));
        selector.allocate(machine, LEFT, Collections.singletonList(step));
        check(selector.hints.size() == 2 && selector.hints.containsKey(gold) && selector.hints.containsKey(lens),
                "A mold selector suppresses only tools in its catalog");
        InputAllocation essentials = new InputAllocation(Collections.singletonList(gold), null);
        essentials.allocate(machine, LEFT, Collections.singletonList(step));
        check(essentials.hints.containsKey(gold), "Missing tools and circuit settings do not block the consumable");
        List<BookmarkItem> consumed = new ArrayList<>();
        addPullRecipe(consumed, "item.iron_ingot.name", new ItemStack(Items.diamond), 2, gold.copy(), setting.copy());
        PlanSolver paid = new PlanSolver(consumed, Collections.emptySet());
        ReflectionHelper.setPrivateValue(PlanSolver.class, paid, circuit, "programmedCircuit");
        Plan.Step paidStep = diamondStep(paid.calculate(new ItemStackAmount(), new ItemStackAmount()));
        gold.stackSize = 2;
        InputAllocation shortCircuit = new InputAllocation(inventory, null);
        shortCircuit.allocate(machine, LEFT, Collections.singletonList(paidStep));
        check(shortCircuit.hints.isEmpty(), "One consumed circuit cannot cover two crafts");
        setting.stackSize = 2;
        InputAllocation complete = new InputAllocation(inventory, null, Collections.singletonList(setting));
        complete.allocate(machine, LEFT, Collections.singletonList(paidStep));
        check(complete.hints.get(setting).get(0).amount == 2, "Consumed circuits retain their full input quantity");
        Settings.showReusableItems = true;
    }

    private static void checkInputHints() {
        ItemStack iron = new ItemStack(Items.iron_ingot, 6);
        ItemStack gold = new ItemStack(Items.gold_ingot, 2);
        ItemStack spare = new ItemStack(Items.iron_ingot, 64);
        List<BookmarkItem> tree = new ArrayList<>();
        addPullRecipe(tree, "item.iron_ingot.name", new ItemStack(Items.diamond), 2,
                new ItemStack(Items.iron_ingot, 3), new ItemStack(Items.gold_ingot));
        addPullRecipe(tree, "item.iron_ingot.name", new ItemStack(Items.stick), 1, new ItemStack(Items.emerald));
        PlanSolver solver = new PlanSolver(tree, Collections.emptySet());
        Plan.Step recipe = diamondStep(solver.calculate(ItemStackAmount.of(Collections.singletonList(iron)),
                ItemStackAmount.of(Collections.singletonList(gold))));
        List<Plan.Step> steps = Collections.singletonList(recipe);
        MachineSnapshot.Port bus = orderedPort(LEFT, MachineSnapshot.ITEM, 0, Collections.emptyList(), Collections.emptyList());
        MachineSnapshot.Port other = orderedPort(RIGHT, MachineSnapshot.ITEM, 1, Collections.singletonList(gold), Collections.emptyList());
        MachineSnapshot empty = machine(bus);
        List<ItemStack> held = Arrays.asList(iron, spare);
        InputAllocation missing = new InputAllocation(held, null);
        missing.allocate(empty, LEFT, steps);
        check(recipe.status == Plan.Status.STAGED && missing.hints.isEmpty(), "Staged gold cannot enable the iron slots");
        InputAllocation lifted = new InputAllocation(held, gold);
        lifted.allocate(empty, LEFT, steps);
        check(lifted.hints.size() == 1 && lifted.hints.get(iron).get(0).amount == 6
                && lifted.hints.get(iron).get(0).product.getItem() == Items.diamond,
                "The cursor keeps the other input ready and only the six needed ingots are assigned");
        MachineSnapshot loaded = machine(bus, other).withOpenItems(LEFT, Collections.singletonList(new ItemStack(Items.iron_ingot, 4)));
        InputAllocation partial = new InputAllocation(held, null);
        partial.allocate(loaded, LEFT, steps);
        check(partial.hints.get(iron).get(0).amount == 2, "Two local ingots remain after crediting both buses");
        InputAllocation removed = new InputAllocation(held, null);
        removed.allocate(loaded.withOpenItems(RIGHT, Collections.emptyList()), LEFT, steps);
        check(removed.hints.isEmpty(), "An emptied open port overrides the previous snapshot immediately");
        InputAllocation separated = new InputAllocation(held, null);
        separated.allocate(new MachineSnapshot(true, true, Collections.emptyList(), loaded.ports), LEFT, steps);
        check(separated.hints.isEmpty(), "An isolated bus cannot credit another bus's items");
        MachineSnapshot.Port me = new MachineSnapshot.Port(RIGHT, MachineSnapshot.ITEM, -1, false, true, 1, 0,
                Collections.singletonList(gold), Collections.emptyList());
        InputAllocation network = new InputAllocation(held, null);
        network.allocate(machine(bus, me), LEFT, steps);
        check(network.hints.isEmpty(), "Stocking bus network contents are excluded from window hints");
        MachineReadiness.Demand metal = new MachineReadiness.Demand(Arrays.asList(iron, gold), Collections.emptyList(), 2, 2);
        MachineReadiness.Demand exact = new MachineReadiness.Demand(Collections.singletonList(iron), Collections.emptyList(), 6, 6);
        Plan.Step flex = hintStep(Items.emerald, Arrays.asList(metal, exact), Collections.emptyList());
        InputAllocation variants = new InputAllocation(Arrays.asList(iron, gold), null);
        variants.allocate(empty, LEFT, Collections.singletonList(flex));
        check(variants.hints.get(iron).get(0).amount == 6 && variants.hints.get(gold).get(0).amount == 2
                && variants.hints.get(iron).get(0).color == variants.hints.get(gold).get(0).color,
                "A flexible input yields iron to the exact input and shares the family color");
        InputAllocation families = new InputAllocation(Arrays.asList(iron, gold, spare), null);
        families.allocate(empty, LEFT, Arrays.asList(recipe, flex));
        check(families.hints.get(iron).get(0).color != families.hints.get(spare).get(0).color
                && families.hints.get(spare).get(0).amount == 8, "Two prepared steps have distinct colors and reserve disjoint counts");
        InputAllocation overlap = new InputAllocation(Arrays.asList(iron, gold), null);
        overlap.allocate(empty, LEFT, Arrays.asList(flex, recipe));
        check(overlap.hints.get(iron).size() == 1, "Two recipes cannot both spend the same six ingots");
        InputAllocation rollback = new InputAllocation(Arrays.asList(iron, gold), null);
        Plan.Step wet = hintStep(Items.stick, Arrays.asList(exact, demand(1200, 1200, FluidRegistry.WATER)), Collections.emptyList());
        rollback.allocate(machine(bus, port(RIGHT, -1, true, stock(FluidRegistry.WATER, 1200))), LEFT, Arrays.asList(wet, recipe));
        check(rollback.hints.get(iron).get(0).product.getItem() == Items.diamond,
                "An incomplete fluid step releases its items, even when a network advertises enough water");
        ItemStack bucket = new ItemStack(Items.water_bucket);
        InputAllocation fluid = new InputAllocation(Arrays.asList(iron, bucket), null);
        fluid.allocate(machine(bus, port(RIGHT, -1, false, stock(FluidRegistry.WATER, 200))), null, Collections.singletonList(wet));
        check(fluid.hints.get(bucket).get(0).quantity().equals("1000 L") && fluid.hints.get(iron).get(0).quantity().equals("6"),
                "A bucket contributes litres while ingots retain their item count");
        InputAllocation topUp = new InputAllocation(Arrays.asList(iron, bucket), null);
        topUp.allocate(machine(bus, port(RIGHT, -1, false, stock(FluidRegistry.WATER, 1056))), null,
                Collections.singletonList(wet));
        InputAllocation.Hint pour = topUp.hints.get(bucket).get(0);
        check(pour.quantity().equals("144 L") && StackInfo.getFluid(pour.fluidIcon).isFluidStackIdentical(stock(FluidRegistry.WATER, 144)),
                "The fluid icon and quantity show the exact shortfall even for a whole bucket");
        Plan.Step ordered = hintStep(Items.diamond, Arrays.asList(exact, metal), Arrays.asList(
                new MachineReadiness.OrderedInput(0, iron, Collections.singletonList(iron)),
                new MachineReadiness.OrderedInput(1, gold, Collections.singletonList(gold))));
        InputAllocation line = new InputAllocation(Arrays.asList(iron, gold), null);
        line.allocate(orderedMachine(bus, other), LEFT, Collections.singletonList(ordered));
        check(line.hints.size() == 1 && line.hints.containsKey(iron), "An assembly bus only requests its own indexed material");
        InputAllocation shortLine = new InputAllocation(held, null);
        shortLine.allocate(orderedMachine(bus, me), LEFT, Collections.singletonList(ordered));
        check(shortLine.hints.isEmpty(), "An ordered input cannot be backed by ME storage");
        InputAllocation shared = new InputAllocation(Collections.singletonList(spare), null);
        Plan.Step second = hintStep(Items.stick, Collections.singletonList(exact), Collections.emptyList());
        shared.allocate(empty, LEFT, Arrays.asList(flex, second));
        check(shared.hints.get(spare).size() == 2 && shared.hints.get(spare).get(0).amount == 8
                && shared.hints.get(spare).get(1).amount == 6, "A shared stack exposes each product's own input count");
        shared.allocate(empty, LEFT, Collections.singletonList(second));
        check(shared.hints.get(spare).size() == 2, "A second controller on one shared hatch cannot duplicate a step");
        ItemStack mold = new ItemStack(Items.glass_bottle);
        MachineReadiness.Demand reusable = new MachineReadiness.Demand(Collections.singletonList(mold), Collections.emptyList(), 0, 0);
        Plan.Step molded = hintStep(Items.stick, Arrays.asList(exact, reusable), Collections.emptyList());
        InputAllocation noMold = new InputAllocation(held, null);
        noMold.allocate(empty, LEFT, Collections.singletonList(molded));
        check(noMold.hints.size() == 1 && noMold.hints.containsKey(iron), "A missing mold does not block the iron");
        InputAllocation molding = new InputAllocation(Arrays.asList(iron, mold), null);
        molding.allocate(empty, LEFT, Collections.singletonList(molded));
        check(molding.hints.get(mold).get(0).amount == 1, "Only one reusable mold is requested");
        InputAllocation inMachine = new InputAllocation(Arrays.asList(iron, mold), null);
        inMachine.allocate(empty.withOpenItems(LEFT, Collections.singletonList(mold.copy())), LEFT, Collections.singletonList(molded));
        check(inMachine.hints.size() == 1 && inMachine.hints.containsKey(iron), "An installed mold needs no second copy");
        InputAllocation toolOnly = new InputAllocation(Collections.singletonList(mold), null);
        toolOnly.allocate(empty, LEFT, Collections.singletonList(molded));
        check(toolOnly.hints.isEmpty(), "A tool is suggested only when the consumables are ready");
        ItemStack zero = new ItemStack(Items.glass_bottle, 0);
        Plan.Step orderedTool = hintStep(Items.stick, Arrays.asList(exact, reusable), Arrays.asList(
                new MachineReadiness.OrderedInput(0, iron, Collections.singletonList(iron)),
                new MachineReadiness.OrderedInput(1, zero, Collections.singletonList(zero))));
        InputAllocation firstBus = new InputAllocation(held, null);
        firstBus.allocate(orderedMachine(bus), LEFT, Collections.singletonList(orderedTool));
        check(firstBus.hints.containsKey(iron) && MachineReadiness.evaluate(orderedTool,
                orderedMachine(bus).withOpenItems(LEFT, Collections.singletonList(iron))).status == Plan.Status.READY,
                "An optional ordered tool requires neither stock nor an extra input bus");
        InputAllocation toolBus = new InputAllocation(Arrays.asList(iron, mold), null);
        toolBus.allocate(orderedMachine(bus, other).withOpenItems(RIGHT, Collections.emptyList()), RIGHT,
                Collections.singletonList(orderedTool));
        check(toolBus.hints.size() == 1 && toolBus.hints.containsKey(mold), "An ordered tool is suggested on its own bus");
        ItemStack brick = new ItemStack(Items.brick, 2);
        MachineReadiness.Demand flexible = new MachineReadiness.Demand(Arrays.asList(iron, brick), Collections.emptyList(), 2, 2);
        InputAllocation installed = new InputAllocation(Collections.singletonList(brick), null);
        installed.allocate(empty.withOpenItems(LEFT, Arrays.asList(new ItemStack(Items.iron_ingot, 2), gold)), LEFT,
                Collections.singletonList(hintStep(Items.stick, Arrays.asList(flexible, metal), Collections.emptyList())));
        check(installed.hints.isEmpty(), "Compatible inputs already in the machine take precedence over carried variants");
    }

    private static void checkSharedFluidHints() {
        MachineSnapshot dual = machine(directDualPort(LEFT, Collections.emptyList(), Collections.emptyList()));
        ItemStack bucket = new ItemStack(Items.water_bucket);
        ItemStack iron = new ItemStack(Items.iron_ingot, 4);
        MachineReadiness.Demand metal = new MachineReadiness.Demand(Collections.singletonList(iron), Collections.emptyList(), 1, 1);
        MachineReadiness.Demand whole = new MachineReadiness.Demand(Collections.singletonList(bucket), Collections.emptyList(), 1, 1);
        Plan.Step filledBucket = hintStep(Items.stick, Collections.singletonList(whole), Collections.emptyList());
        List<Plan.Step> steps = Arrays.asList(
                hintStep(Items.diamond, Arrays.asList(metal, demand(144, 144, FluidRegistry.WATER)), Collections.emptyList()),
                filledBucket,
                hintStep(Items.emerald, Arrays.asList(metal, demand(576, 576, FluidRegistry.WATER)), Collections.emptyList()),
                hintStep(Items.gold_ingot, Arrays.asList(metal, demand(280, 280, FluidRegistry.WATER)), Collections.emptyList()),
                hintStep(Items.brick, Arrays.asList(metal, demand(1, 1, FluidRegistry.WATER)), Collections.emptyList()));
        InputAllocation allocation = new InputAllocation(Arrays.asList(iron, bucket), null);
        allocation.allocate(dual, LEFT, steps);
        List<InputAllocation.Hint> fluid = allocation.hints.get(bucket);
        check(fluid.size() == 3 && fluid.get(0).amount == 144 && fluid.get(1).amount == 576 && fluid.get(2).amount == 280
                && allocation.hints.get(iron).size() == 3, "Three recipes share exactly one bucket by volume");
        check(fluid.get(0).color != fluid.get(1).color && fluid.get(2).color == allocation.hints.get(iron).get(2).color,
                "Each portion keeps the color of its recipe");
        InputAllocation poured = new InputAllocation(Collections.singletonList(iron), null);
        poured.allocate(machine(directDualPort(LEFT, Collections.emptyList(),
                Collections.singletonList(stock(FluidRegistry.WATER, 1000)))), LEFT, steps);
        check(poured.hints.get(iron).size() == 3 && poured.hints.get(iron).get(2).product == fluid.get(2).product,
                "Pouring the container into the hatch keeps the same recipes highlighted");
        InputAllocation physical = new InputAllocation(Arrays.asList(iron, bucket), null);
        physical.allocate(dual, LEFT, Arrays.asList(filledBucket, steps.get(0)));
        check(physical.hints.size() == 1 && physical.hints.get(bucket).get(0).fluidIcon == null,
                "A bucket reserved as a physical item supplies no fluid");
    }

    private static Plan.Step hintStep(Item product, List<MachineReadiness.Demand> demands,
            List<MachineReadiness.OrderedInput> ordered) {
        return new Plan.Step(Plan.Status.WAITING, 1, "", "", Collections.emptyList(), Collections.emptyList(),
                Collections.singletonList(new Plan.Product(new ItemStack(product), 1, false)), demands, ordered);
    }

    private static Plan.Step diamondStep(Plan plan) {
        return plan.steps.stream().filter(step -> step.items.get(0).icon.getItem() == Items.diamond).findFirst().get();
    }

    private static void addPullRecipe(List<BookmarkItem> chain, ItemStack output, long count, ItemStack... inputs) {
        addPullRecipe(chain, "crafting", output, count, inputs);
    }

    private static void addPullRecipe(List<BookmarkItem> chain, String handler, ItemStack output, long count,
            ItemStack... inputs) {
        RecipeId recipe = RecipeId.of(output, handler, Arrays.asList(inputs));
        chain.add(BookmarkItem.builder(0, output).recipeId(recipe).type(BookmarkItemType.RESULT)
                .factor(StackInfo.getAmount(output)).multiplier(count)
                .permutations(BookmarkItem.Builder.generatePermutations(output)).build());
        for (ItemStack input : inputs) {
            chain.add(BookmarkItem.builder(0, input).recipeId(recipe).type(BookmarkItemType.INGREDIENT)
                    .factor(StackInfo.getAmount(input)).permutations(BookmarkItem.Builder.generatePermutations(input)).build());
        }
    }

    private static void checkCombinedInputs() {
        ItemStack iron = new ItemStack(Items.iron_ingot, 2);
        MachineReadiness.Demand item = new MachineReadiness.Demand(Collections.singletonList(iron),
                Collections.emptyList(), 2, 2);
        MachineReadiness.Demand fluid = demand(1000, 1000, A);
        List<MachineSnapshot.Port> empty = Arrays.asList(
                directDualPort(LEFT, Collections.emptyList(), Collections.emptyList()),
                port(RIGHT, -1, false));
        MachineReadiness.Result both = MachineReadiness.evaluate(step(item, fluid),
                new MachineSnapshot(true, false, Collections.emptyList(), empty));
        check(both.routes.equals(Collections.singletonMap(LEFT, MachineSnapshot.BOTH)),
                "An empty dual hatch routes both materials to its single position");
        MachineSnapshot.Port filled = directDualPort(LEFT, Collections.singletonList(iron), Collections.singletonList(stock(A, 1000)));
        check(MachineReadiness.evaluate(step(item, fluid), machine(filled)).status == Plan.Status.READY,
                "A dual hatch supplies both kinds of material to its own recipe group");
        MachineSnapshot.Port partial = directDualPort(LEFT, Collections.singletonList(iron), Collections.emptyList());
        check(MachineReadiness.evaluate(step(item, fluid), machine(partial)).routes.equals(
                Collections.singletonMap(LEFT, MachineSnapshot.FLUID)), "A partially stocked dual hatch asks for the missing material only");
        check(MachineReadiness.evaluate(step(item, fluid), machine(partial, port(RIGHT, -1, false, stock(A, 1000))))
                .status == Plan.Status.WAITING, "An independent dual hatch cannot borrow fluid from a different group");
        MachineSnapshot.Port pattern = new MachineSnapshot.Port(LEFT, MachineSnapshot.BOTH, -1, true,
                Collections.emptyList(), Collections.emptyList());
        check(MachineReadiness.evaluate(step(item, fluid), machine(pattern)).routes.isEmpty(),
                "An AE pattern buffer does not offer a manual fill target");

        MachineSnapshot.Port bus = new MachineSnapshot.Port(LEFT, MachineSnapshot.ITEM, -1, false, false, 0, 0,
                Collections.emptyList(), Collections.emptyList());
        MachineSnapshot.Port delegate = orderedPort(LEFT, MachineSnapshot.FLUID, 0, Collections.emptyList(), Collections.emptyList());
        Plan.Step ordered = new Plan.Step(Plan.Status.WAITING, 1, "", "", Collections.emptyList(),
                Collections.emptyList(), Collections.emptyList(),
                Arrays.asList(item, fluid), Arrays.asList(new MachineReadiness.OrderedInput(0, iron, Collections.singletonList(iron)),
                        new MachineReadiness.OrderedInput(0, stock(A, 1000))));
        check(MachineReadiness.evaluate(ordered, orderedMachine(bus, delegate)).routes.equals(
                Collections.singletonMap(LEFT, MachineSnapshot.BOTH)), "Separate ordered roles at one position share a single route");
    }

    private static void checkInputFocus() {
        ChunkPosition casing = new ChunkPosition(5, 64, -7);
        ChunkPosition gap = new ChunkPosition(6, 64, -7);
        ChunkPosition spareHatch = new ChunkPosition(7, 64, -7);
        MachineSnapshot snapshot = new MachineSnapshot(true, false, Arrays.asList(LEFT, casing, RIGHT),
                Arrays.asList(directDualPort(RIGHT, Collections.emptyList(), Collections.emptyList()), port(spareHatch, -1, false)));
        MachineTracker.Marker marker = new MachineTracker.Marker(LEFT, null, Collections.emptyList(), Collections.emptyList(),
                Collections.emptyList(), snapshot, new MachineShape(LEFT, snapshot.structure),
                Collections.singletonMap(RIGHT, MachineSnapshot.ITEM));
        check(marker.ownsInputBlock(LEFT) && marker.ownsInputBlock(casing) && marker.ownsInputBlock(RIGHT),
                "Aiming at any physical structure member can reveal its inputs");
        check(!marker.ownsInputBlock(gap) && marker.ownsInputBlock(spareHatch),
                "A structure gap cannot activate hints and a registered hatch can identify its machine");
        MachineTracker.InputMarker input = new MachineTracker.InputMarker(RIGHT);
        input.add(marker, MachineSnapshot.ITEM);
        check("combined_item".equals(input.labelKey(MachineSnapshot.ITEM))
                && "combined_fluid".equals(input.labelKey(MachineSnapshot.FLUID))
                && "both".equals(input.labelKey(MachineSnapshot.BOTH)),
                "Combined labels retain port identity and reflect the material still needed");

        MachineSnapshot split = machine(new MachineSnapshot.Port(RIGHT, MachineSnapshot.ITEM, -1, false,
                Collections.emptyList(), Collections.emptyList()), port(RIGHT, -1, false));
        MachineTracker.Marker assembly = new MachineTracker.Marker(LEFT, null, Collections.emptyList(), Collections.emptyList(),
                Collections.emptyList(), split, new MachineShape(LEFT, Collections.emptyList()),
                Collections.singletonMap(RIGHT, MachineSnapshot.FLUID));
        MachineTracker.InputMarker splitInput = new MachineTracker.InputMarker(RIGHT);
        splitInput.add(assembly, MachineSnapshot.FLUID);
        check(assembly.ownsInputBlock(RIGHT) && "combined_fluid".equals(splitInput.labelKey(MachineSnapshot.FLUID)),
                "An assembly with split roles retains the same physical target and combined label");
    }

    private static MachineSnapshot.Port directDualPort(ChunkPosition pos, List<ItemStack> items, List<FluidStack> fluids) {
        return new MachineSnapshot.Port(pos, MachineSnapshot.BOTH, -1, true, false, MachineSnapshot.DIRECT_DUAL_INPUT, 2,
                items, fluids);
    }

    private static void checkSilhouettes() {
        MachineSilhouette projector = new MachineSilhouette();
        float[] orthographic = {
                0.2F, 0, 0, 0,
                0, 0.2F, 0, 0,
                0, 0, 0.2F, 0,
                0, 0, 0, 1
        };
        List<ChunkPosition> ring = new ArrayList<>();
        for (int x = -2; x <= 2; x++) {
            for (int y = -2; y <= 2; y++) {
                if (Math.abs(x) == 2 || Math.abs(y) == 2) {
                    ring.add(new ChunkPosition(x, y, 0));
                }
            }
        }
        ring.add(new ChunkPosition(0, 0, 0));
        MachineShape hollow = new MachineShape(ring.get(0), ring);
        Path2D.Double front = projector.outline(hollow, orthographic, 0, 0, 0);
        check(countContours(front) == 1 && front.contains(-0.1, -0.1), "An enclosed aperture and its interior island leave no outline");

        float[] sideways = {
                0, 0, -0.2F, 0,
                0, 0.2F, 0, 0,
                0.2F, 0, 0, 0,
                0, 0, 0, 1
        };
        Path2D.Double side = projector.outline(hollow, sideways, 0, 0, 0);
        check(countContours(side) == 1 && side.getBounds2D().getWidth() < front.getBounds2D().getWidth() / 4,
                "Rotating the camera changes the silhouette");

        ChunkPosition origin = new ChunkPosition(0, 0, 0);
        MachineShape elbow = new MachineShape(origin, Arrays.asList(origin, new ChunkPosition(0, 1, 0), new ChunkPosition(1, 0, 0)));
        Path2D.Double concave = projector.outline(elbow, orthographic, 0, 0, 0);
        check(countContours(concave) == 1 && concave.contains(0.3, 0.1) && !concave.contains(0.3, 0.3),
                "A notch open to the exterior keeps its concave boundary");
        List<ChunkPosition> detached = Arrays.asList(origin, new ChunkPosition(2, 0, 0));
        check(countContours(projector.outline(new MachineShape(origin, detached), orthographic, 0, 0, 0)) == 2,
                "Detached visible components get separate outer contours");

        float near = 0.1F, far = 100;
        float[] perspective = {
                1, 0, 0, 0,
                0, 1, 0, 0,
                0, 0, -(far + near) / (far - near), -1,
                0, 0, -2 * far * near / (far - near), 0
        };
        ChunkPosition nearBlock = new ChunkPosition(0, 0, -5), farBlock = new ChunkPosition(0, 0, -8);
        Path2D.Double occluded = projector.outline(new MachineShape(nearBlock, Arrays.asList(nearBlock, farBlock)),
                perspective, 0.5, 0.5, 0);
        check(countContours(occluded) == 1 && Math.abs(occluded.getBounds2D().getWidth() - 0.25) < 1e-7,
                "A rear component covered by a nearer one contributes no line");
        Path2D.Double close = projector.outline(new MachineShape(origin, Collections.singletonList(origin)),
                perspective, 0.5, 0.5, 0.5);
        check(countContours(close) == 1 && close.contains(-1, -1, 2, 2) && close.getBounds2D().getWidth() < 11,
                "Near-plane intersections stay finite and do not draw fake borders at viewport edges");
        check(countContours(projector.outline(new MachineShape(origin, Collections.singletonList(origin)),
                perspective, 0.5, 0.5, -0.5)) == 0, "Geometry behind the camera contributes no outline");
    }

    private static int countContours(Path2D path) {
        int count = 0;
        double[] point = new double[2];
        for (PathIterator it = path.getPathIterator(null); !it.isDone(); it.next()) {
            if (it.currentSegment(point) == PathIterator.SEG_CLOSE) {
                count++;
            }
        }
        return count;
    }

    private static void checkOrderedInputs() {
        ItemStack iron = new ItemStack(Items.iron_ingot, 2);
        List<ItemStack> alternatives = Collections.singletonList(iron);
        List<MachineReadiness.OrderedInput> inputs = Arrays.asList(
                new MachineReadiness.OrderedInput(0, iron, alternatives),
                new MachineReadiness.OrderedInput(1, iron, alternatives), new MachineReadiness.OrderedInput(0, stock(B, 400)),
                new MachineReadiness.OrderedInput(1, stock(A, 600)));
        List<MachineReadiness.Demand> demands = Arrays.asList(demand(600, 600, A), demand(400, 400, B),
                new MachineReadiness.Demand(alternatives, Collections.emptyList(), 4, 4));
        Plan.Step step = new Plan.Step(Plan.Status.WAITING, 1, "", "", Collections.emptyList(), Collections.emptyList(),
                Collections.emptyList(), demands, inputs);
        ChunkPosition fluidA = new ChunkPosition(0, 64, 2), fluidB = new ChunkPosition(0, 64, 3);
        MachineSnapshot.Port ironLeft = orderedPort(LEFT, MachineSnapshot.ITEM, 0, alternatives, Collections.emptyList());
        MachineSnapshot.Port ironRight = orderedPort(RIGHT, MachineSnapshot.ITEM, 1, alternatives, Collections.emptyList());
        MachineSnapshot.Port fluidFirst = orderedPort(fluidB, MachineSnapshot.FLUID, 0, Collections.emptyList(),
                Collections.singletonList(stock(B, 400)));
        MachineSnapshot.Port fluidSecond = orderedPort(fluidA, MachineSnapshot.FLUID, 1, Collections.emptyList(),
                Collections.singletonList(stock(A, 600)));
        MachineSnapshot.Port emptyRight = orderedPort(RIGHT, MachineSnapshot.ITEM, 1, Collections.emptyList(), Collections.emptyList());
        MachineSnapshot.Port emptyFirst = orderedPort(fluidB, MachineSnapshot.FLUID, 0, Collections.emptyList(), Collections.emptyList());
        MachineReadiness.Result missing = MachineReadiness.evaluate(step, orderedMachine(ironLeft, emptyRight, emptyFirst, fluidSecond));
        check(missing.status == Plan.Status.WAITING && missing.routes.keySet().containsAll(Arrays.asList(RIGHT, fluidB))
                && missing.routes.size() == 2, "Native item and fluid order identifies the two empty ports");
        check(MachineReadiness.evaluate(step, orderedMachine(ironLeft, ironRight, fluidFirst, fluidSecond)).status == Plan.Status.READY,
                "Two copies of an ingredient require stock in two fixed busses");
        check(MachineReadiness.evaluate(step, orderedMachine(ironLeft, ironRight, fluidFirst)).status == Plan.Status.WAITING,
                "A missing ordered input hatch prevents readiness");

        MachineSnapshot.Port unrelated = new MachineSnapshot.Port(LEFT, MachineSnapshot.FLUID, -1, true,
                Collections.emptyList(), Collections.singletonList(stock(B, 400)));
        MachineSnapshot.Port compatible = new MachineSnapshot.Port(LEFT, MachineSnapshot.FLUID, -1, true,
                Collections.emptyList(), Collections.singletonList(stock(A, 600)));
        check(MachineReadiness.evaluate(step(demand(600, 600, A)), machine(unrelated, compatible)).status == Plan.Status.READY,
                "A later pattern buffer can cover a shortage");
        check(MachineReadiness.evaluate(step(demand(600, 600, A), demand(400, 400, B)), machine(unrelated, compatible))
                .status == Plan.Status.WAITING, "Independent pattern buffers cannot pool their stock");
    }

    private static MachineSnapshot orderedMachine(MachineSnapshot.Port... ports) {
        return new MachineSnapshot(true, false, true, Collections.emptyList(), Arrays.asList(ports));
    }

    private static MachineSnapshot.Port orderedPort(ChunkPosition pos, int kind, int index, List<ItemStack> items,
            List<FluidStack> fluids) {
        return new MachineSnapshot.Port(pos, kind, -1, false, false, index, 1, items, fluids);
    }

    private static void checkPacket() {
        MachineSnapshot original = new MachineSnapshot(true, false, true, 42, Arrays.asList(LEFT, RIGHT),
                Arrays.asList(port(RIGHT, 3, true, stock(A, 250000000)),
                        directDualPort(LEFT, Collections.emptyList(), Collections.emptyList())));
        MachineProbeNetwork network = new MachineProbeNetwork(false);
        FMLProxyPacket watch = (FMLProxyPacket) network.windows.getPacketFrom(new MachineProbeNetwork.Watch(18, 937));
        ByteBuf request = watch.payload();
        try {
            check(MachineProbeNetwork.WINDOW_CHANNEL.equals(watch.channel()) && request.readUnsignedByte() == 0,
                    "Window subscriptions have a distinct channel");
            MachineProbeNetwork.Watch decoded = new MachineProbeNetwork.Watch();
            decoded.fromBytes(request);
            check(decoded.window == 18 && decoded.sequence == 937 && !request.isReadable(),
                    "Window updates are scoped to one container session");
        } finally {
            request.release();
        }
        MachineSnapshot window = new MachineSnapshot(true, false, false, 0, Collections.emptyList(), original.ports,
                "gt.recipe.extruder");
        ByteBuf windowBytes = ((FMLProxyPacket) network.windows.getPacketFrom(
                new MachineProbeNetwork.Reply(-7, 937, LEFT, window))).payload();
        try {
            windowBytes.readUnsignedByte();
            MachineProbeNetwork.Reply decoded = new MachineProbeNetwork.Reply();
            decoded.fromBytes(windowBytes);
            check(window.sameContents(decoded.snapshot) && !windowBytes.isReadable(),
                    "The open machine reports its active recipe map");
        } finally {
            windowBytes.release();
        }
        FMLProxyPacket packet = (FMLProxyPacket) network.channel.getPacketFrom(
                new MachineProbeNetwork.Reply(-7, 113, LEFT, original));
        ByteBuf bytes = packet.payload();
        try {
            check(MachineProbeNetwork.CHANNEL.equals(packet.channel()) && bytes.readUnsignedByte() == 1,
                    "The common network setup registers the reply encoder without a client");
            MachineProbeNetwork.Reply read = new MachineProbeNetwork.Reply();
            read.fromBytes(bytes);
            check(read.dimension == -7 && read.sequence == 113 && LEFT.equals(read.pos)
                    && original.sameContents(read.snapshot) && original.structure.equals(read.snapshot.structure)
                    && !bytes.isReadable(), "Packet preserves inventory, structure and origin");
        } finally {
            bytes.release();
        }
    }

    private static Plan.Step step(MachineReadiness.Demand... inputs) {
        return new Plan.Step(Plan.Status.WAITING, 1, "", "", Collections.emptyList(), Collections.emptyList(),
                Collections.emptyList(), Arrays.asList(inputs), Collections.emptyList());
    }

    private static MachineReadiness.Demand demand(long requested, long shortage, Fluid... types) {
        List<FluidStack> choices = new ArrayList<>();
        for (Fluid fluid : types) {
            choices.add(stock(fluid, 1));
        }
        return new MachineReadiness.Demand(Collections.emptyList(), choices, requested, shortage);
    }

    private static MachineSnapshot machine(MachineSnapshot.Port... ports) {
        return new MachineSnapshot(true, false, Collections.emptyList(), Arrays.asList(ports));
    }

    private static MachineSnapshot.Port port(ChunkPosition pos, int color, boolean networked, FluidStack... fluids) {
        return new MachineSnapshot.Port(pos, MachineSnapshot.FLUID, color, false, networked, -1, 1,
                Collections.emptyList(), Arrays.asList(fluids));
    }

    private static Fluid fluid(String name) {
        Fluid fluid = new Fluid(name);
        FluidRegistry.registerFluid(fluid);
        return fluid;
    }

    private static FluidStack stock(Fluid fluid, int amount) {
        return new FluidStack(fluid, amount);
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
        checks++;
    }
}
