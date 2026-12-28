package cr.chromapie.neikit.mixin;

import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.inventory.Container;

import org.spongepowered.asm.mixin.Mixin;

import codechicken.nei.api.IOverlayHandler;
import codechicken.nei.api.IRecipeOverlayRenderer;
import codechicken.nei.recipe.FurnaceRecipeHandler;
import codechicken.nei.recipe.TemplateRecipeHandler;
import cr.chromapie.neikit.transfer.TransferOverlay;
import gregtech.nei.GTNEIDefaultHandler;

@Mixin(value = { GTNEIDefaultHandler.class, FurnaceRecipeHandler.class }, remap = false)
abstract class GregTechTransferMixin extends TemplateRecipeHandler {
    @Override
    public boolean hasOverlay(GuiContainer gui, Container container, int recipe) {
        return TransferOverlay.forRecipe(gui, this, recipe) != null || super.hasOverlay(gui, container, recipe);
    }

    @Override
    public IOverlayHandler getOverlayHandler(GuiContainer gui, int recipe) {
        TransferOverlay transfer = TransferOverlay.forRecipe(gui, this, recipe);
        return transfer == null ? super.getOverlayHandler(gui, recipe) : transfer;
    }

    @Override
    public IRecipeOverlayRenderer getOverlayRenderer(GuiContainer gui, int recipe) {
        TransferOverlay transfer = TransferOverlay.forRecipe(gui, this, recipe);
        return transfer == null ? super.getOverlayRenderer(gui, recipe) : transfer.ghosts(this, recipe);
    }
}
