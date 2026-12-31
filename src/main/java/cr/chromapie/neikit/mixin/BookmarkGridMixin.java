package cr.chromapie.neikit.mixin;

import java.awt.Color;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;

import codechicken.nei.bookmark.BookmarkGrid;
import cr.chromapie.neikit.ClientTracker;
import cr.chromapie.neikit.CraftableMaterialPull;
import cr.chromapie.neikit.CraftingHighlight;
import cr.chromapie.neikit.preparation.Preparation;
import cr.chromapie.neikit.preparation.PreparationClient;

@Mixin(value = BookmarkGrid.class, remap = false)
abstract class BookmarkGridMixin {
    @WrapOperation(method = "drawGroup", at = @At(value = "INVOKE", target =
            "Lcodechicken/nei/NEIClientUtils;drawRect(DDDDLjava/awt/Color;)V"))
    private void neikit$drawChain(double x, double y, double width, double height, Color color, Operation<Void> original,
            @Local(argsOnly = true, ordinal = 0) int groupId) {
        BookmarkGrid grid = (BookmarkGrid) (Object) this;
        if (groupId > 0 && CraftingHighlight.active(grid.getGroup(groupId))) {
            CraftingHighlight.draw(x, y, width, height);
        } else {
            if (color == BookmarkGrid.GROUP_CHAIN_COLOR && ClientTracker.isFocusedTree(grid, groupId)) {
                color = CraftingHighlight.focusColor(color);
            }
            original.call(x, y, width, height, color);
        }
    }

    @Inject(method = "onItemsChanged", at = @At("TAIL"))
    private void neikit$updatePreparationReadiness(CallbackInfo ci) {
        CraftableMaterialPull.treeChanged((BookmarkGrid) (Object) this);
        if (Preparation.enabled) PreparationClient.treeChanged();
    }
}
