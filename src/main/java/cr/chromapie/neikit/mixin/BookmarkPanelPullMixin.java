package cr.chromapie.neikit.mixin;

import net.minecraft.client.gui.inventory.GuiContainer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import codechicken.nei.BookmarkPanel;
import codechicken.nei.NEIClientUtils;
import codechicken.nei.bookmark.BookmarkGrid;
import codechicken.nei.recipe.chain.RecipeChainMath;
import cr.chromapie.neikit.CraftableMaterialPull;
import cr.chromapie.neikit.preparation.Preparation;
import cr.chromapie.neikit.preparation.PreparationClient;

@Mixin(value = BookmarkPanel.class, remap = false)
abstract class BookmarkPanelPullMixin {
    @WrapOperation(method = "pullBookmarkItems(IZ)Z", at = @At(value = "INVOKE", target =
            "Lcodechicken/nei/bookmark/BookmarkGrid;createRecipeChainMath(I)Lcodechicken/nei/recipe/chain/RecipeChainMath;"))
    private RecipeChainMath neikit$focusPull(BookmarkGrid grid, int groupId, Operation<RecipeChainMath> original) {
        RecipeChainMath math = original.call(grid, groupId);
        GuiContainer gui = NEIClientUtils.getGuiContainer();
        if (Preparation.enabled) gui = PreparationClient.sourceGui(gui);
        CraftableMaterialPull.focusNative(grid, groupId, gui, math);
        return math;
    }
}
