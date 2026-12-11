package cr.chromapie.neikit.preparation;

import java.util.Arrays;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.inventory.IInventory;
import net.minecraft.inventory.InventoryCraftResult;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.inventory.Slot;
import net.minecraft.inventory.SlotCrafting;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.CraftingManager;

import com.cleanroommc.modularui.screen.ModularContainer;
import com.cleanroommc.modularui.utils.item.InvWrapper;
import com.cleanroommc.modularui.widgets.slot.ModularSlot;

import codechicken.nei.NEIServerUtils;

final class PreparationContainer extends ModularContainer {
    final InventoryCrafting matrix = new InventoryCrafting(this, 3, 3);
    final IInventory result = new InventoryCraftResult();
    final InvWrapper stagedInventory;
    final PreparationStock stock;
    final ModularSlot resultSlot = new ModularSlot(new InvWrapper(result), 0).canPut(false).canDragInto(false);
    private final SlotCrafting craftPickup;
    private boolean assembling;

    PreparationContainer(EntityPlayer player, PreparationStock stock) {
        this.stock = stock;
        stagedInventory = new InvWrapper(stock.items);
        craftPickup = new SlotCrafting(player, matrix, result, 0, 0, 0);
    }

    // The enabled check is available on ModularSlot on both sides.
    ModularSlot stagedSlot(Slot slot) {
        if (!(slot instanceof ModularSlot)) return null;
        ModularSlot modular = (ModularSlot) slot;
        return modular.getItemHandler() == stagedInventory ? modular : null;
    }

    @Override
    public void onCraftMatrixChanged(IInventory inventory) {
        if (!assembling && inventory == matrix && isInitialized()) {
            result.setInventorySlotContents(0,
                    CraftingManager.getInstance().findMatchingRecipe(matrix, getPlayer().worldObj));
        }
    }

    @Override
    public ItemStack slotClick(int index, int button, int mode, EntityPlayer player) {
        if (index >= inventorySlots.size()) return null;
        ModularSlot staged = null;
        if (index >= 0) {
            Slot slot = getSlot(index);
            if (slot == resultSlot) {
                clickResult(player, button, mode);
                detectAndSendChanges();
                return null;
            }
            staged = stagedSlot(slot);
            if (staged != null && (mode == 3 || !staged.func_111238_b())) return null;
        }
        ItemStack clicked = super.slotClick(index, button, mode, player);
        // Some vanilla click modes mutate an existing ItemStack in place.
        if (mode == 6 || staged != null) stock.items.markDirty();
        return clicked;
    }

    @Override
    public boolean func_94530_a(ItemStack stack, Slot slot) {
        if (slot == resultSlot) return false;
        ModularSlot staged = stagedSlot(slot);
        return (staged == null || staged.func_111238_b()) && super.func_94530_a(stack, slot);
    }

    @Override
    public ItemStack transferStackInSlot(EntityPlayer player, int index) {
        if (getSlot(index) != resultSlot) return super.transferStackInSlot(player, index);
        ItemStack output = resultSlot.getStack();
        if (output == null || StockMoves.playerRoom(player.inventory, output) < output.stackSize) return null;
        ItemStack crafted = takeResult();
        StockMoves.giveOrDrop(player, crafted);
        return crafted;
    }

    private void clickResult(EntityPlayer player, int button, int mode) {
        onCraftMatrixChanged(matrix);
        ItemStack output = resultSlot.getStack();
        if (output == null || output.stackSize <= 0) return;
        ItemStack held = player.inventory.getItemStack();
        if (mode == 1 && held == null) {
            for (int i = 0; i < 64 && StockMoves.sameItem(output, resultSlot.getStack()); i++) {
                if (transferStackInSlot(player, resultSlot.slotNumber) == null) break;
            }
        } else if (mode == 0 && (button == 0 || button == 1) && fits(output, held)) {
            ItemStack crafted = takeResult();
            if (held != null) crafted.stackSize += held.stackSize;
            player.inventory.setItemStack(crafted);
        } else if (mode == 2 && button >= 0 && button < 9 && held == null) {
            ItemStack hotbar = player.inventory.getStackInSlot(button);
            if (!fits(output, hotbar)) return;
            ItemStack crafted = takeResult();
            if (hotbar != null) crafted.stackSize += hotbar.stackSize;
            player.inventory.setInventorySlotContents(button, crafted);
        } else if (mode == 4 && held == null && !player.worldObj.isRemote) {
            player.dropPlayerItemWithRandomChoice(takeResult(), false);
        }
    }

    private static boolean fits(ItemStack output, ItemStack other) {
        return other == null || StockMoves.sameItem(output, other)
                && other.stackSize + output.stackSize <= StockMoves.limit(output);
    }

    private ItemStack takeResult() {
        assembling = true;
        try {
            ItemStack output = craftPickup.decrStackSize(resultSlot.getStack().stackSize);
            craftPickup.onPickupFromSlot(getPlayer(), output);
            return output;
        } finally {
            assembling = false;
            onCraftMatrixChanged(matrix);
        }
    }

    @Override
    public void onContainerClosed(EntityPlayer player) {
        super.onContainerClosed(player);
        if (player.worldObj.isRemote) return;
        for (int i = 0; i < matrix.getSizeInventory(); i++) {
            ItemStack stack = matrix.getStackInSlotOnClosing(i);
            if (stack != null) StockMoves.giveOrDrop(player, stack);
        }
    }

    int process(ItemStack[] template, ItemStack expected, int quantity, boolean fill) {
        EntityPlayer player = getPlayer();
        if (quantity <= 0 || expected == null || player.inventory.getItemStack() != null) return 0;
        if (fill) {
            Assembly assembly = null;
            int low = 1;
            int high = quantity;
            while (low <= high) {
                int count = (low + high) / 2;
                Assembly proposed = assemble(template, count, expected, true);
                if (proposed == null) high = count - 1;
                else {
                    assembly = proposed;
                    low = count + 1;
                }
            }
            if (assembly != null) commit(assembly);
            return low - 1;
        }

        int done = 0;
        while (done < quantity) {
            Assembly assembly = assemble(template, 1, expected, true);
            if (assembly == null) break;
            if (!assembly.fitsOutput()) {
                assembly = assemble(template, 1, expected, false);
                if (assembly == null || !assembly.fitsOutput()) break;
            }
            commit(assembly);
            if (!matches(expected, resultSlot.getStack())) break;
            StockMoves.giveOrDrop(player, takeResult());
            done++;
        }
        if (done > 0) clearCraftingRemainders();
        return done;
    }

    private Assembly assemble(ItemStack[] template, int multiplier, ItemStack expected, boolean stagingFirst) {
        final Assembly plan = new Assembly();
        for (int index = 0; index < template.length; index++) {
            ItemStack want = template[index];
            if (want == null) continue;
            int amount = want.stackSize * multiplier;
            if (amount <= 0 || amount > StockMoves.limit(want)) return null;
            ItemStack selected = take(plan.oldGrid, want, null, amount);
            ItemStack[] first = stagingFirst ? plan.staged : plan.player;
            ItemStack[] second = stagingFirst ? plan.player : plan.staged;
            selected = take(first, want, selected, amount);
            selected = take(second, want, selected, amount);
            if (selected == null || selected.stackSize != amount) return null;
            plan.grid[index] = selected;
        }
        for (ItemStack leftover : plan.oldGrid) {
            if (leftover != null && !StockMoves.storeInPlayer(plan.player, leftover,
                    getPlayer().inventory.getInventoryStackLimit())) return null;
        }
        InventoryCrafting preview = new InventoryCrafting(this, 3, 3);
        for (int i = 0; i < plan.grid.length; i++) preview.setInventorySlotContents(i, ItemStack.copyItemStack(plan.grid[i]));
        plan.output = CraftingManager.getInstance().findMatchingRecipe(preview, getPlayer().worldObj);
        return matches(expected, plan.output) ? plan : null;
    }

    private static boolean matches(ItemStack expected, ItemStack result) {
        return result != null && result.stackSize == expected.stackSize
                && NEIServerUtils.areStacksSameTypeCraftingWithNBT(expected, result);
    }

    private static ItemStack take(ItemStack[] source, ItemStack want, ItemStack selected, int amount) {
        for (int i = 0; i < source.length && (selected == null || selected.stackSize < amount); i++) {
            ItemStack current = source[i];
            if (current == null || current.stackSize <= 0 || (selected == null
                    ? !NEIServerUtils.areStacksSameTypeCraftingWithNBT(want, current)
                    : !StockMoves.sameItem(selected, current))) continue;
            int count = Math.min(current.stackSize, amount - (selected == null ? 0 : selected.stackSize));
            if (selected == null) selected = StockMoves.copyWithCount(current, count);
            else selected.stackSize += count;
            source[i] = count == current.stackSize ? null : StockMoves.copyWithCount(current, current.stackSize - count);
        }
        return selected;
    }

    private void commit(Assembly plan) {
        assembling = true;
        try {
            System.arraycopy(plan.player, 0, getPlayer().inventory.mainInventory, 0, plan.player.length);
            getPlayer().inventory.markDirty();
            for (int i = 0; i < plan.staged.length; i++) {
                if (plan.staged[i] != stock.items.getStackInSlot(i)) {
                    stock.items.setInventorySlotContents(i, plan.staged[i]);
                }
            }
            for (int i = 0; i < plan.grid.length; i++) matrix.setInventorySlotContents(i, plan.grid[i]);
        } finally {
            assembling = false;
            onCraftMatrixChanged(matrix);
        }
    }

    private void clearCraftingRemainders() {
        EntityPlayer player = getPlayer();
        for (int i = 0; i < matrix.getSizeInventory(); i++) {
            ItemStack stack = matrix.getStackInSlot(i);
            if (stack != null && StockMoves.playerRoom(player.inventory, stack) >= stack.stackSize) {
                StockMoves.giveOrDrop(player, matrix.getStackInSlotOnClosing(i));
            }
        }
        onCraftMatrixChanged(matrix);
    }

    private final class Assembly {
        final ItemStack[] player = getPlayer().inventory.mainInventory.clone();
        final ItemStack[] staged = stock.slots();
        final ItemStack[] oldGrid = new ItemStack[9];
        final ItemStack[] grid = new ItemStack[9];
        ItemStack output;

        Assembly() {
            for (int i = 0; i < oldGrid.length; i++) oldGrid[i] = matrix.getStackInSlot(i);
        }

        boolean fitsOutput() {
            int empty = (int) Arrays.stream(player).filter(stack -> stack == null).count();
            return StockMoves.room(player, empty, output, getPlayer().inventory.getInventoryStackLimit())
                    >= output.stackSize;
        }
    }
}
