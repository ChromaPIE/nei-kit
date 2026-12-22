package cr.chromapie.neikit.mixin;

import java.util.List;

import net.minecraft.client.gui.inventory.GuiContainer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;

import codechicken.nei.recipe.GuiOverlayButton.ItemOverlayState;
import codechicken.nei.recipe.IRecipeHandler;
import cr.chromapie.neikit.preparation.TerminalStock;

@Pseudo
@Mixin(targets = "com.asdflj.ae2thing.nei.terminal.TerminalCraftOverlay", remap = false)
abstract class TerminalOverlayMixin {
    @ModifyReturnValue(method = "presenceOverlay", at = @At("RETURN"))
    private List<ItemOverlayState> neikit$stagedIngredients(List<ItemOverlayState> original, GuiContainer gui,
            IRecipeHandler recipe, int index) {
        if (!TerminalStock.supports(gui)) return original;
        List<ItemOverlayState> matches = TerminalStock.presence(gui, recipe.getIngredientStacks(index));
        // Retain AE2Things' pattern icons when its state agrees with the quantity check.
        for (int i = 0; i < Math.min(original.size(), matches.size()); i++) {
            if (matches.get(i).isPresent() == original.get(i).isPresent()) matches.set(i, original.get(i));
        }
        return matches;
    }

    // Keep the terminal and grid checks, then reserve quantities once across all slots.
    @Inject(method = "canCraft", at = @At(value = "INVOKE", target =
            "Lcom/asdflj/ae2thing/nei/OverlayStacks;listFor(Lnet/minecraft/client/gui/inventory/GuiContainer;)Lappeng/api/storage/data/IItemList;"),
            cancellable = true)
    private void neikit$checkQuantities(GuiContainer gui, IRecipeHandler recipe, int index,
            CallbackInfoReturnable<Boolean> ci) {
        if (!TerminalStock.supports(gui)) return;
        List<ItemOverlayState> matches = TerminalStock.presence(gui, recipe.getIngredientStacks(index));
        ci.setReturnValue(matches.stream().allMatch(ItemOverlayState::isPresent));
    }
}
