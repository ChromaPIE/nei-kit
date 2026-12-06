package cr.chromapie.neikit.mixin;

import net.minecraft.item.ItemStack;

import gregtech.api.metatileentity.implementations.MTEBasicMachine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(value = MTEBasicMachine.class, remap = false)
public interface GregTechBasicMachineAccess {
    @Invoker("getAllInputs")
    ItemStack[] neikit$getAllInputs();
}
