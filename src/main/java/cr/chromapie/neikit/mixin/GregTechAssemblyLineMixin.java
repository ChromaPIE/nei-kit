package cr.chromapie.neikit.mixin;

import java.util.List;

import cr.chromapie.neikit.GregTechStructure;
import gregtech.common.tileentities.machines.multi.MTEAssemblyLine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = MTEAssemblyLine.class, remap = false)
abstract class GregTechAssemblyLineMixin {
    @Unique private int neikit$pieceCheckpoint;

    @Inject(method = "checkMachine(ZLjava/util/List;)I", at = @At("HEAD"))
    private void neikit$startDirection(boolean leftToRight, List<?> errors, CallbackInfoReturnable<Integer> ci) {
        neikit$pieceCheckpoint = GregTechStructure.checkpoint((MTEAssemblyLine) (Object) this);
    }

    @Inject(method = "checkMachine(ZLjava/util/List;)I", at = @At("RETURN"))
    private void neikit$finishDirection(boolean leftToRight, List<?> errors, CallbackInfoReturnable<Integer> ci) {
        if (!errors.isEmpty()) {
            GregTechStructure.discardPieces((MTEAssemblyLine) (Object) this, neikit$pieceCheckpoint);
        }
    }
}
