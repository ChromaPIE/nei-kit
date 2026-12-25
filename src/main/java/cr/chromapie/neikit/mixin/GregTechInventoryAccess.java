package cr.chromapie.neikit.mixin;

import gregtech.api.metatileentity.MetaTileEntity;
import gregtech.common.gui.modularui.util.MTEItemStackHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = MTEItemStackHandler.class, remap = false)
public interface GregTechInventoryAccess {
    @Accessor("mte")
    MetaTileEntity neikit$machine();
}
