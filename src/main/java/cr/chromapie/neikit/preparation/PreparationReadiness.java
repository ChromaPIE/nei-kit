package cr.chromapie.neikit.preparation;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import net.minecraft.item.ItemStack;

import codechicken.nei.ItemStackAmount;
import codechicken.nei.bookmark.BookmarkGrid;
import codechicken.nei.bookmark.BookmarkGroup;
import codechicken.nei.bookmark.BookmarkItem;
import codechicken.nei.bookmark.BookmarkItem.BookmarkItemType;
import codechicken.nei.recipe.Recipe.RecipeId;
import codechicken.nei.recipe.chain.RecipeChainMath;
import cr.chromapie.neikit.CraftableMaterialPull;

final class PreparationReadiness {
    private static final int SUFFICIENT = 0xC85C9E64;
    private static final int SHORT = 0xD4C3A24D;
    private final Map<ItemStack, Integer> colors = new IdentityHashMap<>();
    private ItemStack[] previousPlayer = new ItemStack[0];
    private PreparationContainer container;
    private BookmarkGrid grid;
    private int groupId;
    private BookmarkGroup group;
    private Demand demand;
    private List<BookmarkItem> ingredients = Collections.emptyList();
    private final List<PreparationLayout.Credit> taken = new ArrayList<>();
    private long inventoryRevision;
    private long definitionRevision;

    void update(PreparationContainer current, BookmarkGrid grid, int groupId, long treeRevision) {
        BookmarkGroup active = grid == null ? null : grid.getGroup(groupId);
        if (active == null || active.crafting == null) {
            colors.clear();
            container = null;
            this.grid = null;
            group = null;
            demand = null;
            ingredients = Collections.emptyList();
            taken.clear();
            return;
        }
        boolean newTree = grid != this.grid || groupId != this.groupId || active != group
                || treeRevision != definitionRevision;
        if (newTree) {
            definitionRevision = treeRevision;
            List<BookmarkItem> chain = new ArrayList<>(new TreeMap<>(grid.createChainItems(groupId)).values());
            demand = new Demand(chain, active.collapsedRecipes);
            demand.initialItems.clear();
            demand.refresh();
            List<BookmarkItem> updated = new ArrayList<>();
            for (BookmarkItem item : demand.recipeIngredients) {
                if (item.getMultiplier() > 0) updated.add(item.copy());
            }
            if (grid != this.grid || groupId != this.groupId || active != group
                    || !sameIngredients(updated)) {
                ingredients = updated;
                taken.clear();
            }
            this.grid = grid;
            this.groupId = groupId;
            group = active;
        }
        boolean newContainer = current != container;
        container = current;
        if (current == null) {
            colors.clear();
            return;
        }
        ItemStack[] player = current.getPlayer().inventory.mainInventory;
        boolean changed = newTree || newContainer || inventoryRevision != current.stock.revision;
        if (previousPlayer.length != player.length) {
            previousPlayer = Arrays.copyOf(previousPlayer, player.length);
            changed = true;
        }
        for (int i = 0; i < player.length; i++) {
            if (!ItemStack.areItemStacksEqual(previousPlayer[i], player[i])) {
                previousPlayer[i] = ItemStack.copyItemStack(player[i]);
                changed = true;
            }
        }
        if (!changed) return;
        inventoryRevision = current.stock.revision;
        ItemStack[] staged = current.stock.slots();
        ItemStackAmount combined = ItemStackAmount.of(Arrays.asList(player));
        combined.addAll(Arrays.asList(staged));
        demand.count(combined);
        colors.clear();
        for (ItemStack stack : staged) {
            if (stack == null) continue;
            Set<String> alternatives = BookmarkItem.of(-1, stack).permutations.keySet();
            if (!Collections.disjoint(alternatives, demand.incomplete)) colors.put(stack, SHORT);
            else if (!Collections.disjoint(alternatives, demand.needed)) colors.put(stack, SUFFICIENT);
        }
    }

    int color(ItemStack stack) {
        return colors.getOrDefault(stack, 0);
    }

    Step step(RecipeId recipe) {
        return demand == null ? null : demand.steps.get(recipe);
    }

    List<BookmarkItem> ingredients(PreparationStock stock) {
        return container != null && container.stock == stock ? ingredients : Collections.emptyList();
    }

    List<PreparationLayout.Credit> taken() {
        return taken;
    }

    private boolean sameIngredients(List<BookmarkItem> updated) {
        if (ingredients.size() != updated.size()) return false;
        for (int i = 0; i < ingredients.size(); i++) {
            BookmarkItem before = ingredients.get(i);
            BookmarkItem after = updated.get(i);
            if (!before.equals(after) || before.getAmount() != after.getAmount()
                    || !before.permutations.keySet().equals(after.permutations.keySet())) return false;
        }
        return true;
    }

    void noteTaken(List<BookmarkItem> recipeDefinition, RecipeId recipe, ItemStack stack, int count) {
        if (recipeDefinition != ingredients || recipe == null) return;
        for (PreparationLayout.Credit entry : taken) {
            if (entry.recipe.equals(recipe) && StockMoves.sameItem(entry.stack, stack)) {
                entry.stack.stackSize += count;
                return;
            }
        }
        taken.add(new PreparationLayout.Credit(recipe, StockMoves.copyWithCount(stack, count)));
    }

    ItemStackAmount craftableMaterials(PreparationContainer current, ItemStackAmount player, ItemStackAmount staged) {
        if (container != current || grid == null || grid.getGroup(groupId) != group || group.crafting == null) {
            return new ItemStackAmount();
        }
        return CraftableMaterialPull.select(grid.createRecipeChainMath(groupId), player, staged);
    }

    static final class Step {
        final RecipeId recipe;
        final ItemStack result;

        Step(RecipeId recipe, ItemStack output) {
            this.recipe = recipe;
            ItemStack primary = recipe.getResult();
            result = StockMoves.copyWithCount(primary == null ? output : primary, 1);
        }
    }

    static final class Demand extends RecipeChainMath {
        final Map<RecipeId, Step> steps = new HashMap<>();
        final Set<String> needed = new HashSet<>();
        final Set<String> incomplete = new HashSet<>();

        Demand(List<BookmarkItem> chain, Set<RecipeId> collapsedRecipes) {
            super(chain, collapsedRecipes);
            for (BookmarkItem output : recipeResults) {
                if (!output.emptyFactor()) {
                    steps.computeIfAbsent(output.recipeId, recipe -> new Step(recipe, output.itemStack));
                }
            }
        }

        void count(ItemStackAmount combined) {
            needed.clear();
            incomplete.clear();
            initialItems.clear();
            for (ItemStack stack : combined.values()) {
                if (stack != null) initialItems.add(BookmarkItem.of(-1, stack));
            }
            refresh();
        }

        @Override
        protected long addRequiredAmount(BookmarkItem item, long amount, long maximum, List<ItemStack> returns) {
            long remaining = super.addRequiredAmount(item, amount, maximum, returns);
            if (returns == containerItemsCrafting) returns.clear();
            return remaining;
        }

        @Override
        protected ContainerItemResult getToolsContainerItems(ItemStack stack, long crafts) {
            ContainerItemResult result = super.getToolsContainerItems(stack, crafts);
            // Keep the wear of tools in stock and exclude containers returned by future crafts.
            result.containerItem = null;
            return result;
        }

        @Override
        protected void calculationStepTrigger(BookmarkItem input, BookmarkItem producer, long requested,
                long containers, long inventory, long outstanding, long produced) {
            if (input.type != BookmarkItemType.INGREDIENT || requested <= 0) return;
            needed.addAll(input.permutations.keySet());
            if (outstanding > 0) incomplete.addAll(input.permutations.keySet());
        }
    }
}
