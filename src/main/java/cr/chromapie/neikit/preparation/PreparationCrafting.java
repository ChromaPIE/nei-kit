package cr.chromapie.neikit.preparation;

import java.util.List;
import java.util.stream.Collectors;

import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;

import com.cleanroommc.modularui.widgets.slot.ModularSlot;

import codechicken.nei.NEIClientUtils;
import codechicken.nei.PositionedStack;
import codechicken.nei.api.IOverlayHandler;
import codechicken.nei.recipe.DefaultOverlayHandler;
import codechicken.nei.recipe.GuiOverlayButton.ItemOverlayState;
import codechicken.nei.recipe.IRecipeHandler;

final class PreparationCrafting extends DefaultOverlayHandler {
    private final PreparationWorkbench workbench;
    private final IOverlayHandler original;

    PreparationCrafting() {
        this(null, null);
    }

    PreparationCrafting(PreparationWorkbench workbench, IOverlayHandler original) {
        this.workbench = workbench;
        this.original = original;
    }

    @Override
    public boolean requireShiftForOverlayRecipe() {
        return original != null && original.requireShiftForOverlayRecipe();
    }

    @Override
    public boolean canFillCraftingGrid(GuiContainer gui, IRecipeHandler handler, int index) {
        PositionedStack result = handler.getResultStack(index);
        return result != null && result.item != null && gridSlots(handler.getIngredientStacks(index)) != null;
    }

    @Override
    public boolean canCraft(GuiContainer gui, IRecipeHandler handler, int index) {
        return gui.mc.thePlayer.inventory.getItemStack() == null && canFillCraftingGrid(gui, handler, index)
                && presenceOverlay(gui, handler, index).stream().allMatch(ItemOverlayState::isPresent);
    }

    @Override
    public List<ItemOverlayState> presenceOverlay(GuiContainer gui, IRecipeHandler handler, int index) {
        return NEIClientUtils.presenceOverlay(handler.getIngredientStacks(index),
                getSourceSlots(gui).stream().filter(slot -> slot.getHasStack() && canMoveFrom(slot, gui))
                        .map(slot -> slot.getStack().copy()).collect(Collectors.toList()));
    }

    @Override
    public int transferRecipe(GuiContainer gui, IRecipeHandler handler, int index, int multiplier) {
        int count = multiplier == 0 ? 64 : Math.min(64, multiplier);
        ItemStack[] layout = layout(gui, handler, index, count);
        PositionedStack result = handler.getResultStack(index);
        if (layout == null || result == null || result.item == null) return 0;
        return PreparationClient.fill(gui, layout, result.item.copy(), count) ? count : 0;
    }

    @Override
    public boolean craft(GuiContainer gui, IRecipeHandler handler, int index, int multiplier) {
        ItemStack[] layout = layout(gui, handler, index, 1);
        PositionedStack result = handler.getResultStack(index);
        return layout != null && result != null && result.item != null
                && PreparationClient.craft(gui, layout, result.item.copy(), Math.min(64, multiplier));
    }

    @Override
    public boolean canMoveFrom(Slot slot, GuiContainer gui) {
        if (workbench != null) return slot instanceof StockSlot || workbench.isSource(slot, gui.mc.thePlayer);
        PreparationContainer container = (PreparationContainer) gui.inventorySlots;
        return slot.inventory == container.stock.items || slot.isSlotInInventory(container.matrix, slot.getSlotIndex())
                || slot.isSlotInInventory(gui.mc.thePlayer.inventory, slot.getSlotIndex())
                || slot instanceof ModularSlot && ModularSlot.isPlayerSlot((ModularSlot) slot);
    }

    @Override
    protected List<Slot> getSourceSlots(GuiContainer gui) {
        List<Slot> slots = super.getSourceSlots(gui);
        if (workbench != null) {
            for (ItemStack stack : PreparationClient.stock().items()) slots.add(new StockSlot(stack));
            return slots;
        }
        PreparationContainer container = (PreparationContainer) gui.inventorySlots;
        for (int i = 0; i < PreparationStock.SIZE; i++) {
            if (container.stock.items.getStackInSlot(i) != null) {
                slots.add(new Slot(container.stock.items, i, 0, 0));
            }
        }
        return slots;
    }

    private ItemStack[] layout(GuiContainer gui, IRecipeHandler handler, int index, int batches) {
        List<PositionedStack> ingredients = handler.getIngredientStacks(index);
        int[] slots = gridSlots(ingredients);
        if (slots == null) return null;
        List<DistributedIngred> available = getPermutationIngredients(ingredients);
        findInventoryQuantities(gui, available);
        List<IngredientDistribution> assigned = assignIngredients(ingredients, available);
        ItemStack[] grid = new ItemStack[9];
        for (int i = 0; i < ingredients.size(); i++) {
            IngredientDistribution assignment = assigned.get(i);
            ItemStack selected = assignment.permutation;
            if (selected == null || selected.stackSize <= 0) return null;
            batches = Math.min(batches, assignment.distrib.invAmount / assignment.distrib.distributed);
            batches = Math.min(batches, StockMoves.limit(selected) / selected.stackSize);
            grid[slots[i]] = selected.copy();
        }
        PreparationClient.stock().preferStaged(ingredients, slots, grid, Math.max(1, batches));
        return grid;
    }

    private int[] gridSlots(List<PositionedStack> ingredients) {
        int width = workbench == null ? 3 : workbench.width;
        if (ingredients.isEmpty() || ingredients.size() > width * width) return null;
        int[] slots = new int[ingredients.size()];
        int used = 0;
        for (int i = 0; i < slots.length; i++) {
            PositionedStack position = ingredients.get(i);
            int x = position.relx - 25;
            int y = position.rely - 6;
            if (x < 0 || y < 0 || x >= width * 18 || y >= width * 18 || x % 18 != 0 || y % 18 != 0) return null;
            int slot = x / 18 + y / 18 * 3;
            if ((used & (1 << slot)) != 0) return null;
            used |= 1 << slot;
            slots[i] = slot;
        }
        return slots;
    }

    private static final class StockSlot extends Slot {
        private final ItemStack stack;

        StockSlot(ItemStack stack) {
            super(null, 0, 0, 0);
            this.stack = stack;
        }

        @Override public ItemStack getStack() { return stack; }
    }
}
