package cr.chromapie.neikit.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import codechicken.nei.bookmark.BookmarkGrid;
import cr.chromapie.neikit.CraftableMaterialPull;
import cr.chromapie.neikit.preparation.PreparationClient;

@Mixin(value = BookmarkGrid.class, remap = false)
abstract class PreparationGridMixin {
    @Inject(method = "onItemsChanged", at = @At("TAIL"))
    private void neikit$updatePreparationReadiness(CallbackInfo ci) {
        CraftableMaterialPull.treeChanged((BookmarkGrid) (Object) this);
        PreparationClient.treeChanged();
    }
}
