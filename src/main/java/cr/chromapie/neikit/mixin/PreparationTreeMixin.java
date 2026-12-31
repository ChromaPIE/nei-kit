package cr.chromapie.neikit.mixin;

import net.minecraft.client.gui.inventory.GuiContainer;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import codechicken.nei.ItemStackAmount;
import codechicken.nei.ItemPanels;
import codechicken.nei.KeyManager;
import codechicken.nei.NEIClientUtils;
import codechicken.nei.bookmark.BookmarkGrid;
import codechicken.nei.bookmark.BookmarkGroup;
import codechicken.nei.bookmark.tree.GuiCraftingTree;
import codechicken.nei.recipe.chain.RecipeChainMath;
import cr.chromapie.neikit.CraftableMaterialPull;
import cr.chromapie.neikit.preparation.HotkeyEvent;
import cr.chromapie.neikit.preparation.PreparationClient;

@Mixin(value = GuiCraftingTree.class, remap = false)
abstract class PreparationTreeMixin {
    @Shadow @Final private BookmarkGrid grid;
    @Shadow @Final private int groupId;
    @Shadow public abstract GuiContainer getFirstScreen();

    @WrapOperation(method = "rebuildTree", at = @At(value = "INVOKE", target =
            "Lcodechicken/nei/ItemStackAmount;of(Lnet/minecraft/client/gui/inventory/GuiContainer;)Lcodechicken/nei/ItemStackAmount;"))
    private ItemStackAmount neikit$includeStockInSnapshot(GuiContainer gui, Operation<ItemStackAmount> original) {
        return PreparationClient.planningInventory(gui, original.call(gui));
    }

    @Inject(method = "onHotkeyPressed", at = @At("HEAD"), cancellable = true)
    private void neikit$pullFromStorage(CallbackInfoReturnable<Boolean> ci) {
        String binding = "bookmark.pull_items";
        if (!HotkeyEvent.matches(binding) || !KeyManager.isKeyDown(binding)
                || ItemPanels.bookmarkPanel.getHoveredGroupId(true) != -1) return;
        GuiContainer source = getFirstScreen();
        BookmarkGroup group = grid.getGroup(groupId);
        if (group == null || group.crafting == null) return;
        if (NEIClientUtils.controlKey() && !NEIClientUtils.shiftKey() && !NEIClientUtils.altKey()
                && CraftableMaterialPull.supports(source)) {
            CraftableMaterialPull.pull(grid, groupId, source);
            ci.setReturnValue(true);
        } else if (PreparationClient.canPull(source)) {
            RecipeChainMath math = grid.createRecipeChainMath(groupId);
            CraftableMaterialPull.focusNative(grid, groupId, source, math);
            ci.setReturnValue(ItemPanels.bookmarkPanel.pullBookmarkItems(math, NEIClientUtils.shiftKey()));
        }
    }
}
