package cr.chromapie.neikit.preparation;

import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.item.ItemStack;

final class StockMoves {
    // Backhand appends the offhand after the hotbar and three inventory rows.
    private static final int PLAYER_STORAGE_SLOTS = 36;

    private StockMoves() {}

    static boolean sameItem(ItemStack a, ItemStack b) {
        return a != null && b != null && a.isItemEqual(b) && ItemStack.areItemStackTagsEqual(a, b);
    }

    static int limit(ItemStack stack) {
        return Math.min(64, stack.getMaxStackSize());
    }

    static int playerRoom(ItemStack[] slots, ItemStack stack, int inventoryLimit) {
        int count = 0;
        int limit = Math.min(inventoryLimit, limit(stack));
        int end = Math.min(slots.length, PLAYER_STORAGE_SLOTS);
        for (int i = 0; i < end; i++) {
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
        int remaining = stack.stackSize;
        int limit = Math.min(inventoryLimit, limit(stack));
        int end = Math.min(slots.length, PLAYER_STORAGE_SLOTS);
        for (int i = 0; i < end && remaining > 0; i++) {
            ItemStack current = slots[i];
            if (sameItem(stack, current) && current.stackSize < limit) {
                int count = Math.min(remaining, limit - current.stackSize);
                slots[i] = copyWithCount(current, current.stackSize + count);
                remaining -= count;
            }
        }
        for (int i = 0; i < end && remaining > 0; i++) {
            if (slots[i] == null) {
                int count = Math.min(remaining, limit);
                slots[i] = copyWithCount(stack, count);
                remaining -= count;
            }
        }
        return remaining == 0;
    }

    static ItemStack copyWithCount(ItemStack stack, int count) {
        ItemStack copy = stack.copy();
        copy.stackSize = count;
        return copy;
    }

    static void putInPlayer(InventoryPlayer inventory, ItemStack remainder) {
        int count = Math.min(remainder.stackSize, playerRoom(inventory, remainder));
        if (count > 0) {
            storeInPlayer(inventory.mainInventory, copyWithCount(remainder, count), inventory.getInventoryStackLimit());
            inventory.markDirty();
            remainder.stackSize -= count;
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
