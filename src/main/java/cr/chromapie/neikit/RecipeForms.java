package cr.chromapie.neikit;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

import net.minecraft.client.Minecraft;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.IFluidContainerItem;
import net.minecraftforge.oredict.OreDictionary;

import codechicken.nei.bookmark.BookmarkItem;
import codechicken.nei.bookmark.BookmarkItem.BookmarkItemType;
import codechicken.nei.recipe.Recipe;
import codechicken.nei.recipe.Recipe.RecipeId;
import codechicken.nei.recipe.StackInfo;
import cpw.mods.fml.relauncher.FMLLaunchHandler;
import cpw.mods.fml.relauncher.Side;

public final class RecipeForms {
    private RecipeForms() {}

    static List<BookmarkItem> snapshot(List<BookmarkItem> chain) {
        List<BookmarkItem> result = new ArrayList<>(chain.size());
        Map<RecipeId, Recipe> recipes = new LinkedHashMap<>();
        for (BookmarkItem item : chain) {
            result.add(affected(item) ? new Entry(item, item.multiplier, variants(item, recipes)) : item);
        }
        return result;
    }

    // RecipeChainMath also constructs snapshots for NEI's tree, regular pulls and auto crafting.
    public static BookmarkItem entry(BookmarkItem item) {
        return affected(item) ? new Entry(item, item.multiplier, variants(item, new LinkedHashMap<>())) : item;
    }

    private static boolean affected(BookmarkItem item) {
        if (item instanceof Entry || item.recipeId == null || item.type == BookmarkItemType.ITEM) return false;
        return StackInfo.isFluidDisplayItem(item.itemStack) || filled(item.itemStack)
                || item.type == BookmarkItemType.INGREDIENT && item.permutations.size() > 1
                        && item.permutations.values().stream().anyMatch(stack -> StackInfo.isFluidDisplayItem(stack) || filled(stack));
    }

    private static Map<String, ItemStack> variants(BookmarkItem item, Map<RecipeId, Recipe> recipes) {
        if (item.type != BookmarkItemType.INGREDIENT) return item.permutations;
        ItemStack primary = item.itemStack;
        boolean fluid = StackInfo.isFluidDisplayItem(primary);
        Map<String, ItemStack> result = new LinkedHashMap<>();
        addVariant(result, primary);
        if (fluid) {
            item.permutations.values().stream().filter(StackInfo::isFluidDisplayItem)
                    .forEach(stack -> addVariant(result, stack));
            return result;
        }
        // A bookmark's fluid GUID can conflate physical containers with different NBT or amounts.
        // Only a recipe slot that lists the original item can confirm a colliding alternative.
        if (!recipes.containsKey(item.recipeId) && FMLLaunchHandler.side() == Side.CLIENT) {
            Minecraft mc = Minecraft.getMinecraft();
            if (mc != null && mc.fontRenderer != null) recipes.put(item.recipeId, Recipe.of(item.recipeId));
        }
        Recipe recipe = recipes.get(item.recipeId);
        if (recipe != null) {
            for (Recipe.RecipeIngredient slot : recipe.getIngredients()) {
                List<ItemStack> choices = slot.getPermutations();
                if (choices.stream().noneMatch(stack -> matchesItem(stack, primary))) continue;
                for (ItemStack stack : choices) {
                    if (!StackInfo.isFluidDisplayItem(stack)) addVariant(result, stack);
                }
                return result;
            }
        }
        FluidStack content = StackInfo.getFluid(primary);
        boolean keepsPrimary = item.permutations.values().stream().anyMatch(stack -> matchesItem(primary, stack));
        for (ItemStack stack : item.permutations.values()) {
            if (!StackInfo.isFluidDisplayItem(stack) && (keepsPrimary || item.permutations.containsKey(itemKey(stack))
                    || content == null || !content.isFluidEqual(StackInfo.getFluid(stack)))) addVariant(result, stack);
        }
        return result;
    }

    private static void addVariant(Map<String, ItemStack> variants, ItemStack stack) {
        if (StackInfo.isFluidDisplayItem(stack)) {
            variants.putAll(BookmarkItem.Builder.generatePermutations(stack));
        } else {
            variants.putIfAbsent(itemKey(stack), stack);
        }
    }

    public static String itemKey(ItemStack stack) {
        return "item:" + Item.itemRegistry.getNameForObject(stack.getItem()) + ':' + stack.getItemDamage()
                + ':' + stack.getTagCompound();
    }

    public static boolean matchesItem(ItemStack choice, ItemStack stack) {
        return choice != null && stack != null && choice.getItem() == stack.getItem()
                && (choice.getItemDamage() == OreDictionary.WILDCARD_VALUE
                        || choice.getItemDamage() == stack.getItemDamage())
                && ItemStack.areItemStackTagsEqual(choice, stack);
    }

    public static boolean filled(ItemStack stack) {
        return stack != null && StackInfo.isFluidContainer(stack) && StackInfo.getFluid(stack) != null;
    }

    static boolean acceptsContainer(BookmarkItem input, ItemStack stack) {
        if (!physicalIngredient(input)) return true;
        if (StackInfo.isFluidDisplayItem(stack)) return false;
        if (matchesItem(input.itemStack, stack)) return true;
        Map<String, ItemStack> choices = input instanceof Entry ? input.permutations : variants(input, new LinkedHashMap<>());
        return choices.values().stream().anyMatch(choice -> matchesItem(choice, stack));
    }

    public static boolean physicalIngredient(BookmarkItem input) {
        return input instanceof Entry ? ((Entry) input).physical : filled(input.itemStack);
    }

    public static boolean matches(BookmarkItem source, BookmarkItem input, BooleanSupplier fallback) {
        if (input.type == BookmarkItemType.ITEM || source instanceof MaterialChain.NativeFluid
                || !(input instanceof Entry) && !(source instanceof Entry)) {
            return fallback.getAsBoolean();
        }
        boolean nativeInput = StackInfo.isFluidDisplayItem(input.itemStack);
        boolean nativeSource = StackInfo.isFluidDisplayItem(source.itemStack);
        if (!nativeInput) {
            if (nativeSource) return false;
            if (input instanceof Entry || filled(source.itemStack)) {
                if (matchesItem(input.itemStack, source.itemStack)) return true;
                return input.permutations.values().stream().anyMatch(choice -> matchesItem(choice, source.itemStack));
            }
        } else {
            if (source.type == BookmarkItemType.RESULT && !nativeSource) return false;
            FluidStack fluid = nativeSource || filled(source.itemStack) ? StackInfo.getFluid(source.itemStack) : null;
            if (fluid != null) {
                return input.permutations.values().stream().anyMatch(stack -> fluid.isFluidEqual(StackInfo.getFluid(stack)));
            }
        }
        return fallback.getAsBoolean();
    }

    // NEI stores filled stacks as volume. Convert both sides through whole items for an item recipe.
    public static long reserve(BookmarkItem source, BookmarkItem input, long amount, long maximum,
            Map<BookmarkItem, Long> required, Reservation take) {
        if (amount <= 0 || source == input || input.fluidCellAmount == 1 && source.fluidCellAmount == 1) return take.take(amount);
        if (StackInfo.isFluidDisplayItem(input.itemStack)) {
            if (source.fluidCellAmount <= 1) return take.take(amount);
            long used = required.getOrDefault(source, 0L);
            long supplied = Math.min(amount, Math.max(0, maximum - used));
            if (supplied == 0) return amount;
            used += supplied;
            if (used % source.fluidCellAmount != 0 && !canShare(source.itemStack)) {
                used = source.getStackSize(used) * source.fluidCellAmount;
            }
            required.put(source, used);
            return amount - supplied;
        }
        long used = required.getOrDefault(source, 0L);
        long rounded = source.getStackSize(used) * source.fluidCellAmount;
        long available = Math.max(0, maximum - rounded) / source.fluidCellAmount;
        long count = Math.min(available, amount / input.fluidCellAmount);
        if (count == 0) return amount;
        if (rounded != used) required.put(source, rounded);
        long converted = count * source.fluidCellAmount;
        long supplied = (converted - take.take(converted)) / source.fluidCellAmount;
        return amount - supplied * input.fluidCellAmount;
    }

    static boolean canShare(ItemStack stack) {
        if (stack.stackSize > 1 && stack.getMaxStackSize() > 1 || !(stack.getItem() instanceof IFluidContainerItem)) {
            return false;
        }
        ItemStack single = stack.copy();
        single.stackSize = 1;
        FluidStack drained = ((IFluidContainerItem) single.getItem()).drain(single, 1, false);
        return drained != null && drained.amount == 1 && drained.isFluidEqual(StackInfo.getFluid(single));
    }

    @FunctionalInterface
    public interface Reservation {
        long take(long amount);
    }

    private static final class Entry extends BookmarkItem {
        private final boolean physical;

        private Entry(BookmarkItem item, long crafts, Map<String, ItemStack> variants) {
            super(item.groupId, crafts, item.factor, item.chance, item.itemStack, variants, item.recipeId, item.type);
            physical = !StackInfo.isFluidDisplayItem(itemStack);
        }

        @Override
        public BookmarkItem copyWithMultiplier(long crafts) {
            return new Entry(this, crafts, permutations);
        }

        @Override
        public long getAmount(long crafts, ItemStack variant) {
            return physical ? getAmount(crafts) : super.getAmount(crafts, variant);
        }

        @Override
        public boolean containsItems(BookmarkItem input) {
            return matches(this, input, () -> super.containsItems(input));
        }
    }
}
