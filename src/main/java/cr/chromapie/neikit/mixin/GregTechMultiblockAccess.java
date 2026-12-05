package cr.chromapie.neikit.mixin;

import gregtech.api.metatileentity.implementations.MTEMultiBlockBase;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(value = MTEMultiBlockBase.class, remap = false)
public interface GregTechMultiblockAccess {
    @Invoker("canUseControllerSlotForRecipe")
    boolean neikit$canUseControllerSlotForRecipe();
}
