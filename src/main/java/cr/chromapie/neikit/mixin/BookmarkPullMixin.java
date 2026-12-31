package cr.chromapie.neikit.mixin;

import java.util.LinkedHashMap;
import java.util.Map;

import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.client.resources.I18n;
import net.minecraft.item.ItemStack;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import cr.chromapie.neikit.preparation.HotkeyEvent;
import cr.chromapie.neikit.preparation.Preparation;
import cr.chromapie.neikit.preparation.PreparationClient;
import codechicken.nei.BookmarkPanel;
import codechicken.nei.ItemPanels;
import codechicken.nei.KeyManager;
import codechicken.nei.NEIClientUtils;
import codechicken.nei.api.ShortcutInputHandler;
import codechicken.nei.bookmark.BookmarkGrid;
import codechicken.nei.bookmark.BookmarkGroup;
import cr.chromapie.neikit.CraftableMaterialPull;
import cr.chromapie.neikit.TerminalFluidPull;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = ShortcutInputHandler.class, remap = false)
abstract class BookmarkPullMixin {
    @ModifyExpressionValue(method = "autocraftingIgnoreInventory", at = @At(value = "INVOKE", target =
            "Lcodechicken/nei/NEIClientUtils;getGuiContainer()Lnet/minecraft/client/gui/inventory/GuiContainer;"))
    private static GuiContainer neikit$craftingInventory(GuiContainer gui) {
        return Preparation.enabled ? PreparationClient.inventoryScreen(gui) : gui;
    }

    @WrapOperation(method = "handleKeyEvent", at = @At(value = "INVOKE", target =
            "Lcodechicken/nei/KeyManager;isKeyDown(Ljava/lang/String;)Z"))
    private static boolean neikit$singleShortcutEvent(String binding, Operation<Boolean> original) {
        if (("bookmark.pull_items".equals(binding) || "gui.craft_items".equals(binding)
                && Preparation.enabled && PreparationClient.isPreparationScreen(NEIClientUtils.getGuiContainer()))
                && !HotkeyEvent.matches(binding)) return false;
        return original.call(binding);
    }

    @WrapOperation(method = "handleKeyEvent", at = @At(value = "INVOKE", target =
            "Lcodechicken/nei/BookmarkPanel;pullBookmarkItems(IZ)Z"))
    private static boolean neikit$pullCraftableMaterials(BookmarkPanel panel, int groupId, boolean shift,
            Operation<Boolean> original) {
        BookmarkGrid grid = panel.getGrid();
        BookmarkGroup group = grid.getGroup(groupId);
        if (group != null && group.crafting != null && NEIClientUtils.controlKey() && !shift && !NEIClientUtils.altKey()) {
            GuiContainer gui = NEIClientUtils.getGuiContainer();
            if (Preparation.enabled) gui = PreparationClient.sourceGui(gui);
            if (CraftableMaterialPull.supports(gui)) {
                CraftableMaterialPull.pull(grid, groupId, gui);
                return true;
            }
        }
        return original.call(panel, groupId, shift);
    }

    @Inject(method = "pullRecipeItems", at = @At(value = "INVOKE", target =
            "Lcodechicken/nei/bookmark/BookmarkItem;of(ILnet/minecraft/item/ItemStack;)Lcodechicken/nei/bookmark/BookmarkItem;"),
            cancellable = true)
    private static void neikit$pullFluidIcon(ItemStack stack, boolean shift, CallbackInfoReturnable<Boolean> ci) {
        GuiContainer gui = PreparationClient.sourceGui(NEIClientUtils.getGuiContainer());
        if (TerminalFluidPull.single(gui, stack, shift)) {
            ItemPanels.bookmarkPanel.clearTooltips();
            ci.setReturnValue(true);
        }
    }

    @Inject(method = "handleHotkeys", at = @At("RETURN"), cancellable = true)
    private static void neikit$showCraftablePull(int mouseX, int mouseY, ItemStack stack,
            CallbackInfoReturnable<Map<String, String>> ci) {
        BookmarkPanel panel = ItemPanels.bookmarkPanel;
        int groupId = panel.getHoveredGroupId(true);
        String key = KeyManager.getKeyName("bookmark.pull_items", NEIClientUtils.CTRL_HASH);
        GuiContainer gui = NEIClientUtils.getGuiContainer();
        if (Preparation.enabled) gui = PreparationClient.sourceGui(gui);
        if (groupId != -1 && panel.getGrid().isCraftingMode(groupId) && key != null
                && CraftableMaterialPull.supports(gui)) {
            // NEI caches its own tooltip map across frames.
            Map<String, String> hotkeys = new LinkedHashMap<>(ci.getReturnValue());
            hotkeys.put(key, I18n.format("neikit.bookmark.pull_craftable"));
            ci.setReturnValue(hotkeys);
        }
    }
}
