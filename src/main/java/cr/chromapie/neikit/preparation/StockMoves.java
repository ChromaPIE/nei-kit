package cr.chromapie.neikit.preparation;

import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.item.ItemStack;

import codechicken.nei.NEIServerUtils;

public final class StockMoves {
    static final int HOTBAR_SLOTS = 9;
    // Backhand appends the offhand after the hotbar and three inventory rows.
    public static final int PLAYER_STORAGE_SLOTS = 36;
    static final int MAIN_INVENTORY_SLOTS = PLAYER_STORAGE_SLOTS - HOTBAR_SLOTS;

    private StockMoves() {}

    public static boolean sameItem(ItemStack a, ItemStack b) {
        return a != null && b != null && a.isItemEqual(b) && ItemStack.areItemStackTagsEqual(a, b);
    }

    // AE2 prefetches before crafting and sends unused refills to ME storage.
    static boolean needsRefill(ItemStack current) {
        if (current == null) return true;
        return current.stackSize == 1 && (!current.getItem().hasContainerItem(current)
                || current.getItem().doesContainerItemLeaveCraftingGrid(current));
    }

    static int limit(ItemStack stack) {
        return Math.min(64, stack.getMaxStackSize());
    }

    public static boolean fits(ItemStack[] inventory, Iterable<ItemStack> materials, int inventoryLimit,
            boolean mainInventoryOnly) {
        ItemStack[] snapshot = inventory.clone();
        for (ItemStack stack : materials) {
            if (!storeInPlayer(snapshot, stack, inventoryLimit, mainInventoryOnly)) return false;
        }
        return true;
    }

    static int playerRoom(ItemStack[] slots, ItemStack stack, int inventoryLimit) {
        return playerRoom(slots, stack, inventoryLimit, false);
    }

    static int playerRoom(ItemStack[] slots, ItemStack stack, int inventoryLimit, boolean mainInventoryOnly) {
        int count = 0;
        int limit = Math.min(inventoryLimit, limit(stack));
        int end = Math.min(slots.length, PLAYER_STORAGE_SLOTS);
        for (int i = mainInventoryOnly ? HOTBAR_SLOTS : 0; i < end; i++) {
            ItemStack current = slots[i];
            if (current == null) {
                count += limit;
            } else if (sameItem(stack, current)) {
                count += Math.max(0, limit - current.stackSize);
            }
        }
        return count;
    }

    static int playerRoom(InventoryPlayer inventory, ItemStack stack) {
        return playerRoom(inventory.mainInventory, stack, inventory.getInventoryStackLimit());
    }

    /** Inserts into a snapshot without mutating any of the stack objects shared with the real inventory. */
    static boolean storeInPlayer(ItemStack[] slots, ItemStack stack, int inventoryLimit) {
        return storeInPlayer(slots, stack, inventoryLimit, false);
    }

    static boolean storeInPlayer(ItemStack[] slots, ItemStack stack, int inventoryLimit, boolean mainInventoryOnly) {
        return insert(slots, stack, inventoryLimit, mainInventoryOnly) == 0;
    }

    public static int insert(ItemStack[] slots, ItemStack stack, int inventoryLimit) {
        return insert(slots, stack, inventoryLimit, false);
    }

    private static int insert(ItemStack[] slots, ItemStack stack, int inventoryLimit, boolean mainInventoryOnly) {
        int remaining = stack.stackSize;
        int limit = Math.min(inventoryLimit, limit(stack));
        if (limit <= 0) return remaining;
        int start = mainInventoryOnly ? HOTBAR_SLOTS : 0;
        int end = Math.min(slots.length, PLAYER_STORAGE_SLOTS);
        for (int i = start; i < end && remaining > 0; i++) {
            ItemStack current = slots[i];
            if (sameItem(stack, current) && current.stackSize < limit) {
                int count = Math.min(remaining, limit - current.stackSize);
                slots[i] = copyWithCount(current, current.stackSize + count);
                remaining -= count;
            }
        }
        for (int i = start; i < end && remaining > 0; i++) {
            if (slots[i] == null) {
                int count = Math.min(remaining, limit);
                slots[i] = copyWithCount(stack, count);
                remaining -= count;
            }
        }
        return remaining;
    }

    public static ItemStack copyWithCount(ItemStack stack, int count) {
        ItemStack copy = stack.copy();
        copy.stackSize = count;
        return copy;
    }

    static ItemStack reserveIngredient(ItemStack[] staged, ItemStack[] grid, ItemStack[] player, ItemStack want,
            int amount, boolean stagingFirst) {
        // A full bag may need to free a slot for the old grid or the crafted output.
        return stagingFirst ? reserveIngredient(want, amount, staged, grid, player)
                : reserveIngredient(want, amount, grid, player, staged);
    }

    static ItemStack reserveIngredient(ItemStack want, int amount, ItemStack[]... sources) {
        ItemStack selected = null;
        for (ItemStack[] source : sources) selected = take(source, want, selected, amount);
        return selected;
    }

    private static ItemStack take(ItemStack[] source, ItemStack want, ItemStack selected, int amount) {
        for (int i = 0; i < source.length && (selected == null || selected.stackSize < amount); i++) {
            ItemStack current = source[i];
            if (current == null || current.stackSize <= 0 || (selected == null
                    ? !NEIServerUtils.areStacksSameTypeCraftingWithNBT(want, current)
                    : !sameItem(selected, current))) continue;
            int count = Math.min(current.stackSize, amount - (selected == null ? 0 : selected.stackSize));
            if (selected == null) selected = copyWithCount(current, count);
            else selected.stackSize += count;
            source[i] = count == current.stackSize ? null : copyWithCount(current, current.stackSize - count);
        }
        return selected;
    }

    static void putInPlayer(InventoryPlayer inventory, ItemStack remainder) {
        putInPlayer(inventory, remainder, false);
    }

    static void putInPlayer(InventoryPlayer inventory, ItemStack remainder, boolean mainInventoryOnly) {
        int left = insert(inventory.mainInventory, remainder, inventory.getInventoryStackLimit(), mainInventoryOnly);
        if (left != remainder.stackSize) {
            remainder.stackSize = left;
            inventory.markDirty();
        }
    }

    static boolean dropOverflow(EntityPlayer player, ItemStack stack) {
        if (player.worldObj.isRemote) return true;
        EntityItem item = new EntityItem(player.worldObj, player.posX, player.posY + player.getEyeHeight() - 0.3,
                player.posZ, stack.copy());
        item.delayBeforeCanPickup = 40;
        return player.worldObj.spawnEntityInWorld(item);
    }

    static void giveOrDrop(EntityPlayer player, ItemStack stack) {
        putInPlayer(player.inventory, stack);
        if (stack.stackSize > 0) dropOverflow(player, stack);
    }
}
