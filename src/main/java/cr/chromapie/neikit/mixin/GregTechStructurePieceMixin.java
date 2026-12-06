package cr.chromapie.neikit.mixin;

import java.util.List;

import cr.chromapie.neikit.GregTechStructure;
import gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = MTEEnhancedMultiBlockBase.class, remap = false)
abstract class GregTechStructurePieceMixin {
    @Inject(method = "checkPiece(Ljava/lang/String;III)Z", at = @At("RETURN"))
    private void neikit$legacyPiece(String piece, int a, int b, int c, CallbackInfoReturnable<Boolean> ci) {
        if (ci.getReturnValueZ()) {
            GregTechStructure.piece((MTEEnhancedMultiBlockBase<?>) (Object) this, piece, a, b, c);
        }
    }

    @Inject(method = "checkPiece(Ljava/lang/String;IIILjava/util/List;)Z", at = @At("RETURN"))
    private void neikit$checkedPiece(String piece, int a, int b, int c, List<?> errors, CallbackInfoReturnable<Boolean> ci) {
        if (ci.getReturnValueZ()) {
            GregTechStructure.piece((MTEEnhancedMultiBlockBase<?>) (Object) this, piece, a, b, c);
        }
    }
}
