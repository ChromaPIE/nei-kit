package cr.chromapie.neikit.preparation;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraftforge.fluids.FluidStack;

final class MeDeposit {
    private MeDeposit() {}

    static String move(EntityPlayerMP player, PreparationStock stock, MeConnection connection) {
        AeAccess.Open opening = connection.openForInsert(player);
        if (opening.access == null) {
            return "me_permission".equals(opening.failure) ? "me_deposit_denied" : opening.failure;
        }
        AeAccess access = opening.access;
        boolean moved = false;
        boolean remaining = false;
        for (int slot = 0; slot < PreparationStock.SIZE; slot++) {
            ItemStack item = stock.items.getStackInSlot(slot);
            if (item == null || item.stackSize <= 0) continue;
            int amount = item.stackSize;
            int accepted = access.put(item, amount);
            if (accepted > 0) stock.items.decrStackSize(slot, accepted);
            moved |= accepted > 0;
            remaining |= accepted < amount;
        }
        for (FluidStack fluid : stock.fluids()) {
            int accepted = access.put(fluid, fluid.amount);
            if (accepted > 0) stock.changeFluid(fluid, -accepted);
            moved |= accepted > 0;
            remaining |= accepted < fluid.amount;
        }
        if (moved) return remaining ? "me_deposit_partial" : "me_deposit_done";
        return remaining ? "me_deposit_none" : "me_deposit_empty";
    }
}
