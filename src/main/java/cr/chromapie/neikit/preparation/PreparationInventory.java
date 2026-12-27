package cr.chromapie.neikit.preparation;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import net.minecraft.item.ItemStack;

import codechicken.nei.ItemStackAmount;
import codechicken.nei.NEIClientUtils;
import codechicken.nei.PositionedStack;
import codechicken.nei.recipe.GuiOverlayButton.ItemOverlayState;

/** One complete stock update, including material on hidden pages. */
final class PreparationInventory {
    final ItemStack[] slots;
    private final List<ItemStack> items = new ArrayList<>();

    PreparationInventory(ItemStack[] slots) {
        this.slots = slots;
        for (ItemStack stack : slots) {
            if (stack != null && stack.stackSize > 0) items.add(stack);
        }
    }

    // Stock and player slots arrive in separate packets. Do not preview a rejected or partial transfer.
    static boolean transferred(List<ItemStack> requested, ItemStackAmount carried, ItemStackAmount staged,
            ItemStackAmount now, ItemStackAmount remaining) {
        for (ItemStack stack : requested) {
            if (now.getOrDefault(stack, 0) - carried.getOrDefault(stack, 0) < stack.stackSize
                    || staged.getOrDefault(stack, 0) - remaining.getOrDefault(stack, 0) < stack.stackSize) return false;
        }
        return !requested.isEmpty();
    }

    void addTo(ItemStackAmount inventory) {
        inventory.addAll(items);
    }

    ItemStackAmount plan(ItemStackAmount inventory, boolean includesPreparation) {
        if (!includesPreparation) addTo(inventory);
        return inventory;
    }

    void preferStaged(List<PositionedStack> ingredients, int[] slots, ItemStack[] grid, int batches) {
        if (items.isEmpty()) return;
        ItemStackAmount remaining = ItemStackAmount.of(items);
        // Keep NEI's assignments covered before spending a spare variant on a flexible slot.
        for (int slot : slots) {
            ItemStack selected = grid[slot];
            long count = remaining.getOrDefault(selected, 0L);
            remaining.put(selected, count - (long) selected.stackSize * batches);
        }
        for (int i = 0; i < slots.length; i++) {
            ItemStack selected = grid[slots[i]];
            long balance = remaining.getOrDefault(selected, 0L);
            if (balance >= 0) continue;
            for (ItemStack alternative : ingredients.get(i).items) {
                long spare = remaining.getOrDefault(alternative, 0L);
                long required = (long) alternative.stackSize * batches;
                if (required <= 0 || spare < required || required > StockMoves.limit(alternative)) continue;
                grid[slots[i]] = alternative.copy();
                remaining.put(alternative, spare - required);
                remaining.put(selected, balance + (long) selected.stackSize * batches);
                break;
            }
        }
    }

    List<ItemStack> terminalItems(List<ItemStack> provided, Supplier<ItemStackAmount> coveredTerminal) {
        if (provided.isEmpty()) {
            ItemStackAmount network = coveredTerminal.get();
            if (network != null) provided = network.values();
        }
        if (items.isEmpty()) return provided;
        List<ItemStack> combined = new ArrayList<>(items.size() + provided.size());
        combined.addAll(items);
        combined.addAll(provided);
        return combined;
    }

    List<ItemOverlayState> terminalPresence(List<PositionedStack> ingredients, List<ItemStack> physical,
            ItemStackAmount network) {
        ItemStackAmount available = new ItemStackAmount();
        addTo(available);
        available.addAll(physical);
        if (network != null) {
            // Select each ME entry once even when several slots accept the same permutation.
            ItemStackAmount relevant = new ItemStackAmount();
            for (PositionedStack ingredient : ingredients) {
                for (ItemStack candidate : ingredient.items) {
                    long count = network.getOrDefault(candidate, 0L);
                    if (count > 0) relevant.put(candidate, count);
                }
            }
            available.putAll(relevant);
        }
        // NEI decrements the stacks it matches. values() gives it disposable copies.
        return NEIClientUtils.presenceOverlay(ingredients, available.values());
    }
}
