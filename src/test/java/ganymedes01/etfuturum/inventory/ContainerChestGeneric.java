package ganymedes01.etfuturum.inventory;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.inventory.Container;

// Test fixture for the optional Et Futurum container identified by its runtime class name.
public final class ContainerChestGeneric extends Container {
    @Override
    public boolean canInteractWith(EntityPlayer player) {
        return true;
    }
}
