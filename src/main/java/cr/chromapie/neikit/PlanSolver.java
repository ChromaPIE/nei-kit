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
    private final Item programmedCircuit = GameRegistry.findItem("gregtech", "gt.integrated_circuit");
    private final Map<RecipeId, List<MachineReadiness.OrderedInput>> orderedInputs = new HashMap<>();
    private final Map<RecipeId, Set<RecipeId>> dependencies = new HashMap<>();
    private final Set<RecipeId> waiting = new HashSet<>();
    private final Map<RecipeId, Map<BookmarkItem, Long>> machineShortfalls = new HashMap<>();
    private final Map<RecipeId, Map<BookmarkItem, Long>> machineRequested = new HashMap<>();
    private final Map<ItemStack, RecipeId> containerOrigins = new IdentityHashMap<>();
    private RecipeId consumer;
    private RecipeId allocatedTool;

    PlanSolver(List<BookmarkItem> chainItems, Set<RecipeId> collapsedRecipes) {
        super(chainItems, collapsedRecipes);
    }

    Plan calculate(ItemStackAmount inventory) {
        if (outputRecipes.isEmpty()) {
            return Plan.EMPTY;
        }

        initialItems.clear();
        for (ItemStack stack : inventory.values()) {
            if (stack != null) {
                initialItems.add(BookmarkItem.of(-1, stack));
            }
        }
        dependencies.clear();
        waiting.clear();
        machineShortfalls.clear();
        machineRequested.clear();
        containerOrigins.clear();
        refresh();

        List<Plan.Step> steps = gatherSteps();
        Map<RecipeId, Plan.Step> crafts = craftSteps();
        if (steps.isEmpty() && crafts.isEmpty()) {
            return Plan.COMPLETE;
        }
        boolean materialsReady = steps.isEmpty();
        List<Plan.Step> blocked = appendInDependencyOrder(steps, crafts);
        boolean workbenchReady = materialsReady && blocked.isEmpty() && allUseWorkbench(crafts.keySet());
        return new Plan(steps, blocked, workbenchReady);
    }

    @Override
    protected void calculateSuitableRecipe(BookmarkItem item, long multiplier, List<RecipeId> visited) {
        RecipeId previous = consumer;
        consumer = item.type == BookmarkItemType.INGREDIENT ? item.recipeId : null;
        try {
            super.calculateSuitableRecipe(item, multiplier, visited);
        } finally {
            consumer = previous;
        }
    }

    @Override
    protected void calculationStepTrigger(BookmarkItem ingredient, BookmarkItem producer, long requested,
            long containers, long inventory, long outstanding, long produced) {
        if (consumer != null && requested > 0) {
            machineRequested.computeIfAbsent(consumer, key -> new IdentityHashMap<>()).merge(ingredient, requested, Long::sum);
        }
        if (consumer != null && (outstanding > 0 || containers > 0)) {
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
        allocatedTool = item.type == BookmarkItemType.RESULT ? item.recipeId : null;
        try {
            return super.addRequiredAmount(item, amount, maximum, containers);
        } finally {
            allocatedTool = previous;
        }
    }

    @Override
    protected ContainerItemResult getToolsContainerItems(ItemStack stack, long steps) {
        RecipeId origin = containerOrigins.get(stack);
        ContainerItemResult result = super.getToolsContainerItems(stack, steps);
        if (result.leftSteps < steps) {
            require(origin);
        }
        // A worn tool retains its source. A different returned item comes from the recipe that used it.
        if (result.stack != null) {
            containerOrigins.put(result.stack, containerOrigins.getOrDefault(stack, allocatedTool));
        }
        if (result.containerItem != null) {
            containerOrigins.put(result.containerItem, consumer);
        }
        return result;
    }

    private void require(RecipeId producer) {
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
                steps.add(new Plan.Step(Plan.Status.GATHER, 0, null, "", Collections.emptyList(), Collections.singletonList(item)));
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
            Plan.Status status = waiting.contains(recipe) ? Plan.Status.WAITING : Plan.Status.READY;
            String handlerId = recipe.getHandlerName();
            crafts.put(recipe, new Plan.Step(status, times, handlerId, RecipeMachines.title(handlerId),
                    circuits(recipe), products, machineDemands(recipe), orderedInputs(recipe)));
        });
        return crafts;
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
            demands.add(new MachineReadiness.Demand(input, requested.getOrDefault(input, 0L), shortages.getOrDefault(input, 0L)));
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
                    settings.computeIfAbsent(setting, key -> {
                        ItemStack icon = stack.copy();
                        icon.stackSize = 1;
                        return icon;
                    });
                }
            }
        }
        return new ArrayList<>(settings.values());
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
