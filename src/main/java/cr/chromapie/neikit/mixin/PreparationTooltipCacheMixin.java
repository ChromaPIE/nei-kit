package cr.chromapie.neikit.mixin;

import net.minecraft.client.gui.inventory.GuiContainer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import codechicken.nei.CompositeTooltipLineHandler;
import codechicken.nei.NEIClientUtils;
import codechicken.nei.recipe.RecipeItemsTooltipLineHandler;
import codechicken.nei.recipe.chain.RecipeChainTooltipLineHandler;
import cr.chromapie.neikit.preparation.PreparationClient;

@Mixin(value = CompositeTooltipLineHandler.class, remap = false)
abstract class PreparationTooltipCacheMixin {
    @Shadow protected boolean created;
    @Unique private long neikit$stockVersion;
    @Unique private int neikit$window;

    @Inject(method = "ensureCreated", at = @At("HEAD"))
    private void neikit$refreshStock(CallbackInfo ci) {
        Object tooltip = this;
        if (!(tooltip instanceof RecipeChainTooltipLineHandler || tooltip instanceof RecipeItemsTooltipLineHandler)) return;
        long version = PreparationClient.stockVersion();
        GuiContainer gui = PreparationClient.inventoryScreen(NEIClientUtils.getGuiContainer());
        int window = gui == null || gui.inventorySlots == null ? -1 : gui.inventorySlots.windowId;
        if (neikit$stockVersion != version || neikit$window != window) {
            neikit$stockVersion = version;
            neikit$window = window;
            created = false;
        }
    }
}
