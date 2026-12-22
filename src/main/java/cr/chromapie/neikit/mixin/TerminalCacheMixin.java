package cr.chromapie.neikit.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import codechicken.nei.ItemStackAmount;
import cr.chromapie.neikit.preparation.PreparationClient;

@Pseudo
@Mixin(targets = "com.asdflj.ae2thing.nei.terminal.TerminalStockCache", remap = false)
abstract class TerminalCacheMixin {
    @Shadow private static long cachedAt;
    @Unique private static long neikit$stockVersion;

    // A move from ME to preparation can finish inside the terminal's 250 ms cache window.
    @Inject(method = "get", at = @At("HEAD"))
    private static void neikit$refreshAfterMove(CallbackInfoReturnable<ItemStackAmount> ci) {
        long version = PreparationClient.stockVersion();
        if (version != neikit$stockVersion) {
            neikit$stockVersion = version;
            cachedAt = 0;
        }
    }
}
