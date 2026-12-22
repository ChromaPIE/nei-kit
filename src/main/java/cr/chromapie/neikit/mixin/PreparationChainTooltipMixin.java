package cr.chromapie.neikit.mixin;

import net.minecraft.client.gui.inventory.GuiContainer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import codechicken.nei.ItemStackAmount;
import codechicken.nei.recipe.chain.RecipeChainTooltipLineHandler;
import cr.chromapie.neikit.preparation.PreparationClient;

@Mixin(value = RecipeChainTooltipLineHandler.class, remap = false)
abstract class PreparationChainTooltipMixin {
    @ModifyExpressionValue(method = "createLines", at = @At(value = "INVOKE", target =
            "Lcodechicken/nei/NEIClientUtils;getGuiContainer()Lnet/minecraft/client/gui/inventory/GuiContainer;"))
    private GuiContainer neikit$underlyingInventory(GuiContainer gui) {
        return PreparationClient.inventoryScreen(gui);
    }

    @WrapOperation(method = "createLines", at = @At(value = "INVOKE", target =
            "Lcodechicken/nei/ItemStackAmount;of(Lnet/minecraft/client/gui/inventory/GuiContainer;)Lcodechicken/nei/ItemStackAmount;"))
    private ItemStackAmount neikit$chainInventory(GuiContainer gui, Operation<ItemStackAmount> original) {
        return PreparationClient.planningInventory(gui, original.call(gui));
    }
}
