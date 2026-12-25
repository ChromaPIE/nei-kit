package cr.chromapie.neikit.mixin;

import java.util.List;

import gregtech.api.metatileentity.implementations.MTEHatch;
import gregtech.common.tileentities.machines.IHatchWatcher;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = MTEHatch.class, remap = false)
public interface GregTechHatchAccess {
    @Accessor("watchers")
    List<IHatchWatcher> neikit$watchers();
}
