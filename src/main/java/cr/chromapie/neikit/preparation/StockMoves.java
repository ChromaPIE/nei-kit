package cr.chromapie.neikit.preparation;

import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.item.ItemStack;

final class StockMoves {
    private StockMoves() {}

    static boolean sameItem(ItemStack a, ItemStack b) {
        return a != null && b != null && a.isItemEqual(b) && ItemStack.areItemStackTagsEqual(a, b);
    }

    static int limit(ItemStack stack) {
        return Math.min(64, stack.getMaxStackSize());
    }

    static int room(ItemStack[] slots, int emptySlots, ItemStack stack, int limit) {
        int count = emptySlots * Math.min(limit, limit(stack));
        for (ItemStack current : slots) {
            if (sameItem(stack, current)) {
                count += Math.max(0, Math.min(limit, limit(current)) - current.stackSize);
            }
        }
        return count;
    }

    static int playerRoom(InventoryPlayer inventory, ItemStack stack) {
        int empty = 0;
        for (ItemStack current : inventory.mainInventory) {
            if (current == null) empty++;
        }
        return room(inventory.mainInventory, empty, stack, inventory.getInventoryStackLimit());
    }

    /** Inserts into a snapshot without mutating any of the stack objects shared with the real inventory. */
    static boolean storeInPlayer(ItemStack[] slots, ItemStack stack, int inventoryLimit) {
        int remaining = stack.stackSize;
        int limit = Math.min(inventoryLimit, limit(stack));
        for (int i = 0; i < slots.length && remaining > 0; i++) {
            ItemStack current = slots[i];
            if (sameItem(stack, current) && current.stackSize < limit) {
                int count = Math.min(remaining, limit - current.stackSize);
                slots[i] = copyWithCount(current, current.stackSize + count);
                remaining -= count;
            }
        }
        for (int i = 0; i < slots.length && remaining > 0; i++) {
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
