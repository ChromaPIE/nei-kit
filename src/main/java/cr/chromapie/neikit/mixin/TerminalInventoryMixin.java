package cr.chromapie.neikit.mixin;

import java.util.List;

import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.item.ItemStack;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;

import codechicken.nei.ItemStackAmount;
import cr.chromapie.neikit.preparation.TerminalStock;

@Mixin(value = ItemStackAmount.class, remap = false)
abstract class TerminalInventoryMixin {
    @ModifyExpressionValue(method = "of(Lnet/minecraft/client/gui/inventory/GuiContainer;)Lcodechicken/nei/ItemStackAmount;",
            at = @At(value = "INVOKE", target = "Lcodechicken/nei/api/IItemsOutsideSlots;getItemsOutsideSlots()Ljava/util/List;"))
    private static List<ItemStack> neikit$terminalItems(List<ItemStack> items, @Local(argsOnly = true) GuiContainer gui) {
        return TerminalStock.outsideSlots(gui, items);
    }
}
