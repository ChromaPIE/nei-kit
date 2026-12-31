package cr.chromapie.neikit;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;

import net.minecraft.inventory.Container;
import net.minecraft.inventory.Slot;
import net.minecraft.inventory.SlotCrafting;
import net.minecraft.item.ItemStack;
import net.minecraftforge.fluids.FluidStack;

import codechicken.nei.ItemStackAmount;
import codechicken.nei.bookmark.BookmarkItem;
import codechicken.nei.recipe.Recipe.RecipeId;
import cr.chromapie.neikit.CraftableMaterialPull.Batch;
import cr.chromapie.neikit.preparation.Preparation;
import cr.chromapie.neikit.preparation.PreparationClient;

final class CraftingPlanTracker {
    private List<BookmarkItem> chain = Collections.emptyList();
    private List<Integer> positions = Collections.emptyList();
    private Set<RecipeId> collapsed = Collections.emptySet();
    private PlanSolver solver;
    private Plan calculated;
    private ItemStack[] slots;
    private ItemStackAmount inventory;
    private ItemStack cursor;
    private ItemStackAmount staged;
    private List<FluidStack> stagedFluids = Collections.emptyList();
    private long preparationVersion;
    private String language;
    private Batch extracted;
    private long definitionVersion;
    private MeContinuation.Progress progress = MeContinuation.Progress.EMPTY;

    boolean isComplete() {
        return calculated == Plan.COMPLETE;
    }

    Plan current() {
        return calculated == null ? Plan.NO_TREE : calculated;
    }

    long definitionVersion() {
        return definitionVersion;
    }

    void clearTree() {
        solver = null;
        calculated = null;
        chain = Collections.emptyList();
        positions = Collections.emptyList();
        collapsed = Collections.emptySet();
    }

    void reopen() {
        if (isComplete()) calculated = null;
    }

    void discardInventory() {
        slots = null;
        inventory = null;
        staged = null;
    }

    void updateTree(Map<Integer, BookmarkItem> items, Set<RecipeId> collapsedRecipes) {
        boolean sameGroup = solver != null && chain.size() == items.size() && collapsed.equals(collapsedRecipes);
        if (sameGroup && sameChain(items, positions)) return;
        // Inserting rows in another group can move every position without changing this tree.
        Map<Integer, BookmarkItem> sorted = new TreeMap<>(items);
        positions = new ArrayList<>(sorted.keySet());
        if (sameGroup && sameChain(items, positions)) return;
        collapsed = new HashSet<>(collapsedRecipes);
        chain = new ArrayList<>(sorted.size());
        for (BookmarkItem item : sorted.values()) {
            BookmarkItem copy = item.copy();
            copy.itemStack = item.itemStack.copy();
            copy.permutations = new LinkedHashMap<>();
            item.permutations.forEach((key, stack) -> copy.permutations.put(key, stack.copy()));
            chain.add(copy);
        }
        solver = new PlanSolver(chain, collapsed);
        definitionVersion++;
        calculated = null;
    }

    boolean updateInventory(Container container) {
        return updateInventory(container, null, batch -> false);
    }

    boolean updateInventory(Container container, ItemStack held, Predicate<Batch> loaded) {
        MeContinuation.Progress nextProgress = MeContinuation.progress();
        if (isComplete() && nextProgress == progress) {
            return false;
        }
        boolean changed = slots == null || slots.length != container.inventorySlots.size();
        if (changed) {
            slots = new ItemStack[container.inventorySlots.size()];
        }
        if (!ItemStack.areItemStacksEqual(cursor, held)) {
            cursor = ItemStack.copyItemStack(held);
            changed = true;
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
            List<FluidStack> nativeStock = Preparation.enabled ? PreparationClient.stagedFluids() : Collections.emptyList();
            stockChanged = !stock.equals(staged) || nativeStock != stagedFluids;
            staged = stock;
            stagedFluids = nativeStock;
        }
        if (changed) {
            ItemStackAmount snapshot = new ItemStackAmount();
            for (ItemStack stack : slots) {
                if (stack != null) snapshot.add(stack);
            }
            if (cursor != null) snapshot.add(cursor);
            changed = !snapshot.equals(inventory);
            inventory = snapshot;
            if (changed) MeContinuation.localStockChanged();
        }
        Batch latest = Preparation.enabled ? PreparationClient.extractedRecipe() : null;
        if (latest != null && !latest.hasMaterials(inventory) && !loaded.test(latest)) {
            PreparationClient.clearExtractedRecipe();
            latest = null;
        }
        if (!changed && !stockChanged && latest == extracted && progress == nextProgress) return false;
        progress = nextProgress;
        extracted = latest;
        calculated = null;
        return true;
    }

    Plan refresh(String currentLanguage, boolean scheduled) {
        if (isComplete()) {
            return Plan.COMPLETE;
        }
        boolean translated = !currentLanguage.equals(language);
        if (calculated == null || translated) {
            if (translated) solver.languageChanged();
            language = currentLanguage;
            calculated = solver.calculate(inventory, staged, stagedFluids, extracted, progress);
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

    private boolean sameChain(Map<Integer, BookmarkItem> current, List<Integer> keys) {
        for (int i = 0; i < chain.size(); i++) {
            BookmarkItem previous = chain.get(i);
            BookmarkItem item = current.get(keys.get(i));
            if (item == null || !Objects.equals(previous.recipeId, item.recipeId) || previous.type != item.type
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
