package cr.chromapie.neikit.mixin;

import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import codechicken.nei.recipe.GuiRecipe;
import codechicken.nei.recipe.GuiRecipeTabs;
import codechicken.nei.recipe.IRecipeHandler;
import cr.chromapie.neikit.RecipeTabRules;

@Mixin(value = GuiRecipeTabs.class, priority = 900, remap = false)
public abstract class RecipeTabsMixin {
    @Shadow @Final private Rectangle area;
    @Shadow private List<? extends IRecipeHandler> currenthandlers;
    @Shadow private int categoriesPerPage;
    @Shadow private int numHandlers;
    @Shadow private int pageCount;
    @Shadow private int pageNumber;
    @Shadow private int recipetype;

    @Shadow public abstract void update(GuiRecipe<?> gui);
    @Shadow public abstract void refreshPage();
    @Shadow private void updateArrows(int tabHeight) {}

    @Unique private GuiRecipe<?> neikit$screen;
    @Unique private RecipeTabRules neikit$rules;
    @Unique private int[] neikit$sourceIndices;

    @Inject(method = "update", at = @At("HEAD"))
    private void neikit$beginUpdate(GuiRecipe<?> gui, CallbackInfo ci) {
        neikit$sourceIndices = null;
    }

    @Inject(method = "update", at = @At("TAIL"), order = 2000)
    private void neikit$prepareTabs(GuiRecipe<?> gui, CallbackInfo ci) {
        neikit$screen = gui;
        neikit$rules = RecipeTabRules.current();
        if (neikit$rules.isEmpty() || numHandlers == 0 || categoriesPerPage == 0) {
            return;
        }

        // The component's handlers include NEI's query results and earlier tab filters.
        int sourceCount = Math.min(numHandlers, currenthandlers.size());
        int[] indices = neikit$rules.tabIndices(currenthandlers.subList(0, sourceCount));
        if (indices.length == sourceCount && IntStream.range(0, sourceCount).allMatch(index -> indices[index] == index)) {
            return;
        }

        int selected = recipetype;
        recipetype = -1;
        List<IRecipeHandler> visible = new ArrayList<>(indices.length);
        for (int index : indices) {
            if (index == selected) {
                recipetype = visible.size();
            }
            visible.add(currenthandlers.get(index));
        }
        neikit$sourceIndices = indices;
        currenthandlers = visible;
        numHandlers = visible.size();
        pageCount = Math.max(1, (numHandlers + categoriesPerPage - 1) / categoriesPerPage);
        pageNumber = Math.max(0, recipetype) / categoriesPerPage;
        if (numHandlers == 0) {
            area.width = 0;
        }
        refreshPage();
        updateArrows(GuiRecipeTabs.getTabHeight());
    }

    @Inject(method = { "draw", "handleTooltip" }, at = @At("HEAD"))
    private void neikit$refreshBeforeDraw(CallbackInfo ci) {
        neikit$applyChangedSettings();
    }

    @Inject(method = { "mouseClicked", "mouseScrolled" }, at = @At("HEAD"))
    private void neikit$refreshBeforeInput(CallbackInfoReturnable<Boolean> cir) {
        neikit$applyChangedSettings();
    }

    @Unique
    private void neikit$applyChangedSettings() {
        if (neikit$screen != null && neikit$rules != RecipeTabRules.current()) {
            update(neikit$screen);
        }
    }

    // The constructor stores this index for clicks. NEI draws selection using the visible slot separately.
    @ModifyArg(method = "refreshPage", at = @At(value = "INVOKE", target = "Lcodechicken/nei/recipe/GuiRecipeTabs$3;<init>"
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
