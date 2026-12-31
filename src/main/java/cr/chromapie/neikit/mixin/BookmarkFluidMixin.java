package cr.chromapie.neikit.mixin;

import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.item.ItemStack;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;

import codechicken.nei.bookmark.BookmarkItem;
import codechicken.nei.recipe.Recipe.RecipeId;
import codechicken.nei.recipe.chain.RecipeChainMath;
import cr.chromapie.neikit.MaterialChain;
import cr.chromapie.neikit.RecipeForms;

@Mixin(value = RecipeChainMath.class, remap = false)
abstract class BookmarkFluidMixin {
    @Shadow @Final public Map<BookmarkItem, Long> requiredAmount;
    @Shadow @Final protected Map<RecipeId, List<BookmarkItem>> ingredientsByRecipe;

    @WrapOperation(method = "<init>", at = @At(value = "INVOKE", target =
            "Lcodechicken/nei/bookmark/BookmarkItem;copyWithMultiplier(J)Lcodechicken/nei/bookmark/BookmarkItem;"))
    private BookmarkItem neikit$keepRecipeForms(BookmarkItem item, long crafts, Operation<BookmarkItem> original) {
        return RecipeForms.entry(original.call(item, crafts));
    }

    @Inject(method = "<init>", at = @At("RETURN"))
    private void neikit$allocateItemsBeforeTankInputs(List<BookmarkItem> items, Set<RecipeId> collapsed, CallbackInfo ci) {
        if ((Object) this instanceof MaterialChain) return;
        MaterialChain.sortForms(ingredientsByRecipe);
    }

    @WrapOperation(method = "createMasterRoot", at = @At(value = "INVOKE", target =
            "Lcodechicken/nei/bookmark/BookmarkItem$Builder;build()Lcodechicken/nei/bookmark/BookmarkItem;", ordinal = 0))
    private BookmarkItem neikit$keepRootIngredientForms(BookmarkItem.Builder builder, Operation<BookmarkItem> original) {
        return RecipeForms.entry(original.call(builder));
    }

    @Inject(method = "createMasterRoot", at = @At("RETURN"))
    private void neikit$orderRootIngredients(CallbackInfoReturnable<RecipeId> ci) {
        MaterialChain.sortForms(ingredientsByRecipe);
    }

    @WrapOperation(method = {"collectPreferredItems", "calculateSuitableRecipe"}, at = @At(value = "INVOKE", target =
            "Lcodechicken/nei/bookmark/BookmarkItem;containsItems(Lcodechicken/nei/bookmark/BookmarkItem;)Z"))
    private boolean neikit$matchRecipeForms(BookmarkItem source, BookmarkItem input, Operation<Boolean> original) {
        return RecipeForms.matches(source, input, () -> original.call(source, input));
    }

    @WrapOperation(method = "calculateSuitableRecipe", at = @At(value = "INVOKE", target =
            "Lcodechicken/nei/recipe/chain/RecipeChainMath;addRequiredAmount(Lcodechicken/nei/bookmark/BookmarkItem;JJLjava/util/List;)J"))
    private long neikit$reserveRecipeForms(RecipeChainMath math, BookmarkItem source, long amount, long maximum,
            List<ItemStack> returns, Operation<Long> original, @Local(argsOnly = true) BookmarkItem input) {
        // NEI Kit subclasses account for preparation and machine allocations at the same call sites.
        if (math.getClass() != RecipeChainMath.class) return original.call(math, source, amount, maximum, returns);
        return RecipeForms.reserve(source, input, amount, maximum, requiredAmount,
                volume -> original.call(math, source, volume, maximum, returns));
    }
}
