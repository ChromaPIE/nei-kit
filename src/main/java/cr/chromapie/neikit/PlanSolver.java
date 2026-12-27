package cr.chromapie.neikit;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;

import codechicken.nei.ItemStackAmount;
import codechicken.nei.PositionedStack;
import codechicken.nei.bookmark.BookmarkItem;
import codechicken.nei.bookmark.BookmarkItem.BookmarkItemType;
import codechicken.nei.recipe.GuiCraftingRecipe;
import codechicken.nei.recipe.GuiRecipeTab;
import codechicken.nei.recipe.HandlerInfo;
import codechicken.nei.recipe.IRecipeHandler;
import codechicken.nei.recipe.Recipe.RecipeId;
import codechicken.nei.recipe.StackInfo;
import codechicken.nei.recipe.chain.RecipeChainMath;
import cpw.mods.fml.common.Loader;
import cpw.mods.fml.common.registry.GameRegistry;

final class PlanSolver extends RecipeChainMath {
    private static final int PLAYER_STOCK = -1;
    private static final int PREPARATION_STOCK = -2;
    private final Item programmedCircuit = GameRegistry.findItem("gregtech", "gt.integrated_circuit");
    private final Map<RecipeId, List<MachineReadiness.OrderedInput>> orderedInputs = new HashMap<>();
    private final Map<RecipeId, Set<RecipeId>> dependencies = new HashMap<>();
    private final Set<RecipeId> waiting = new HashSet<>();
    private final Map<RecipeId, Map<BookmarkItem, Long>> machineShortfalls = new HashMap<>();
    private final Map<RecipeId, Map<BookmarkItem, Long>> machineRequested = new HashMap<>();
    private final Map<BookmarkItem, Long> preparationUsed = new IdentityHashMap<>();
    private final Map<ItemStack, RecipeId> containerOrigins = new IdentityHashMap<>();
    private final Set<ItemStack> preparationTools = Collections.newSetFromMap(new IdentityHashMap<>());
    private BookmarkItem currentInput;
    private RecipeId allocatedTool;
    private boolean allocatingPreparation;

    PlanSolver(List<BookmarkItem> chainItems, Set<RecipeId> collapsedRecipes) {
        super(chainItems, collapsedRecipes);
    }

    Plan calculate(ItemStackAmount inventory, ItemStackAmount staged) {
        return calculate(inventory, staged, null);
    }

    Plan calculate(ItemStackAmount inventory, ItemStackAmount staged, RecipeId extracted) {
        if (outputRecipes.isEmpty()) {
            return Plan.EMPTY;
        }

        initialItems.clear();
        addStock(inventory, PLAYER_STOCK);
        addStock(staged, PREPARATION_STOCK);
        dependencies.clear();
        waiting.clear();
        machineShortfalls.clear();
        machineRequested.clear();
        preparationUsed.clear();
        containerOrigins.clear();
        preparationTools.clear();
        refresh();

        List<Plan.Step> steps = gatherSteps();
        Map<RecipeId, Plan.Step> crafts = craftSteps();
        if (steps.isEmpty() && crafts.isEmpty()) {
            return Plan.COMPLETE;
        }
        boolean materialsReady = steps.isEmpty();
        List<Plan.Step> blocked = appendInDependencyOrder(steps, crafts);
        boolean workbenchReady = materialsReady && blocked.isEmpty() && allUseWorkbench(crafts.keySet());
        List<Plan.Step> display = new ArrayList<>(steps);
        RecipeId preview = prioritize(display, crafts, inventory, extracted);
        return new Plan(steps, blocked, workbenchReady, display, preview);
    }

    private RecipeId prioritize(List<Plan.Step> display, Map<RecipeId, Plan.Step> crafts,
            ItemStackAmount inventory, RecipeId extracted) {
        if (inventory.isEmpty() || crafts.isEmpty()) return null;
        Map<Plan.Step, RecipeId> recipes = new IdentityHashMap<>();
        crafts.forEach((recipe, step) -> recipes.put(step, recipe));
        CraftableMaterialPull.PhysicalStock carried =
                new CraftableMaterialPull.PhysicalStock(inventory, ingredientsByRecipe);
        Set<Plan.Step> craftable = new HashSet<>();
        Plan.Step focus = crafts.get(extracted);
        boolean pinned = focus != null && display.contains(focus);
        if (!pinned) focus = null;
        double best = 0;
        for (Plan.Step step : display) {
            RecipeId recipe = recipes.get(step);
            if (recipe == null) continue;
            CraftableMaterialPull.PhysicalStock.Match match = carried.match(recipe);
            if (match.complete || step.status == Plan.Status.READY) craftable.add(step);
            if (pinned || match.matched == 0) continue;
            boolean complete = craftable.contains(step);
            boolean bestComplete = craftable.contains(focus);
            double score = match.score();
            if (focus == null || (complete != bestComplete ? complete : score > best)) {
                focus = step;
                best = score;
            }
        }
        // Stable ties retain dependency order. Allocation and machine routing use the original list.
        display.sort(java.util.Comparator.comparing(step -> !craftable.contains(step)));
        if (focus == null) return null;
        display.remove(focus);
        display.add(0, focus);
        return recipes.get(focus);
    }

    private void addStock(ItemStackAmount stock, int source) {
        for (ItemStack stack : stock.values()) {
            if (stack != null) initialItems.add(BookmarkItem.of(source, stack));
        }
    }

    @Override
    protected void calculateSuitableRecipe(BookmarkItem item, long multiplier, List<RecipeId> visited) {
        BookmarkItem previousInput = currentInput;
        currentInput = item.type == BookmarkItemType.INGREDIENT ? item : null;
        try {
            super.calculateSuitableRecipe(item, multiplier, visited);
        } finally {
            currentInput = previousInput;
        }
    }

    @Override
    protected void calculationStepTrigger(BookmarkItem ingredient, BookmarkItem producer, long requested,
            long containers, long inventory, long outstanding, long produced) {
        RecipeId consumer = ingredient.type == BookmarkItemType.INGREDIENT ? ingredient.recipeId : null;
        if (consumer == null) return;
        if (requested > 0) {
            machineRequested.computeIfAbsent(consumer, key -> new IdentityHashMap<>()).merge(ingredient, requested, Long::sum);
        }
        if (outstanding > 0 || containers > 0) {
            waiting.add(consumer);
            machineShortfalls.computeIfAbsent(consumer, key -> new IdentityHashMap<>())
                    .merge(ingredient, outstanding + containers, Long::sum);
            if (outstanding > 0 && producer != null) {
                require(producer.recipeId);
            }
        }
    }

    @Override
    protected long addRequiredAmount(BookmarkItem item, long amount, long maximum, List<ItemStack> containers) {
        RecipeId previous = allocatedTool;
        boolean wasAllocatingPreparation = allocatingPreparation;
        allocatedTool = item.type == BookmarkItemType.RESULT ? item.recipeId : null;
        allocatingPreparation = item.type == BookmarkItemType.ITEM && item.groupId == PREPARATION_STOCK;
        try {
            long remaining = super.addRequiredAmount(item, amount, maximum, containers);
            if (allocatingPreparation) recordPreparationUse(amount - remaining);
            return remaining;
        } finally {
            allocatedTool = previous;
            allocatingPreparation = wasAllocatingPreparation;
        }
    }

    private void recordPreparationUse(long amount) {
        if (currentInput != null && amount > 0) preparationUsed.merge(currentInput, amount, Long::sum);
    }

    @Override
    protected ContainerItemResult getToolsContainerItems(ItemStack stack, long steps) {
        RecipeId origin = containerOrigins.get(stack);
        ContainerItemResult result = super.getToolsContainerItems(stack, steps);
        boolean fromPreparation = allocatingPreparation || preparationTools.contains(stack);
        if (fromPreparation) {
            if (!allocatingPreparation && currentInput != null) {
                recordPreparationUse((steps - result.leftSteps) * currentInput.fluidCellAmount);
            }
            if (result.stack != null) preparationTools.add(result.stack);
            if (result.containerItem != null) preparationTools.add(result.containerItem);
        }
        if (result.leftSteps < steps) {
            require(origin);
        }
        // A worn tool retains its source. A different returned item comes from the recipe that used it.
        if (result.stack != null) {
            containerOrigins.put(result.stack, containerOrigins.getOrDefault(stack, allocatedTool));
        }
        if (result.containerItem != null) {
            containerOrigins.put(result.containerItem, currentInput == null ? null : currentInput.recipeId);
        }
        return result;
    }

    private void require(RecipeId producer) {
        RecipeId consumer = currentInput == null ? null : currentInput.recipeId;
        if (consumer != null && producer != null && !consumer.equals(producer)) {
            dependencies.computeIfAbsent(consumer, key -> new LinkedHashSet<>()).add(producer);
            waiting.add(consumer);
        }
    }

    private List<Plan.Step> gatherSteps() {
        ItemStackAmount missing = new ItemStackAmount();
        for (BookmarkItem input : recipeIngredients) {
            // Match the NEI tree's missing-ingredient section, including alternative stacks and fluid cells.
            if (requiredAmount.containsKey(preferredItems.get(input))) {
                continue;
            }
            long amount = requiredAmount.getOrDefault(input, input.getAmount());
            if (amount > 0) {
                missing.add(input.itemStack, input.getStackSize(amount));
            }
        }
        List<Plan.Step> steps = new ArrayList<>();
        missing.entrySet().forEach(entry -> {
            ItemStack stack = StackInfo.loadFromNBT(entry.getKey(), 0);
            if (stack != null) {
                Plan.Product item = new Plan.Product(stack, entry.getValue(), false);
                steps.add(new Plan.Step(item));
            }
        });
        return steps;
    }

    private Map<RecipeId, Plan.Step> craftSteps() {
        Map<RecipeId, List<BookmarkItem>> outputs = new LinkedHashMap<>();
        for (BookmarkItem result : recipeResults) {
            if (!result.emptyFactor() && result.getMultiplier() > 0) {
                outputs.computeIfAbsent(result.recipeId, key -> new ArrayList<>()).add(result);
            }
        }
        Map<RecipeId, Plan.Step> crafts = new LinkedHashMap<>();
        outputs.forEach((recipe, results) -> {
            List<Plan.Product> products = new ArrayList<>();
            long times = results.get(0).getMultiplier();
            for (BookmarkItem result : results) {
                Plan.Product item = new Plan.Product(result.getItemStack(0), result.getStackSize(),
                        result.chance != PositionedStack.CHANCE_FULL);
                if (StackInfo.equalItemAndNBT(result.itemStack, recipe.getResult(), true)) {
                    products.add(0, item);
                } else {
                    products.add(item);
                }
            }
            List<MachineReadiness.Demand> demands = machineDemands(recipe);
            Plan.Status status = waiting.contains(recipe) ? Plan.Status.WAITING
                    : demands.stream().anyMatch(input -> input.staged > 0) ? Plan.Status.STAGED : Plan.Status.READY;
            String handlerId = recipe.getHandlerName();
            crafts.put(recipe, new Plan.Step(status, times, handlerId, RecipeMachines.title(handlerId),
                    circuits(recipe), reusableItems(recipe), products, demands, orderedInputs(recipe), sortInputs(recipe), Plan.recipeColor(recipe)));
        });
        return crafts;
    }

    private List<List<ItemStack>> sortInputs(RecipeId recipe) {
        List<List<ItemStack>> inputs = new ArrayList<>();
        for (MachineReadiness.OrderedInput input : orderedInputs(recipe)) {
            if (input.item != null) inputs.add(input.alternatives);
        }
        if (inputs.isEmpty()) {
            for (BookmarkItem input : ingredientsByRecipe.getOrDefault(recipe, Collections.emptyList())) {
                inputs.add(new ArrayList<>(input.permutations.values()));
            }
        }
        return inputs;
    }

    private List<MachineReadiness.OrderedInput> orderedInputs(RecipeId recipe) {
        if (!GregTechRecipes.ASSEMBLY_LINE.equals(recipe.getHandlerName()) || !Loader.isModLoaded("gregtech")) {
            return Collections.emptyList();
        }
        return orderedInputs.computeIfAbsent(recipe, GregTechRecipes::orderedInputs);
    }

    private List<MachineReadiness.Demand> machineDemands(RecipeId recipe) {
        Map<BookmarkItem, Long> shortages = machineShortfalls.getOrDefault(recipe, Collections.emptyMap());
        Map<BookmarkItem, Long> requested = machineRequested.getOrDefault(recipe, Collections.emptyMap());
        List<MachineReadiness.Demand> demands = new ArrayList<>();
        for (BookmarkItem input : ingredientsByRecipe.getOrDefault(recipe, Collections.emptyList())) {
            demands.add(new MachineReadiness.Demand(input, requested.getOrDefault(input, 0L),
                    shortages.getOrDefault(input, 0L), preparationUsed.getOrDefault(input, 0L)));
        }
        return demands;
    }

    private List<ItemStack> circuits(RecipeId recipe) {
        Map<Integer, ItemStack> settings = new LinkedHashMap<>();
        for (BookmarkItem input : ingredientsByRecipe.getOrDefault(recipe, Collections.emptyList())) {
            ItemStack stack = input.itemStack;
            // NEI retains zero-count circuits. GregTech uses metadata 0 through 24 for their settings.
            if (stack.getItem() == programmedCircuit) {
                int setting = stack.getItemDamage();
                if (setting >= 0 && setting <= 24 && input.permutations.values().stream()
                        .allMatch(variant -> variant.getItem() == programmedCircuit && variant.getItemDamage() == setting)) {
                    settings.computeIfAbsent(setting, key -> icon(stack));
                }
            }
        }
        return new ArrayList<>(settings.values());
    }

    private List<ItemStack> reusableItems(RecipeId recipe) {
        List<ItemStack> items = new ArrayList<>();
        for (BookmarkItem input : ingredientsByRecipe.getOrDefault(recipe, Collections.emptyList())) {
            ItemStack stack = input.itemStack;
            if (input.emptyFactor() && stack.getItem() != programmedCircuit && !StackInfo.isFluidDisplayItem(stack)
                    && items.stream().noneMatch(item -> StackInfo.equalItemAndNBT(item, stack, true))) {
                items.add(icon(stack));
            }
        }
        return items;
    }

    private static ItemStack icon(ItemStack stack) {
        ItemStack icon = stack.copy();
        icon.stackSize = 1;
        return icon;
    }

    private static boolean allUseWorkbench(Set<RecipeId> recipes) {
        Set<String> workbenchHandlers = Stream.concat(GuiCraftingRecipe.craftinghandlers.stream(),
                        GuiCraftingRecipe.serialCraftingHandlers.stream())
                .filter(PlanSolver::usesWorkbenchOverlay)
                .map(GuiRecipeTab::getHandlerInfo)
                .filter(info -> info != GuiRecipeTab.DEFAULT_HANDLER_INFO)
                .map(HandlerInfo::getHandlerName)
                .collect(Collectors.toSet());
        return recipes.stream().allMatch(recipe -> workbenchHandlers.contains(recipe.getHandlerName()));
    }

    private static boolean usesWorkbenchOverlay(IRecipeHandler handler) {
        String overlay = handler.getOverlayIdentifier();
        return "crafting".equals(overlay) || "crafting2x2".equals(overlay);
    }

    private List<Plan.Step> appendInDependencyOrder(List<Plan.Step> steps, Map<RecipeId, Plan.Step> crafts) {
        Map<RecipeId, Integer> pending = new LinkedHashMap<>();
        Map<RecipeId, List<RecipeId>> dependents = new HashMap<>();
        for (RecipeId recipe : crafts.keySet()) {
            int count = 0;
            for (RecipeId dependency : dependencies.getOrDefault(recipe, Collections.emptySet())) {
                if (crafts.containsKey(dependency)) {
                    dependents.computeIfAbsent(dependency, key -> new ArrayList<>()).add(recipe);
                    count++;
                }
            }
            pending.put(recipe, count);
        }
        Deque<RecipeId> available = new ArrayDeque<>();
        pending.forEach((recipe, count) -> {
            if (count == 0) {
                available.addLast(recipe);
            }
        });
        while (!available.isEmpty()) {
            RecipeId recipe = available.removeFirst();
            steps.add(crafts.get(recipe));
            pending.remove(recipe);
            for (RecipeId dependent : dependents.getOrDefault(recipe, Collections.emptyList())) {
                if (pending.merge(dependent, -1, Integer::sum) == 0) {
                    available.addLast(dependent);
                }
            }
        }
        List<Plan.Step> blocked = new ArrayList<>();
        for (RecipeId recipe : pending.keySet()) {
            blocked.add(crafts.get(recipe));
        }
        return blocked;
    }
}
