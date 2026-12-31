package cr.chromapie.neikit;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import net.minecraft.item.ItemStack;
import net.minecraftforge.fluids.FluidStack;

import codechicken.nei.ItemStackAmount;
import codechicken.nei.PositionedStack;
import codechicken.nei.bookmark.BookmarkItem;
import codechicken.nei.bookmark.BookmarkItem.BookmarkItemType;
import codechicken.nei.item.ItemFluidDisplay;
import codechicken.nei.recipe.Recipe.RecipeId;
import codechicken.nei.recipe.StackInfo;
import codechicken.nei.recipe.chain.RecipeChainMath;
import cpw.mods.fml.common.registry.GameRegistry;

public class MaterialChain extends RecipeChainMath {
    protected static final int ON_HAND = -1;
    protected static final int SOURCE = -2;
    private static final Comparator<BookmarkItem> INPUT_ORDER = Comparator
            .comparing((BookmarkItem item) -> StackInfo.isFluidDisplayItem(item.itemStack))
            .thenComparingInt(item -> item.permutations.size());
    private final Set<String> fluidHandlers = new HashSet<>();
    private final Map<RecipeId, List<BookmarkItem>> reusable = new HashMap<>();
    final List<MachineFluids.Withdrawal> reservedFluids = new ArrayList<>();
    MachineFluids machines = MachineFluids.EMPTY;
    private Map<BookmarkItem, Long> loaded = Collections.emptyMap();
    protected BookmarkItem current;

    public MaterialChain(List<BookmarkItem> chain, Set<RecipeId> collapsed) {
        super(RecipeForms.snapshot(chain), collapsed);
        prepareInputs(ingredientsByRecipe, resultsByRecipe);
        for (BookmarkItem input : recipeIngredients) {
            if (!input.emptyFactor() && StackInfo.isFluidDisplayItem(input.itemStack)) {
                fluidHandlers.add(input.recipeId.getHandlerName());
            }
        }
    }

    public static void sortForms(Map<RecipeId, List<BookmarkItem>> definitions) {
        for (List<BookmarkItem> inputs : definitions.values()) {
            if (inputs.stream().anyMatch(item -> StackInfo.isFluidDisplayItem(item.itemStack))) inputs.sort(INPUT_ORDER);
        }
    }

    static void prepareInputs(Map<RecipeId, List<BookmarkItem>> definitions, Map<RecipeId, List<BookmarkItem>> results) {
        // Condensed bookmarks can omit non-consuming setups from the recipe rows.
        results.forEach((recipe, outputs) -> {
            if (!recipe.getHandlerName().startsWith("gt.recipe.")) return;
            for (ItemStack raw : recipe.getIngredients()) {
                if (raw == null || raw.stackSize != 0 || StackInfo.isFluidDisplayItem(raw)) continue;
                List<BookmarkItem> inputs = definitions.computeIfAbsent(recipe, key -> new ArrayList<>());
                if (inputs.stream().anyMatch(input -> RecipeForms.matchesItem(input.itemStack, raw)
                        || input.permutations.values().stream().anyMatch(choice -> RecipeForms.matchesItem(choice, raw)))) continue;
                inputs.add(BookmarkItem.builder(outputs.get(0).groupId, raw).recipeId(recipe)
                        .type(BookmarkItemType.INGREDIENT).factor(0)
                        .permutations(BookmarkItem.Builder.generatePermutations(raw)).build());
            }
        });
        definitions.values().forEach(inputs -> inputs.sort(INPUT_ORDER));
    }

    static boolean setting(BookmarkItem input) {
        return input.emptyFactor() && input.itemStack.getItem() == GameRegistry.findItem("gregtech", "gt.integrated_circuit");
    }

    protected List<BookmarkItem> reusable(RecipeId recipe) {
        return reusable.computeIfAbsent(recipe, key -> inputs(key).stream().filter(input -> input.emptyFactor()
                && !setting(input) && !StackInfo.isFluidDisplayItem(input.itemStack)).collect(Collectors.toList()));
    }

    MaterialChain(MaterialChain plan) {
        super(Collections.emptyList(), Collections.emptySet());
        initialItems.addAll(plan.initialItems);
        ingredientsByRecipe.putAll(plan.ingredientsByRecipe);
        machines = plan.machines;
    }

    public Set<String> fluidHandlers() {
        return fluidHandlers;
    }

    List<BookmarkItem> inputs(RecipeId recipe) {
        return ingredientsByRecipe.getOrDefault(recipe, Collections.emptyList());
    }

    protected void countStock(ItemStackAmount held, Iterable<ItemStack> source, MachineFluids fluids) {
        countStock(held, source, Collections.emptyList(), Collections.emptyList(), fluids);
    }

    protected void countStock(ItemStackAmount held, Iterable<ItemStack> source, List<FluidStack> heldFluids,
            List<FluidStack> sourceFluids, MachineFluids fluids) {
        initialItems.clear();
        for (FluidStack fluid : heldFluids) initialItems.add(new NativeFluid(ON_HAND, fluid));
        for (ItemStack stack : held.values()) addStock(stack, ON_HAND);
        int firstSource = initialItems.size();
        int slot = 0;
        for (ItemStack stack : source) addStock(stack, SOURCE - slot++);
        for (FluidStack fluid : sourceFluids) initialItems.add(new NativeFluid(SOURCE - slot++, fluid));
        if (!fluidHandlers.isEmpty()) {
            initialItems.subList(firstSource, initialItems.size())
                    .sort(Comparator.comparingInt(item -> item instanceof StoredItem ? item.fluidCellAmount : 0));
        }
        machines = fluids;
        reservedFluids.clear();
        refresh();
    }

    static class NativeFluid extends BookmarkItem {
        final FluidStack fluid;

        NativeFluid(int group, FluidStack fluid) {
            this(group, fluid, ItemFluidDisplay.createStack(fluid));
        }

        private NativeFluid(int group, FluidStack fluid, ItemStack icon) {
            super(group, fluid.amount, 1, PositionedStack.CHANCE_FULL, icon,
                    Builder.generatePermutations(icon), null, BookmarkItemType.ITEM);
            this.fluid = fluid;
        }

        @Override
        public boolean containsItems(BookmarkItem input) {
            return StackInfo.isFluidDisplayItem(input.itemStack) && input.permutations.values().stream()
                    .anyMatch(stack -> fluid.isFluidEqual(StackInfo.getFluid(stack)));
        }

        @Override
        public int hashCode() {
            return 31 * (31 * groupId + fluid.getFluid().hashCode()) + Objects.hashCode(fluid.tag);
        }

        @Override
        public boolean equals(Object value) {
            if (!(value instanceof NativeFluid)) return false;
            NativeFluid other = (NativeFluid) value;
            return groupId == other.groupId && fluid.isFluidEqual(other.fluid);
        }
    }

    private void addStock(ItemStack stack, int group) {
        BookmarkItem item = stockItem(group, stack);
        if (item != null) initialItems.add(item);
    }

    static BookmarkItem stockItem(int group, ItemStack stack) {
        return stack == null || stack.stackSize <= 0 || StackInfo.isFluidDisplayItem(stack) ? null : new StoredItem(group, stack);
    }

    public static boolean acceptsContainer(BookmarkItem input, ItemStack stack) {
        return RecipeForms.acceptsContainer(input, stack);
    }

    private static final class StoredItem extends BookmarkItem {
        private StoredItem(int group, ItemStack stack) {
            super(group, stack.stackSize, 1, PositionedStack.CHANCE_FULL, stack,
                    Builder.generatePermutations(stack), null, BookmarkItemType.ITEM);
        }

        @Override
        public boolean containsItems(BookmarkItem input) {
            return RecipeForms.matches(this, input, () -> super.containsItems(input));
        }
    }

    @Override
    protected void prepareIngredients(RecipeId recipe, long crafts, List<RecipeId> visited) {
        Map<BookmarkItem, Long> outer = loaded;
        loaded = null;
        try {
            super.prepareIngredients(recipe, crafts, visited);
        } finally {
            loaded = outer;
        }
    }

    @Override
    protected void calculateSuitableRecipe(BookmarkItem input, long crafts, List<RecipeId> visited) {
        BookmarkItem outer = current;
        current = input;
        if (loaded == null && StackInfo.isFluidDisplayItem(input.itemStack)) {
            MachineFluids.Claim claim = machines.choose(input.recipeId, inputs(input.recipeId), crafts, reservedFluids,
                    initialItems, requiredAmount);
            loaded = claim == null ? Collections.emptyMap() : claim.loaded;
            if (claim != null) reservedFluids.addAll(claim.withdrawals);
        }
        Long amount = loaded == null ? null : loaded.get(input);
        if (amount != null) {
            initialItems.add(0, BookmarkItem.builder(visited.size(), input.itemStack).factor(amount).multiplier(1).build());
        }
        try {
            super.calculateSuitableRecipe(input, crafts, visited);
        } finally {
            if (amount != null) requiredAmount.remove(initialItems.remove(0));
            current = outer;
        }
    }

    @Override
    protected long addRequiredAmount(BookmarkItem item, long amount, long maximum, List<ItemStack> returns) {
        long remaining = RecipeForms.reserve(item, current, amount, maximum, requiredAmount,
                volume -> super.addRequiredAmount(item, volume, maximum, returns));
        if (item instanceof NativeFluid && amount > remaining && item.groupId <= SOURCE
                && current.type == BookmarkItemType.INGREDIENT) {
            usedFluid(SOURCE - item.groupId, current, amount - remaining);
        }
        if (item instanceof StoredItem && amount > remaining && StackInfo.isFluidDisplayItem(current.itemStack)) {
            if (item.groupId <= SOURCE && current.type == BookmarkItemType.INGREDIENT) {
                usedFluid(SOURCE - item.groupId, current, amount - remaining);
            }
        }
        return remaining;
    }

    protected void usedFluid(int slot, BookmarkItem input, long amount) {}

    @Override
    protected boolean hasContainerItem(ItemStack stack) {
        return super.hasContainerItem(stack) && !(StackInfo.isFluidContainer(stack) && StackInfo.getFluid(stack) != null);
    }

    @Override
    protected ContainerItemResult getToolsContainerItems(ItemStack stack, long crafts) {
        ContainerItemResult result = super.getToolsContainerItems(stack, crafts);
        result.containerItem = null;
        return result;
    }
}
