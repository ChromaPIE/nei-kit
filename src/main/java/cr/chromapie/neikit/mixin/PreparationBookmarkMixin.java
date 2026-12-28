package cr.chromapie.neikit.mixin;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.item.ItemStack;
import net.minecraftforge.fluids.FluidStack;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.callback.LocalCapture;

import codechicken.lib.vec.Rectangle4i;
import codechicken.nei.BookmarkPanel;
import codechicken.nei.ItemStackAmount;
import codechicken.nei.api.IBookmarkContainerHandler;
import codechicken.nei.recipe.chain.RecipeChainMath;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import cr.chromapie.neikit.MachineRecipePanel;
import cr.chromapie.neikit.TerminalFluidPull;
import cr.chromapie.neikit.preparation.PreparationClient;

@Mixin(value = BookmarkPanel.class, remap = false)
abstract class PreparationBookmarkMixin {
    @Shadow public abstract void clearTooltips();

    @Inject(method = "calculateBounds", at = @At("RETURN"), cancellable = true)
    private void neikit$reservePreview(GuiContainer gui, CallbackInfoReturnable<Rectangle4i> ci) {
        ci.setReturnValue(MachineRecipePanel.reserveSpace(gui, ci.getReturnValue()));
    }

    @WrapOperation(method = "pullBookmarkItems(Lcodechicken/nei/recipe/chain/RecipeChainMath;Z)Z", at = @At(
            value = "INVOKE", target = "Lcodechicken/nei/NEIClientUtils;getGuiContainer()Lnet/minecraft/client/gui/inventory/GuiContainer;"))
    private GuiContainer neikit$useStorageScreen(Operation<GuiContainer> original) {
        return PreparationClient.sourceGui(original.call());
    }

    @WrapOperation(method = "pullBookmarkItems(Lcodechicken/nei/recipe/chain/RecipeChainMath;Z)Z", at = @At(
            value = "INVOKE", target = "Lcodechicken/nei/ItemStackAmount;of(Ljava/lang/Iterable;)Lcodechicken/nei/ItemStackAmount;",
            ordinal = 0))
    private ItemStackAmount neikit$includePreparationStock(Iterable<ItemStack> slots, Operation<ItemStackAmount> original) {
        ItemStackAmount available = original.call(slots);
        PreparationClient.addStock(available);
        return available;
    }

    @WrapOperation(method = "pullBookmarkItems(Lcodechicken/nei/recipe/chain/RecipeChainMath;Z)Z", at = @At(value = "INVOKE",
            target = "Lcodechicken/nei/api/IBookmarkContainerHandler;getStorageStacks(Lnet/minecraft/client/gui/inventory/GuiContainer;)Ljava/util/List;"))
    private List<ItemStack> neikit$physicalStorage(IBookmarkContainerHandler handler, GuiContainer gui,
            Operation<List<ItemStack>> original, @Local(argsOnly = true) RecipeChainMath math,
            @Share("fluids") LocalRef<List<FluidStack>> fluids) {
        List<ItemStack> items = original.call(handler, gui);
        if (math.recipeIngredients.stream().noneMatch(input -> TerminalFluidPull.isIcon(input.itemStack))
                || !TerminalFluidPull.supported(gui)) return items;
        fluids.set(new ArrayList<>());
        List<ItemStack> physical = new ArrayList<>(items);
        physical.removeIf(TerminalFluidPull::isIcon);
        return physical;
    }

    @WrapOperation(method = "pullBookmarkItems(Lcodechicken/nei/recipe/chain/RecipeChainMath;Z)Z", at = @At(value = "INVOKE",
            target = "Lcodechicken/nei/recipe/chain/RecipeChainMath;refresh()Lcodechicken/nei/recipe/chain/RecipeChainMath;"))
    private RecipeChainMath neikit$includeNativeFluids(RecipeChainMath math, Operation<RecipeChainMath> original,
            @Local GuiContainer gui, @Local(argsOnly = true) boolean shift, @Share("fluids") LocalRef<List<FluidStack>> fluids) {
        return fluids.get() == null ? original.call(math)
                : TerminalFluidPull.refresh(gui, math, shift, fluids.get(), value -> original.call(value));
    }

    @Inject(method = "pullBookmarkItems(Lcodechicken/nei/recipe/chain/RecipeChainMath;Z)Z", at = @At(value = "INVOKE",
            target = "Lcodechicken/nei/ItemStackAmount;isEmpty()Z"), cancellable = true, locals = LocalCapture.CAPTURE_FAILHARD)
    private void neikit$routePull(RecipeChainMath math, boolean shift, CallbackInfoReturnable<Boolean> ci,
            GuiContainer gui, IBookmarkContainerHandler handler, ItemStackAmount requested, InventoryPlayer player,
            ItemStackAmount inventory, @Share("fluids") LocalRef<List<FluidStack>> nativeFluids) {
        List<FluidStack> fluids = nativeFluids.get();
        if (fluids == null && math.outputRecipes.isEmpty() && TerminalFluidPull.supported(gui)) {
            fluids = TerminalFluidPull.group(gui, math.initialItems, shift);
            for (ItemStack item : requested.values()) if (TerminalFluidPull.isIcon(item)) requested.remove(item);
        }
        if (fluids == null) fluids = Collections.emptyList();
        boolean sentItems = !requested.isEmpty() && PreparationClient.pull(gui, requested);
        boolean sentFluids = !fluids.isEmpty() && PreparationClient.pullFluids(gui, fluids);
        if (sentItems || sentFluids) {
            clearTooltips();
            ci.setReturnValue(true);
        }
    }
}
