package cr.chromapie.neikit.preparation;

import java.util.List;
import java.util.stream.Collectors;

import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;

import com.cleanroommc.modularui.widgets.slot.ModularSlot;

import codechicken.nei.NEIClientUtils;
import codechicken.nei.PositionedStack;
import codechicken.nei.recipe.DefaultOverlayHandler;
import codechicken.nei.recipe.GuiOverlayButton.ItemOverlayState;
import codechicken.nei.recipe.IRecipeHandler;

final class PreparationCrafting extends DefaultOverlayHandler {
    @Override
    public boolean canCraft(GuiContainer gui, IRecipeHandler handler, int index) {
        return handler.getResultStack(index) != null && gui.mc.thePlayer.inventory.getItemStack() == null
                && layout(gui, handler, index) != null;
    }

    @Override
    public List<ItemOverlayState> presenceOverlay(GuiContainer gui, IRecipeHandler handler, int index) {
        return NEIClientUtils.presenceOverlay(handler.getIngredientStacks(index),
                getSourceSlots(gui).stream().filter(slot -> canMoveFrom(slot, gui) && slot.getHasStack())
                        .map(slot -> slot.getStack().copy()).collect(Collectors.toList()));
    }

    @Override
    public int transferRecipe(GuiContainer gui, IRecipeHandler handler, int index, int multiplier) {
        ItemStack[] layout = layout(gui, handler, index);
        PositionedStack result = handler.getResultStack(index);
        if (layout == null || result == null || result.item == null) return 0;
        int count = multiplier == 0 ? 64 : Math.min(64, multiplier);
        return PreparationClient.fill(gui, layout, result.item.copy(), count) ? count : 0;
    }

    @Override
    public boolean craft(GuiContainer gui, IRecipeHandler handler, int index, int multiplier) {
        ItemStack[] layout = layout(gui, handler, index);
        PositionedStack result = handler.getResultStack(index);
        return layout != null && result != null && result.item != null
                && PreparationClient.craft(gui, layout, result.item.copy(), Math.min(64, multiplier));
    }

    @Override
    public boolean canMoveFrom(Slot slot, GuiContainer gui) {
        PreparationContainer container = (PreparationContainer) gui.inventorySlots;
        return container.stagedSlot(slot) != null || slot instanceof ModularSlot
                && (ModularSlot.isPlayerSlot((ModularSlot) slot)
                        || slot.isSlotInInventory(container.matrix, slot.getSlotIndex()));
    }

    private ItemStack[] layout(GuiContainer gui, IRecipeHandler handler, int index) {
        List<PositionedStack> ingredients = handler.getIngredientStacks(index);
        if (ingredients.isEmpty() || ingredients.size() > 9) return null;
        List<DistributedIngred> available = getPermutationIngredients(ingredients);
        findInventoryQuantities(gui, available);
        List<IngredientDistribution> assigned = assignIngredients(ingredients, available);
        ItemStack[] grid = new ItemStack[9];
        for (int i = 0; i < ingredients.size(); i++) {
            PositionedStack position = ingredients.get(i);
            int x = position.relx - 25;
            int y = position.rely - 6;
            if (x < 0 || y < 0 || x > 36 || y > 36 || x % 18 != 0 || y % 18 != 0) return null;
            int slot = x / 18 + y / 18 * 3;
            ItemStack selected = assigned.get(i).permutation;
            if (grid[slot] != null || selected.stackSize <= 0) return null;
            grid[slot] = selected.copy();
        }
        return grid;
    }
}
