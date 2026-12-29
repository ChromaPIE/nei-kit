package cr.chromapie.neikit.preparation;

import java.util.Collections;
import java.util.List;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.inventory.IInventory;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.IRecipe;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fluids.FluidStack;

import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.Loader;

public final class Preparation {
    public static boolean enabled;

    private Preparation() {}

    public static IInventory subscribedItems(EntityPlayer player) {
        PreparationStock stock = PreparationStock.of(player);
        return stock != null && stock.subscribed() && stock.used() > 0 ? stock.items : null;
    }

    public static List<FluidStack> subscribedFluids(EntityPlayer player) {
        PreparationStock stock = PreparationStock.of(player);
        return stock == null || !stock.subscribed() || !stock.fluidSubscribed() ? Collections.emptyList() : stock.fluids();
    }

    public static boolean consumeFluids(EntityPlayer player, List<FluidStack> before, List<FluidStack> after) {
        PreparationStock stock = PreparationStock.of(player);
        return stock != null && stock.subscribed() && stock.fluidSubscribed() && stock.replaceFluids(before, after);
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
        PreparationFluidNetwork.initialize();
        if (Loader.isModLoaded("appliedenergistics2")) MeRefillNetwork.initialize();
        PreparationUi.FACTORY.init();
        enabled = true;
    }
}
