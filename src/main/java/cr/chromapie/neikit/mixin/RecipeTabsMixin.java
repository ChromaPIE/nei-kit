package cr.chromapie.neikit.mixin;

import java.util.ArrayList;

import net.minecraft.item.ItemStack;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;

import codechicken.nei.FavoriteRecipes;
import codechicken.nei.recipe.GuiCraftingRecipe;
import codechicken.nei.recipe.ICraftingHandler;
import codechicken.nei.recipe.Recipe.RecipeId;
import cr.chromapie.neikit.RecipeTabRules;

@Mixin(value = GuiCraftingRecipe.class, remap = false)
public abstract class RecipeTabsMixin {
    // Filter before NEI checks for an empty result and initializes the first recipe page.
    @ModifyExpressionValue(method = "createRecipeGui", at = @At(value = "INVOKE",
            target = "Lcodechicken/nei/recipe/GuiCraftingRecipe;getCraftingHandlers"
                    + "(Ljava/lang/String;[Ljava/lang/Object;)Ljava/util/ArrayList;"))
    private static ArrayList<ICraftingHandler> neikit$craftingTabs(ArrayList<ICraftingHandler> handlers,
            String outputId, boolean open, Object[] results, @Local RecipeId recipe) {
        // NEI already limits explicit recipeId queries to the requested handler.
        if (!open || "recipeId".equals(outputId)) return handlers;
        RecipeTabRules rules = RecipeTabRules.current();
        String target = null;
        if ("item".equals(outputId) && recipe != null && rules.isHidden(recipe.getHandlerName())) {
            // NEI also supplies a generated favorite on ordinary single-recipe item lookups.
            ItemStack item = (ItemStack) results[0];
            if (recipe != FavoriteRecipes.getGeneratedFavorite(item) || recipe == FavoriteRecipes.getManualFavorite(item)) {
                target = recipe.getHandlerName();
            }
        }
        return rules.apply(handlers, target);
    }
}
