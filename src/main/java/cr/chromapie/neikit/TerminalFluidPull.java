package cr.chromapie.neikit;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.common.util.Constants.NBT;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;

import appeng.api.storage.data.IAEFluidStack;
import appeng.client.gui.implementations.GuiMEMonitorable;
import appeng.client.me.ItemRepo;
import codechicken.nei.bookmark.BookmarkItem;
import codechicken.nei.recipe.StackInfo;
import codechicken.nei.recipe.chain.RecipeChainMath;
import cpw.mods.fml.common.Loader;
import cpw.mods.fml.relauncher.ReflectionHelper;
import cr.chromapie.neikit.preparation.Preparation;
import cr.chromapie.neikit.preparation.PreparationClient;

public final class TerminalFluidPull {
    private static final String DROP = "com.glodblock.github.common.item.ItemFluidDrop";
    private static final String PACKET = "com.glodblock.github.common.item.ItemFluidPacket";

    private TerminalFluidPull() {}

    public static boolean supported(GuiContainer gui) {
        return Preparation.enabled && PreparationClient.supportsFluids() && Loader.isModLoaded("appliedenergistics2")
                && gui instanceof GuiMEMonitorable && PreparationClient.canPull(gui);
    }

    static ItemRepo repo(GuiContainer gui) {
        return gui instanceof GuiMEMonitorable
                ? ReflectionHelper.getPrivateValue(GuiMEMonitorable.class, (GuiMEMonitorable) gui, "repo") : null;
    }

    static Iterable<?> entries(ItemRepo repo) {
        return repo == null || !repo.hasPower() ? Collections.emptyList()
                : ReflectionHelper.getPrivateValue(ItemRepo.class, repo, "list");
    }

    static FluidStack stored(Object entry) {
        if (!(entry instanceof IAEFluidStack)) return null;
        IAEFluidStack fluid = (IAEFluidStack) entry;
        return fluid.getStackSize() > 0 ? fluid.getFluidStack() : null;
    }

    static boolean encoded(Item item) {
        String type = item.getClass().getName();
        return DROP.equals(type) || PACKET.equals(type);
    }

    public static boolean isIcon(ItemStack stack) {
        if (stack == null || stack.getItem() == null) return false;
        NBTTagCompound tag = stack.getTagCompound();
        String type = stack.getItem().getClass().getName();
        if (DROP.equals(type)) return tag != null && tag.hasKey("Fluid", NBT.TAG_STRING);
        if (PACKET.equals(type)) return tag != null && tag.hasKey("FluidStack", NBT.TAG_COMPOUND);
        return StackInfo.isFluidDisplayItem(stack);
    }

    static FluidStack icon(ItemStack stack) {
        if (stack == null || stack.getItem() == null) return null;
        NBTTagCompound tag = stack.getTagCompound();
        String type = stack.getItem().getClass().getName();
        if (PACKET.equals(type)) {
            if (tag == null || !tag.hasKey("FluidStack", NBT.TAG_COMPOUND)) return null;
            NBTTagCompound encoded = tag.getCompoundTag("FluidStack");
            long amount = encoded.getLong("Amount");
            if (amount <= 0) return null;
            FluidStack fluid = FluidStack.loadFluidStackFromNBT(encoded);
            if (fluid != null) fluid.amount = (int) Math.min(Integer.MAX_VALUE, amount);
            return fluid;
        }
        if (DROP.equals(type)) {
            if (tag == null || !tag.hasKey("Fluid", NBT.TAG_STRING)) return null;
            Fluid fluid = FluidRegistry.getFluid(tag.getString("Fluid").toLowerCase(Locale.ROOT));
            return fluid == null ? null : new FluidStack(fluid, stack.stackSize,
                    tag.hasKey("FluidTag", NBT.TAG_COMPOUND) ? tag.getCompoundTag("FluidTag") : null);
        }
        return StackInfo.isFluidDisplayItem(stack) ? StackInfo.getFluid(stack) : null;
    }

    public static boolean single(GuiContainer gui, ItemStack stack, boolean shift) {
        if (!isIcon(stack) || !supported(gui)) return false;
        FluidStack demand = icon(stack);
        if (demand != null && demand.amount > 0) {
            Map<FluidStack, Long> demands = Collections.singletonMap(new FluidStack(demand, 1), (long) demand.amount);
            PreparationClient.pullFluids(gui, direct(gui, demands, shift));
        }
        return true;
    }

    public static List<FluidStack> group(GuiContainer gui, List<BookmarkItem> items, boolean shift) {
        Map<FluidStack, Long> demands = new LinkedHashMap<>();
        for (BookmarkItem item : items) {
            FluidStack fluid = icon(item.itemStack);
            if (fluid == null) continue;
            long amount = PACKET.equals(item.itemStack.getItem().getClass().getName()) ? fluid.amount : item.getStackSize();
            if (amount > 0) demands.merge(new FluidStack(fluid, 1), amount, Long::sum);
        }
        return direct(gui, demands, shift);
    }

    private static List<FluidStack> direct(GuiContainer gui, Map<FluidStack, Long> demands, boolean shift) {
        if (demands.isEmpty()) return Collections.emptyList();
        List<FluidStack> requests = new ArrayList<>();
        for (Object entry : entries(repo(gui))) {
            FluidStack stock = stored(entry);
            if (stock == null) continue;
            long amount = demands.getOrDefault(new FluidStack(stock, 1), 0L);
            if (amount > 0 && shift) {
                for (FluidStack held : PreparationClient.stagedFluids()) if (stock.isFluidEqual(held)) amount -= held.amount;
            }
            if (amount > 0) requests.add(new FluidStack(stock, (int) Math.min(amount, stock.amount)));
        }
        return requests;
    }

    public static RecipeChainMath refresh(GuiContainer gui, RecipeChainMath math, boolean shift,
            List<FluidStack> requests, Function<RecipeChainMath, RecipeChainMath> refresh) {
        List<FluidStack> types = new ArrayList<>();
        for (BookmarkItem input : math.recipeIngredients) {
            if (!isIcon(input.itemStack)) continue;
            for (ItemStack variant : input.permutations.values()) {
                FluidStack fluid = icon(variant);
                if (fluid != null) types.add(fluid);
            }
        }
        if (types.isEmpty()) return refresh.apply(math);
        List<Supply> supplies = new ArrayList<>();
        if (shift) {
            for (FluidStack fluid : PreparationClient.stagedFluids()) {
                if (types.stream().anyMatch(fluid::isFluidEqual)) supplies.add(new Supply(-1, fluid));
            }
        }
        int firstSource = supplies.size();
        for (Object entry : entries(repo(gui))) {
            FluidStack fluid = stored(entry);
            if (fluid != null && types.stream().anyMatch(fluid::isFluidEqual)) supplies.add(new Supply(-2, fluid));
        }
        if (supplies.isEmpty()) return refresh.apply(math);
        RecipeChainMath calculation = packetAmounts(math);
        calculation.initialItems.addAll(0, supplies);
        try {
            RecipeChainMath result = refresh.apply(calculation);
            for (int i = firstSource; i < supplies.size(); i++) {
                Supply supply = supplies.get(i);
                long amount = calculation.requiredAmount.getOrDefault(supply, 0L);
                if (amount > 0) requests.add(new FluidStack(supply.fluid, (int) Math.min(amount, supply.fluid.amount)));
            }
            if (calculation != math) {
                math.requiredAmount.clear();
                math.requiredAmount.putAll(calculation.requiredAmount);
            }
            return result;
        } finally {
            calculation.initialItems.subList(0, supplies.size()).clear();
        }
    }

    private static RecipeChainMath packetAmounts(RecipeChainMath math) {
        List<BookmarkItem> recipes = new ArrayList<>(math.recipeIngredients);
        recipes.addAll(math.recipeResults);
        boolean changed = false;
        for (int i = 0; i < recipes.size(); i++) {
            BookmarkItem item = recipes.get(i);
            if (!PACKET.equals(item.itemStack.getItem().getClass().getName()) || item.factor <= 0) continue;
            FluidStack fluid = icon(item.itemStack);
            if (fluid == null || fluid.amount <= 0) continue;
            long amount = Math.min(Integer.MAX_VALUE, item.factor) * fluid.amount / Math.max(1, item.itemStack.stackSize);
            if (amount <= 0 || amount == item.factor) continue;
            recipes.set(i, BookmarkItem.builder(item).factor(amount).build());
            changed = true;
        }
        if (!changed) return math;
        RecipeChainMath calculation = RecipeChainMath.of(recipes, Collections.emptySet());
        calculation.outputRecipes.clear();
        calculation.outputRecipes.putAll(math.outputRecipes);
        calculation.initialItems.addAll(math.initialItems);
        return calculation;
    }

    private static final class Supply extends MaterialChain.NativeFluid {
        Supply(int group, FluidStack fluid) {
            super(group, fluid);
        }

        @Override
        public boolean containsItems(BookmarkItem input) {
            return isIcon(input.itemStack) && input.permutations.values().stream()
                    .anyMatch(stack -> fluid.isFluidEqual(icon(stack)));
        }
    }
}
