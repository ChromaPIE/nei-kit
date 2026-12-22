package cr.chromapie.neikit.mixin;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.inventory.IInventory;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import appeng.api.config.Actionable;
import appeng.api.networking.energy.IEnergySource;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.networking.security.PlayerSource;
import appeng.api.storage.IMEMonitor;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IItemList;
import appeng.helpers.IContainerCraftingPacket;
import appeng.util.Platform;
import appeng.util.prioitylist.IPartitionList;
import cr.chromapie.neikit.preparation.Preparation;

@Mixin(value = Platform.class, remap = false)
abstract class TerminalExtractionMixin {
    // AE2 and AE2Things both use this overload for initial placement and terminal refills.
    @Inject(method = "extractItemsByRecipe(Lappeng/api/networking/energy/IEnergySource;"
            + "Lappeng/api/networking/security/BaseActionSource;Lappeng/api/storage/IMEMonitor;"
            + "Lnet/minecraft/world/World;Lnet/minecraft/item/crafting/IRecipe;Lnet/minecraft/item/ItemStack;"
            + "Lnet/minecraft/inventory/InventoryCrafting;Lnet/minecraft/item/ItemStack;I"
            + "Lappeng/api/storage/data/IItemList;Lappeng/api/config/Actionable;"
            + "Lappeng/util/prioitylist/IPartitionList;I)Lnet/minecraft/item/ItemStack;",
            at = @At("HEAD"), cancellable = true)
    private static void neikit$useStagedIngredient(IEnergySource energy, BaseActionSource source,
            IMEMonitor<IAEItemStack> monitor, World world, IRecipe recipe, ItemStack output,
            InventoryCrafting grid, ItemStack template, int slot, IItemList<IAEItemStack> items,
            Actionable mode, IPartitionList<IAEItemStack> filter, int count, CallbackInfoReturnable<ItemStack> ci) {
        if (mode != Actionable.MODULATE || count != 1 || !(source instanceof PlayerSource) || world.isRemote) return;
        EntityPlayer player = ((PlayerSource) source).player;
        if (!(player.openContainer instanceof IContainerCraftingPacket)) return;
        IContainerCraftingPacket terminal = (IContainerCraftingPacket) player.openContainer;
        if (!terminal.useRealItems() || terminal.getActionSource() != source) return;
        IInventory matrix = terminal.getInventoryByName("crafting");
        if (matrix == null || slot < 0 || slot >= matrix.getSizeInventory()) return;
        ItemStack staged = Preparation.takeIngredient(player, matrix.getStackInSlot(slot), grid, slot, template,
                recipe, output);
        if (staged != null) ci.setReturnValue(staged);
    }
}
