package cr.chromapie.neikit.preparation;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.item.ItemStack;

import codechicken.nei.ItemStackAmount;
import codechicken.nei.bookmark.BookmarkGrid;
import codechicken.nei.bookmark.BookmarkGroup;
import codechicken.nei.bookmark.BookmarkItem;
import codechicken.nei.bookmark.BookmarkItem.BookmarkItemType;
import codechicken.nei.recipe.chain.RecipeChainMath;

final class PreparationReadiness {
    private static final int SUFFICIENT = 0xC85C9E64;
    private static final int SHORT = 0xD4C3A24D;
    private final Map<ItemStack, Integer> colors = new IdentityHashMap<>();
    private ItemStack[] previousPlayer = new ItemStack[0];
    private PreparationContainer container;
    private BookmarkGroup group;
    private Demand demand;
    private long inventoryRevision;
    private long definitionRevision;

    void update(PreparationContainer current, BookmarkGrid grid, int groupId, long treeRevision) {
        BookmarkGroup active = grid == null ? null : grid.getGroup(groupId);
        if (current == null || active == null || active.crafting == null) {
            colors.clear();
            container = null;
            group = null;
            demand = null;
            return;
        }
        boolean newTree = current != container || active != group || treeRevision != definitionRevision;
        if (newTree) {
            container = current;
            group = active;
            definitionRevision = treeRevision;
            demand = new Demand(new ArrayList<>(grid.createChainItems(groupId).values()), active);
        }
        ItemStack[] player = current.getPlayer().inventory.mainInventory;
        boolean changed = newTree || inventoryRevision != current.stock.revision;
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

    private static final class Demand extends RecipeChainMath {
        final Set<String> needed = new HashSet<>();
        final Set<String> incomplete = new HashSet<>();

        Demand(List<BookmarkItem> chain, BookmarkGroup group) {
            super(chain, group.collapsedRecipes);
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
