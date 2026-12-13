package cr.chromapie.neikit;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.item.ItemStack;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.IFluidContainerItem;

import codechicken.nei.ItemStackAmount;
import codechicken.nei.PositionedStack;
import codechicken.nei.bookmark.BookmarkItem;
import codechicken.nei.bookmark.BookmarkItem.BookmarkItemType;
import codechicken.nei.recipe.Recipe.RecipeId;
import codechicken.nei.recipe.StackInfo;
import codechicken.nei.recipe.chain.RecipeChainMath;

public class MaterialChain extends RecipeChainMath {
    protected static final int ON_HAND = -1;
    private static final int SOURCE = -2;
    private final Set<String> fluidHandlers = new HashSet<>();
    final List<MachineFluids.Withdrawal> reservedFluids = new ArrayList<>();
    MachineFluids machines = MachineFluids.EMPTY;
    private Map<BookmarkItem, Long> loaded = Collections.emptyMap();
    protected BookmarkItem current;

    public MaterialChain(List<BookmarkItem> chain, Set<RecipeId> collapsed) {
        super(chain, collapsed);
        for (BookmarkItem input : recipeIngredients) {
            if (!input.emptyFactor() && StackInfo.isFluidDisplayItem(input.itemStack)) {
                fluidHandlers.add(input.recipeId.getHandlerName());
            }
        }
        Comparator<BookmarkItem> order = Comparator.comparing((BookmarkItem item) -> StackInfo.isFluidDisplayItem(item.itemStack))
                .thenComparingInt(item -> item.permutations.size());
        ingredientsByRecipe.values().forEach(inputs -> inputs.sort(order));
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
        initialItems.clear();
        for (ItemStack stack : held.values()) addStock(stack, ON_HAND);
        int slot = 0;
        for (ItemStack stack : source) addStock(stack, SOURCE - slot++);
        machines = fluids;
        reservedFluids.clear();
        refresh();
    }

    private void addStock(ItemStack stack, int group) {
        if (stack == null || stack.stackSize <= 0 || StackInfo.isFluidDisplayItem(stack)) return;
        initialItems.add(StackInfo.isFluidContainer(stack) ? new StoredItem(group, stack) : BookmarkItem.of(group, stack));
    }

    public static boolean acceptsContainer(BookmarkItem input, ItemStack stack) {
        if (!StackInfo.isFluidContainer(input.itemStack)) return true;
        for (ItemStack variant : input.permutations.values()) {
            if (StackInfo.equalItemAndNBT(variant, stack, true)) return true;
        }
        return false;
    }

    private static final class StoredItem extends BookmarkItem {
        private Boolean shareable;

        private StoredItem(int group, ItemStack stack) {
            super(group, stack.stackSize, 1, PositionedStack.CHANCE_FULL, stack,
                    Builder.generatePermutations(stack), null, BookmarkItemType.ITEM);
        }

        private boolean canShare() {
            if (fluidCellAmount <= 1 || itemStack.stackSize > 1 && itemStack.getMaxStackSize() > 1
                    || !(itemStack.getItem() instanceof IFluidContainerItem)) {
                return false;
            }
            if (shareable == null) {
                ItemStack single = itemStack.copy();
                single.stackSize = 1;
                FluidStack drained = ((IFluidContainerItem) single.getItem()).drain(single, 1, false);
                shareable = drained != null && drained.amount == 1 && drained.isFluidEqual(StackInfo.getFluid(single));
            }
            return shareable;
        }

        @Override
        public boolean containsItems(BookmarkItem input) {
            return super.containsItems(input) && acceptsContainer(input, itemStack);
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
        long remaining = super.addRequiredAmount(item, amount, maximum, returns);
        if (item instanceof StoredItem && amount > remaining && StackInfo.isFluidDisplayItem(current.itemStack)) {
            if (item.groupId <= SOURCE && current.type == BookmarkItemType.INGREDIENT) {
                usedFluid(SOURCE - item.groupId, current, amount - remaining);
            }
            long used = requiredAmount.get(item);
            if (used % item.fluidCellAmount != 0 && !((StoredItem) item).canShare()) {
                requiredAmount.put(item, item.getStackSize(used) * item.fluidCellAmount);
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
