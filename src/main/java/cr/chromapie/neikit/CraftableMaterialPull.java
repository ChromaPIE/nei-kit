package cr.chromapie.neikit;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.item.ItemStack;

import codechicken.nei.BookmarkPanel;
import codechicken.nei.ItemStackAmount;
import codechicken.nei.api.IBookmarkContainerHandler;
import codechicken.nei.bookmark.BookmarkItem;
import codechicken.nei.bookmark.BookmarkItem.BookmarkItemType;
import codechicken.nei.recipe.Recipe.RecipeId;
import codechicken.nei.recipe.StackInfo;
import codechicken.nei.recipe.chain.RecipeChainMath;
import cr.chromapie.neikit.preparation.Preparation;
import cr.chromapie.neikit.preparation.PreparationClient;

public final class CraftableMaterialPull {
    private static final int PLAYER_STOCK = -1;
    private static final int CONTAINER_STOCK = -2;

    private CraftableMaterialPull() {}

    public static void pull(BookmarkPanel panel, int groupId, GuiContainer gui, IBookmarkContainerHandler handler) {
        pull(panel, panel.getGrid().createRecipeChainMath(groupId), groupId, gui, handler);
    }

    public static void pull(BookmarkPanel panel, RecipeChainMath chain, int groupId, GuiContainer gui,
            IBookmarkContainerHandler handler) {
        ItemStackAmount player = ItemStackAmount.of(Arrays.asList(gui.mc.thePlayer.inventory.mainInventory));
        if (Preparation.enabled) PreparationClient.addStock(player);
        ItemStackAmount container = ItemStackAmount.of(handler.getStorageStacks(gui));
        ItemStackAmount materials = select(chain, player, container);
        if (!materials.isEmpty()) {
            List<BookmarkItem> items = new ArrayList<>();
            for (ItemStack stack : materials.values()) {
                items.add(BookmarkItem.of(groupId, stack));
            }
            panel.pullBookmarkItems(RecipeChainMath.of(items, Collections.emptySet()), false);
        }
    }

    public static ItemStackAmount select(RecipeChainMath chain, ItemStackAmount player, ItemStackAmount container) {
        ItemStackAmount materials = new ItemStackAmount();
        if (chain.outputRecipes.isEmpty() || container.isEmpty()) {
            return materials;
        }
        chain.initialItems.clear();
        addStock(chain.initialItems, PLAYER_STOCK, player);
        addStock(chain.initialItems, CONTAINER_STOCK, container);
        chain.refresh();

        Map<RecipeId, Long> pending = new LinkedHashMap<>();
        for (BookmarkItem result : chain.recipeResults) {
            if (result.getMultiplier() > 0) {
                pending.putIfAbsent(result.recipeId, result.getMultiplier());
            }
        }
        Map<RecipeId, List<BookmarkItem>> ingredients = new HashMap<>();
        for (BookmarkItem input : chain.recipeIngredients) {
            if (!input.emptyFactor()) {
                ingredients.computeIfAbsent(input.recipeId, key -> new ArrayList<>()).add(input);
            }
        }
        List<RecipeId> order = new ArrayList<>();
        Set<RecipeId> visited = new HashSet<>();
        for (RecipeId recipe : pending.keySet()) {
            addInDependencyOrder(recipe, chain, pending, ingredients, visited, order);
        }

        PhysicalStock stock = new PhysicalStock(chain.initialItems);
        boolean paused = StackInfo.isPausedItemDamageSound();
        StackInfo.pauseItemDamageSound(true);
        try {
            for (RecipeId recipe : order) {
                stock.reserve(ingredients.getOrDefault(recipe, Collections.emptyList()), pending.get(recipe));
            }
        } finally {
            StackInfo.pauseItemDamageSound(paused);
        }
        for (BookmarkItem item : chain.initialItems) {
            long amount = stock.reserved.amounts.getOrDefault(item, 0L);
            if (item.groupId == CONTAINER_STOCK && amount > 0) {
                materials.add(item.getItemStack(amount));
            }
        }
        return materials;
    }

    private static void addStock(List<BookmarkItem> items, int source, ItemStackAmount stock) {
        for (ItemStack stack : stock.values()) {
            if (stack != null) {
                items.add(BookmarkItem.of(source, stack));
            }
        }
    }

    private static void addInDependencyOrder(RecipeId recipe, RecipeChainMath chain, Map<RecipeId, Long> pending,
            Map<RecipeId, List<BookmarkItem>> ingredients, Set<RecipeId> visited, List<RecipeId> order) {
        if (!visited.add(recipe)) {
            return;
        }
        for (BookmarkItem ingredient : ingredients.getOrDefault(recipe, Collections.emptyList())) {
            BookmarkItem producer = chain.preferredItems.get(ingredient);
            if (producer != null && pending.containsKey(producer.recipeId)) {
                addInDependencyOrder(producer.recipeId, chain, pending, ingredients, visited, order);
            }
        }
        order.add(recipe);
    }

    private static final class PhysicalStock extends RecipeChainMath {
        private Reservation reserved = new Reservation(Collections.emptyMap(), Collections.emptyList());
        private boolean missing;

        PhysicalStock(List<BookmarkItem> stock) {
            super(Collections.emptyList(), Collections.emptySet());
            initialItems.addAll(stock);
        }

        void reserve(List<BookmarkItem> inputs, long crafts) {
            // Probe complete batches against the same stock before committing a reservation.
            Reservation full = tryReserve(inputs, crafts);
            if (full != null) {
                reserved = full;
                return;
            }
            Reservation best = reserved;
            long low = 0;
            long high = crafts;
            while (high - low > 1) {
                long count = low + (high - low) / 2;
                Reservation attempt = tryReserve(inputs, count);
                if (attempt == null) {
                    high = count;
                } else {
                    low = count;
                    best = attempt;
                }
            }
            reserved = best;
        }

        private Reservation tryReserve(List<BookmarkItem> inputs, long crafts) {
            requiredAmount.clear();
            requiredAmount.putAll(reserved.amounts);
            containerItemsInventory.clear();
            for (ItemStack tool : reserved.tools) {
                containerItemsInventory.add(tool.copy());
            }
            missing = false;
            for (BookmarkItem input : inputs) {
                calculateSuitableRecipe(input, crafts, Collections.emptyList());
                if (missing) {
                    return null;
                }
            }
            return new Reservation(new HashMap<>(requiredAmount), new ArrayList<>(containerItemsInventory));
        }

        @Override
        protected long addRequiredAmount(BookmarkItem item, long amount, long maximum, List<ItemStack> containers) {
            return item.type == BookmarkItemType.ITEM ? super.addRequiredAmount(item, amount, maximum, containers) : amount;
        }

        @Override
        protected void calculationStepTrigger(BookmarkItem ingredient, BookmarkItem producer, long requested,
                long containers, long inventory, long outstanding, long produced) {
            missing = outstanding > 0;
        }

        @Override
        protected ContainerItemResult getToolsContainerItems(ItemStack stack, long steps) {
            ContainerItemResult result = super.getToolsContainerItems(stack, steps);
            // Reusable tools keep their wear. Recipe returns become available after crafting.
            result.containerItem = null;
            return result;
        }
    }

    private static final class Reservation {
        final Map<BookmarkItem, Long> amounts;
        final List<ItemStack> tools;

        Reservation(Map<BookmarkItem, Long> amounts, List<ItemStack> tools) {
            this.amounts = amounts;
            this.tools = tools;
        }
    }
}
