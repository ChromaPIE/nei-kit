package cr.chromapie.neikit.mixin;

import java.util.ArrayList;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;

import codechicken.nei.recipe.GuiUsageRecipe;
import codechicken.nei.recipe.IUsageHandler;
import cr.chromapie.neikit.RecipeTabRules;

@Mixin(value = GuiUsageRecipe.class, remap = false)
public abstract class UsageTabsMixin {
    @ModifyExpressionValue(method = "openRecipeGui", at = @At(value = "INVOKE",
            target = "Lcodechicken/nei/recipe/GuiUsageRecipe;getUsageHandlers"
                    + "(Ljava/lang/String;[Ljava/lang/Object;)Ljava/util/ArrayList;"))
    private static ArrayList<IUsageHandler> neikit$usageTabs(ArrayList<IUsageHandler> handlers) {
        return RecipeTabRules.current().apply(handlers, null);
    }
}
