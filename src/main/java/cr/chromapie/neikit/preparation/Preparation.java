package cr.chromapie.neikit.preparation;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.inventory.IInventory;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.IRecipe;
import net.minecraftforge.common.MinecraftForge;

import cpw.mods.fml.common.FMLCommonHandler;

public final class Preparation {
    public static boolean enabled;

    private Preparation() {}

    public static IInventory subscribedItems(EntityPlayer player) {
        PreparationStock stock = PreparationStock.of(player);
        return stock != null && stock.subscribed() && stock.used() > 0 ? stock.items : null;
    }

    public static ItemStack takeIngredient(EntityPlayer player, ItemStack current, InventoryCrafting grid, int slot,
            ItemStack template, IRecipe recipe, ItemStack output) {
        PreparationStock stock = PreparationStock.of(player);
        if (stock == null || !stock.subscribed() || template == null || !StockMoves.needsRefill(current)) return null;
        return stock.takeIngredient(grid, slot, template, recipe, output, player.worldObj);
    }

    public static void initialize() {
        PreparationStock.Events events = new PreparationStock.Events();
        MinecraftForge.EVENT_BUS.register(events);
        FMLCommonHandler.instance().bus().register(events);
        PreparationNetwork.initialize();
        PreparationUi.FACTORY.init();
        enabled = true;
    }
}
