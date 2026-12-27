package cr.chromapie.neikit;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

import net.minecraft.inventory.Container;
import net.minecraft.inventory.Slot;
import net.minecraft.inventory.SlotCrafting;
import net.minecraft.item.ItemStack;

import codechicken.nei.ItemStackAmount;
import codechicken.nei.bookmark.BookmarkItem;
import codechicken.nei.recipe.Recipe.RecipeId;
import cr.chromapie.neikit.CraftableMaterialPull.Batch;
import cr.chromapie.neikit.preparation.Preparation;
import cr.chromapie.neikit.preparation.PreparationClient;

final class CraftingPlanTracker {
    private List<BookmarkItem> chain = Collections.emptyList();
    private Set<RecipeId> collapsed = Collections.emptySet();
    private PlanSolver solver;
    private Plan calculated;
    private ItemStack[] slots;
    private ItemStackAmount inventory;
    private ItemStackAmount staged;
    private long preparationVersion;
    private String language;
    private Batch extracted;

    boolean isComplete() {
        return calculated == Plan.COMPLETE;
    }

    Plan current() {
        return calculated == null ? Plan.NO_TREE : calculated;
    }

    void clearTree() {
        solver = null;
        calculated = null;
        chain = Collections.emptyList();
        collapsed = Collections.emptySet();
    }

    void discardInventory() {
        slots = null;
        inventory = null;
        staged = null;
    }

    void updateTree(Map<Integer, BookmarkItem> items, Set<RecipeId> collapsedRecipes) {
        // Sort by position so moving a different group cannot change this group's definition.
        List<BookmarkItem> ordered = new ArrayList<>(new TreeMap<>(items).values());
        if (solver != null && collapsed.equals(collapsedRecipes) && sameChain(ordered)) {
            return;
        }
        collapsed = new HashSet<>(collapsedRecipes);
        chain = new ArrayList<>(ordered.size());
        for (BookmarkItem item : ordered) {
            BookmarkItem copy = item.copy();
            copy.itemStack = item.itemStack.copy();
            copy.permutations = new HashMap<>();
            item.permutations.forEach((key, stack) -> copy.permutations.put(key, stack.copy()));
            chain.add(copy);
        }
        solver = new PlanSolver(new ArrayList<>(items.values()), collapsed);
        calculated = null;
    }

    boolean updateInventory(Container container) {
        if (isComplete()) {
            return false;
        }
        boolean changed = slots == null || slots.length != container.inventorySlots.size();
        if (changed) {
            slots = new ItemStack[container.inventorySlots.size()];
        }
        for (int i = 0; i < slots.length; i++) {
            Slot slot = (Slot) container.inventorySlots.get(i);
            ItemStack stack = slot instanceof SlotCrafting ? null : slot.getStack();
            if (!ItemStack.areItemStacksEqual(slots[i], stack)) {
                slots[i] = ItemStack.copyItemStack(stack);
                changed = true;
            }
        }
        boolean stockChanged = staged == null || Preparation.enabled && preparationVersion != PreparationClient.stockVersion();
        if (stockChanged) {
            ItemStackAmount stock = new ItemStackAmount();
            if (Preparation.enabled) {
                preparationVersion = PreparationClient.stockVersion();
                PreparationClient.addStock(stock);
            }
            stockChanged = !stock.equals(staged);
            staged = stock;
        }
        if (changed) {
            ItemStackAmount snapshot = new ItemStackAmount();
            for (ItemStack stack : slots) {
                if (stack != null) snapshot.add(stack);
            }
            changed = !snapshot.equals(inventory);
            inventory = snapshot;
        }
        Batch latest = Preparation.enabled ? PreparationClient.extractedRecipe() : null;
        if (!changed && !stockChanged && latest == extracted) return false;
        extracted = latest;
        if (extracted != null && extracted.materials.values().stream().noneMatch(inventory::contains)) {
            PreparationClient.clearExtractedRecipe();
            extracted = null;
        }
        calculated = null;
        return true;
    }

    Plan refresh(String currentLanguage, boolean scheduled) {
        if (isComplete()) {
            return Plan.COMPLETE;
        }
        if (calculated == null || !currentLanguage.equals(language)) {
            language = currentLanguage;
            calculated = solver.calculate(inventory, staged, extracted);
            if (extracted != null && !extracted.recipe.equals(calculated.preview)) {
                PreparationClient.clearExtractedRecipe();
                extracted = null;
            }
            if (isComplete()) {
                discardInventory();
            }
        }
        // Only completion bypasses the normal cadence for publishing active plans.
        return scheduled || isComplete() ? calculated : null;
    }

    private boolean sameChain(List<BookmarkItem> current) {
        if (chain.size() != current.size()) {
            return false;
        }
        for (int i = 0; i < chain.size(); i++) {
            BookmarkItem previous = chain.get(i);
            BookmarkItem item = current.get(i);
            if (!Objects.equals(previous.recipeId, item.recipeId) || previous.type != item.type
                    || previous.multiplier != item.multiplier || previous.factor != item.factor
                    || previous.chance != item.chance || previous.fluidCellAmount != item.fluidCellAmount
                    || !ItemStack.areItemStacksEqual(previous.itemStack, item.itemStack)
                    || !samePermutations(previous.permutations, item.permutations)) {
                return false;
            }
        }
        return true;
    }

    private static boolean samePermutations(Map<String, ItemStack> previous, Map<String, ItemStack> current) {
        if (previous.size() != current.size()) {
            return false;
        }
        for (Map.Entry<String, ItemStack> entry : previous.entrySet()) {
            if (!ItemStack.areItemStacksEqual(entry.getValue(), current.get(entry.getKey()))) {
                return false;
            }
        }
        return true;
    }
}
