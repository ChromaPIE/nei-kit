package cr.chromapie.neikit.mixin;

import net.minecraft.item.ItemStack;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;

import gregtech.api.enums.OrePrefixes;
import gregtech.common.items.MetaGeneratedItem99;

@Mixin(value = MetaGeneratedItem99.class, remap = false)
abstract class GregTechMoltenCellMixin {
    @ModifyReturnValue(method = "getContainerItem(Lnet/minecraft/item/ItemStack;)Lnet/minecraft/item/ItemStack;",
            at = @At("RETURN"))
    private ItemStack neikit$emptyCell(ItemStack stack) {
        if (stack == null || stack != OrePrefixes.cellMolten.mContainerItem) return stack;
        ItemStack cell = stack.copy();
        cell.stackSize = 1;
        return cell;
    }
}
