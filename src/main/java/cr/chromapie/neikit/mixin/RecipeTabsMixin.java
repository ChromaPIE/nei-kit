package cr.chromapie.neikit.mixin;

import java.util.ArrayList;
import java.util.List;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import codechicken.nei.recipe.GuiRecipeTabs;
import codechicken.nei.recipe.IRecipeHandler;
import cr.chromapie.neikit.RecipeTabRules;

@Mixin(value = GuiRecipeTabs.class, priority = 900, remap = false)
public abstract class RecipeTabsMixin {
    @Shadow private List<? extends IRecipeHandler> currenthandlers;
    @Shadow private int recipetype;
    @Shadow private int pageNumber;

    @Shadow public abstract void update(List<? extends IRecipeHandler> handlers, int recipetype);

    @Unique private List<? extends IRecipeHandler> neikit$handlers;
    @Unique private int neikit$selected;
    @Unique private RecipeTabRules neikit$rules;
    @Unique private int[] neikit$sourceIndices;

    @Inject(method = "update", at = @At(value = "INVOKE", target = "Lcodechicken/nei/recipe/GuiRecipeTabs;rebuild()V"),
            order = 2000)
    private void neikit$prepareTabs(List<? extends IRecipeHandler> handlers, int type, CallbackInfo ci) {
        // Keep the unfiltered list so a settings change can restore hidden tabs.
        neikit$handlers = currenthandlers;
        neikit$selected = recipetype;
        neikit$rules = RecipeTabRules.current();
        neikit$sourceIndices = null;
        if (neikit$rules.isEmpty()) return;

        int[] indices = neikit$rules.tabIndices(currenthandlers);
        recipetype = -1;
        List<IRecipeHandler> visible = new ArrayList<>(indices.length);
        for (int index : indices) {
            if (index == neikit$selected) {
                recipetype = visible.size();
            }
            visible.add(currenthandlers.get(index));
        }
        neikit$sourceIndices = indices;
        currenthandlers = visible;
    }

    @Inject(method = { "draw", "handleTooltip" }, at = @At("HEAD"))
    private void neikit$refreshBeforeDraw(CallbackInfo ci) {
        neikit$applyChangedSettings();
    }

    @Inject(method = "mouseClicked", at = @At("HEAD"))
    private void neikit$refreshBeforeInput(CallbackInfoReturnable<Boolean> cir) {
        neikit$applyChangedSettings();
    }

    @Inject(method = "mouseScrolled", at = @At("HEAD"), cancellable = true)
    private void neikit$skipEmptyTabs(CallbackInfoReturnable<Boolean> cir) {
        neikit$applyChangedSettings();
        if (currenthandlers.isEmpty()) cir.setReturnValue(false);
    }

    // A hidden selection uses -1. With one tab per page NEI would start at page -1.
    @Inject(method = "refreshPage", at = @At("HEAD"))
    private void neikit$clampHiddenSelection(CallbackInfo ci) {
        if (pageNumber < 0) pageNumber = 0;
    }

    @Unique
    private void neikit$applyChangedSettings() {
        if (neikit$handlers != null && neikit$rules != RecipeTabRules.current()) {
            update(neikit$handlers, neikit$selected);
        }
    }

    // The constructor stores this index for clicks. NEI draws selection using the visible slot separately.
    @ModifyArg(method = "refreshPage", at = @At(value = "INVOKE", target = "Lcodechicken/nei/recipe/GuiRecipeTabs$1;<init>"
            + "(Lcodechicken/nei/recipe/GuiRecipeTabs;Lcodechicken/nei/recipe/IRecipeHandler;III)V"), index = 4, order = 900)
    private int neikit$clickSourceIndex(int visibleIndex) {
        return neikit$sourceIndices == null ? visibleIndex : neikit$sourceIndices[visibleIndex];
    }

    @ModifyArg(method = "mouseScrolled", at = @At(value = "INVOKE", target = "Lcodechicken/nei/recipe/GuiRecipeTabs;setRecipePage(I)V"),
            index = 0, order = 900)
    private int neikit$scrollSourceIndex(int visibleIndex) {
        if (neikit$sourceIndices == null) {
            return visibleIndex;
        }
        if (recipetype < 0 && visibleIndex < -1) {
            visibleIndex++;
        }
        return neikit$sourceIndices[Math.floorMod(visibleIndex, neikit$sourceIndices.length)];
    }
}
