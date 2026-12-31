package cr.chromapie.neikit.preparation;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.ContainerPlayer;
import net.minecraft.inventory.ContainerWorkbench;
import net.minecraft.inventory.IInventory;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.inventory.Slot;
import net.minecraft.inventory.SlotCrafting;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.CraftingManager;

final class PreparationWorkbench {
    private static final String STATION = "tconstruct.tools.inventory.CraftingStationContainer";
    private static final String STATION_MATRIX = "tconstruct.tools.inventory.InventoryCraftingStation";
    private static final String STATION_RESULT = "tconstruct.tools.inventory.SlotCraftingStation";
    private static final String STATION_CHEST = "tconstruct.tools.gui.ChestSlot";
    private static final Container PREVIEW = new Container() {
        @Override public void onCraftMatrixChanged(IInventory inventory) {}
        @Override public boolean canInteractWith(EntityPlayer player) { return false; }
    };

    final int width;
    final boolean station;
    private final Container container;
    private final InventoryCrafting matrix;
    private final SlotCrafting result;

    private PreparationWorkbench(Container container, InventoryCrafting matrix, SlotCrafting result, int width,
            boolean station) {
        this.container = container;
        this.matrix = matrix;
        this.result = result;
        this.width = width;
        this.station = station;
    }

    static PreparationWorkbench of(Container container) {
        if (container == null || container.inventorySlots.size() < 5) return null;
        Class<?> type = container.getClass();
        Slot result = container.getSlot(0);
        if (!(result instanceof SlotCrafting)) return null;
        if (type == ContainerWorkbench.class) {
            ContainerWorkbench bench = (ContainerWorkbench) container;
            if (result.inventory == bench.craftResult) {
                return new PreparationWorkbench(container, bench.craftMatrix, (SlotCrafting) result, 3, false);
            }
        } else if (type == ContainerPlayer.class) {
            ContainerPlayer pack = (ContainerPlayer) container;
            if (result.inventory == pack.craftResult) {
                return new PreparationWorkbench(container, pack.craftMatrix, (SlotCrafting) result, 2, false);
            }
        } else if (type.getName().equals(STATION) && result.getClass().getName().equals(STATION_RESULT)) {
            // These slots are backed by the station tile's result and crafting inventories.
            IInventory grid = container.getSlot(1).inventory;
            if (grid.getClass().getName().equals(STATION_MATRIX)) {
                return new PreparationWorkbench(container, (InventoryCrafting) grid, (SlotCrafting) result, 3, true);
            }
        }
        return null;
    }

    boolean isSource(Slot slot, EntityPlayer player) {
        int index = slot.getSlotIndex();
        return (slot.inventory == matrix || slot.inventory == player.inventory
                && index >= 0 && index < Math.min(StockMoves.PLAYER_STORAGE_SLOTS, player.inventory.mainInventory.length)
                || isChestSlot(slot)) && slot.canTakeStack(player);
    }

    private boolean isChestSlot(Slot slot) {
        return station && slot.getClass().getName().equals(STATION_CHEST);
    }

    int process(EntityPlayer player, PreparationStock stock, ItemStack[] template, ItemStack expected, int quantity,
            boolean fill) {
        if (template == null || template.length != 9 || expected == null || expected.stackSize <= 0
                || quantity <= 0 || quantity > 64
                || player.inventory.getItemStack() != null) return 0;
        ItemStack[] pattern = new ItemStack[width * width];
        boolean hasInput = false;
        for (int i = 0; i < template.length; i++) {
            ItemStack stack = template[i];
            if (stack == null) continue;
            int x = i % 3;
            int y = i / 3;
            if (x >= width || y >= width || stack.stackSize <= 0 || stack.stackSize > StockMoves.limit(stack)) return 0;
            pattern[x + width * y] = stack;
            hasInput = true;
        }
        if (!hasInput) return 0;
        if (fill) {
            Assembly best = null;
            int low = 1;
            int high = quantity;
            while (low <= high) {
                int count = (low + high) / 2;
                Assembly plan = assemble(player, stock, pattern, expected, count, true);
                if (plan == null) plan = assemble(player, stock, pattern, expected, count, false);
                if (plan == null) high = count - 1;
                else {
                    best = plan;
                    low = count + 1;
                }
            }
            if (best == null || !installGrid(best)) return 0;
            best.commit(player, stock);
            return low - 1;
        }

        int done = 0;
        while (done < quantity) {
            Assembly plan = assemble(player, stock, pattern, expected, 1, true);
            if (!readyToCraft(player, plan)) {
                plan = assemble(player, stock, pattern, expected, 1, false);
                if (!readyToCraft(player, plan)) break;
            }
            plan.commit(player, stock);
            takeResult(player);
            done++;
        }
        if (done > 0) clearRemainders(player);
        return done;
    }

    private boolean readyToCraft(EntityPlayer player, Assembly plan) {
        return plan != null && result.canTakeStack(player)
                && StockMoves.playerRoom(plan.bag, plan.output, player.inventory.getInventoryStackLimit())
                >= plan.output.stackSize && installGrid(plan);
    }

    private Assembly assemble(EntityPlayer player, PreparationStock stock, ItemStack[] pattern, ItemStack expected,
            int count, boolean stagingFirst) {
        Assembly plan = new Assembly(player, stock);
        ItemStack[] remainingGrid = plan.before.clone();
        for (int i = 0; i < pattern.length; i++) {
            ItemStack want = pattern[i];
            if (want == null) continue;
            int amount = want.stackSize * count;
            if (amount > StockMoves.limit(want)) return null;
            ItemStack selected = stagingFirst
                    ? StockMoves.reserveIngredient(want, amount, remainingGrid, plan.staged, plan.bag, plan.chest)
                    : StockMoves.reserveIngredient(want, amount, remainingGrid, plan.bag, plan.chest, plan.staged);
            if (selected == null || selected.stackSize != amount) return null;
            plan.grid[i] = selected;
        }
        for (ItemStack old : remainingGrid) {
            if (old != null && !StockMoves.storeInPlayer(plan.bag, old, player.inventory.getInventoryStackLimit())) {
                return null;
            }
        }
        InventoryCrafting preview = new InventoryCrafting(PREVIEW, width, width);
        for (int i = 0; i < plan.grid.length; i++) {
            preview.setInventorySlotContents(i, ItemStack.copyItemStack(plan.grid[i]));
        }
        plan.output = CraftingManager.getInstance().findMatchingRecipe(preview, player.worldObj);
        return PreparationContainer.matches(expected, plan.output) ? plan : null;
    }

    private boolean installGrid(Assembly plan) {
        updateGrid(plan.grid);
        if (ItemStack.areItemStacksEqual(plan.output, result.getStack())) return true;
        updateGrid(plan.before);
        return false;
    }

    private void updateGrid(ItemStack[] contents) {
        for (int i = 0; i < contents.length; i++) {
            if (!ItemStack.areItemStacksEqual(matrix.getStackInSlot(i), contents[i])) {
                matrix.setInventorySlotContents(i, contents[i]);
            }
        }
        container.onCraftMatrixChanged(matrix);
    }

    private void takeResult(EntityPlayer player) {
        ItemStack output = result.decrStackSize(result.getStack().stackSize);
        // Reserve the output's room before the slot returns buckets or tools to the bag.
        ItemStack[] bag = player.inventory.mainInventory;
        if (output.stackSize == 1 && output.getMaxStackSize() == 1) {
            int index = 0;
            while (bag[index] != null) index++;
            bag[index] = output;
        } else {
            StockMoves.storeInPlayer(bag, output, player.inventory.getInventoryStackLimit());
        }
        player.inventory.markDirty();
        result.onPickupFromSlot(player, output);
    }

    private void clearRemainders(EntityPlayer player) {
        for (int i = 0; i < matrix.getSizeInventory(); i++) {
            ItemStack stack = matrix.getStackInSlot(i);
            if (stack != null && StockMoves.playerRoom(player.inventory, stack) >= stack.stackSize) {
                matrix.setInventorySlotContents(i, null);
                StockMoves.putInPlayer(player.inventory, stack);
            }
        }
        container.onCraftMatrixChanged(matrix);
    }

    private final class Assembly {
        final ItemStack[] bag;
        final ItemStack[] staged;
        final ItemStack[] before = new ItemStack[width * width];
        final ItemStack[] grid = new ItemStack[before.length];
        final List<Slot> chestSlots = new ArrayList<>();
        final ItemStack[] chest;
        ItemStack output;

        Assembly(EntityPlayer player, PreparationStock stock) {
            bag = Arrays.copyOf(player.inventory.mainInventory,
                    Math.min(StockMoves.PLAYER_STORAGE_SLOTS, player.inventory.mainInventory.length));
            staged = stock.slots();
            for (int i = 0; i < before.length; i++) before[i] = matrix.getStackInSlot(i);
            if (station) {
                for (Object entry : container.inventorySlots) {
                    Slot slot = (Slot) entry;
                    if (isChestSlot(slot) && slot.getHasStack() && slot.canTakeStack(player)) chestSlots.add(slot);
                }
            }
            chest = new ItemStack[chestSlots.size()];
            for (int i = 0; i < chest.length; i++) chest[i] = chestSlots.get(i).getStack();
        }

        void commit(EntityPlayer player, PreparationStock stock) {
            System.arraycopy(bag, 0, player.inventory.mainInventory, 0, bag.length);
            player.inventory.markDirty();
            for (int i = 0; i < staged.length; i++) {
                if (staged[i] != stock.items.getStackInSlot(i)) stock.items.setInventorySlotContents(i, staged[i]);
            }
            for (int i = 0; i < chest.length; i++) {
                Slot slot = chestSlots.get(i);
                ItemStack original = slot.getStack();
                int remaining = chest[i] == null ? 0 : chest[i].stackSize;
                int count = original.stackSize - remaining;
                if (count > 0) slot.onPickupFromSlot(player, slot.decrStackSize(count));
            }
        }
    }
}
