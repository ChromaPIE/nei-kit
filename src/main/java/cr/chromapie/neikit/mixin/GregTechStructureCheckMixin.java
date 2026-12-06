package cr.chromapie.neikit.mixin;

import cr.chromapie.neikit.GregTechStructure;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.metatileentity.implementations.MTEMultiBlockBase;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = MTEMultiBlockBase.class, remap = false)
abstract class GregTechStructureCheckMixin {
    @Inject(method = "checkStructure", at = @At(value = "INVOKE",
            target = "Lgregtech/api/metatileentity/implementations/MTEMultiBlockBase;clearHatches()V"))
    private void neikit$startStructureCheck(boolean force, IGregTechTileEntity tile, CallbackInfoReturnable<Boolean> ci) {
        GregTechStructure.begin((MTEMultiBlockBase) (Object) this);
    }

    @Inject(method = "checkStructure", at = @At("RETURN"))
    private void neikit$finishStructureCheck(boolean force, IGregTechTileEntity tile, CallbackInfoReturnable<Boolean> ci) {
        GregTechStructure.end((MTEMultiBlockBase) (Object) this, ci.getReturnValueZ());
    }
}
