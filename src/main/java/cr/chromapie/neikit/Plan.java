package cr.chromapie.neikit;

import java.awt.Color;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumChatFormatting;

import com.google.gson.annotations.SerializedName;

import codechicken.nei.bookmark.BookmarkItem;
import codechicken.nei.recipe.Recipe.RecipeId;
import codechicken.nei.recipe.StackInfo;

public final class Plan {
    public static Map<RecipeId, Integer> recipeColors(List<BookmarkItem> outputs) {
        Map<RecipeId, Integer> colors = new LinkedHashMap<>();
        BitSet occupied = new BitSet(360);
        int gap = Math.min(10, 120 / Math.max(1, outputs.size()));
        for (BookmarkItem output : outputs) {
            RecipeId recipe = output.recipeId;
            if (recipe == null || colors.containsKey(recipe)) continue;
            int hash = 31 * Objects.hashCode(recipe.getHandlerName()) + stackKey(recipe.getResult());
            for (ItemStack stack : recipe.getIngredients()) hash = 31 * hash + stackKey(stack);
            // Keep adjacent hues apart until the tree has used the full palette.
            int hue = Math.floorMod(hash * 0x9E3779B9, 360);
            for (int i = 0; i < 360 && occupied.get(hue); i++) hue = (hue + 137) % 360;
            colors.put(recipe, Color.HSBtoRGB(hue / 360F, 0.65F, 1F));
            for (int i = -gap; i <= gap; i++) occupied.set((hue + i + 360) % 360);
        }
        return colors;
    }

    private static int stackKey(ItemStack stack) {
        return stack == null ? 0 : Objects.hash(Item.itemRegistry.getNameForObject(stack.getItem()),
                stack.getItemDamage(), stack.getTagCompound());
    }

    enum State {
        NO_TREE, SNAPSHOT_OFF, EMPTY, ACTIVE, COMPLETE
    }

    enum Status {
        GATHER, READY, STAGED, WAITING, PROCESSED;

        boolean ready() {
            return this == READY || this == STAGED;
        }
    }

    static final Plan NO_TREE = new Plan(State.NO_TREE);
    static final Plan SNAPSHOT_OFF = new Plan(State.SNAPSHOT_OFF);
    static final Plan EMPTY = new Plan(State.EMPTY);
    static final Plan COMPLETE = new Plan(State.COMPLETE);

    final State state;
    final boolean workbenchReady;
    final transient List<Step> steps;
    @SerializedName("steps")
    final List<Step> displaySteps;
    final List<Step> blocked;
    final transient RecipeId preview;
    private final transient CraftableRounds stock;

    private Plan(State state) {
        this(state, Collections.emptyList(), Collections.emptyList(), false, Collections.emptyList(), null);
    }

    Plan(List<Step> steps, List<Step> blocked, boolean workbenchReady, List<Step> displaySteps,
            RecipeId preview) {
        this(State.ACTIVE, steps, blocked, workbenchReady, displaySteps, preview);
    }

    private Plan(State state, List<Step> steps, List<Step> blocked, boolean workbenchReady, List<Step> displaySteps,
            RecipeId preview) {
        this(state, steps, blocked, workbenchReady, displaySteps, preview, null);
    }

    private Plan(State state, List<Step> steps, List<Step> blocked, boolean workbenchReady, List<Step> displaySteps,
            RecipeId preview, CraftableRounds stock) {
        this.preview = preview;
        this.stock = stock;
        this.state = state;
        this.workbenchReady = workbenchReady;
        this.steps = Collections.unmodifiableList(steps);
        this.displaySteps = Collections.unmodifiableList(displaySteps);
        this.blocked = Collections.unmodifiableList(blocked);
    }

    Plan withStock(CraftableRounds stock) {
        return new Plan(state, steps, blocked, workbenchReady, displaySteps, preview, stock)
                .withCraftableRounds(Collections.emptyMap());
    }

    Plan withCraftableRounds(Map<RecipeId, List<CraftableRounds.Machine>> live) {
        if (stock == null) return this;
        Map<RecipeId, Long> counts = stock.count(this, live);
        Map<Step, Step> changed = new IdentityHashMap<>();
        for (List<Step> group : Arrays.asList(steps, blocked)) {
            for (Step step : group) {
                long count = counts.getOrDefault(step.recipe, 0L);
                if (step.craftableCrafts != count) changed.put(step, step.withCraftableCrafts(count));
            }
        }
        if (changed.isEmpty()) return this;
        return new Plan(state, replace(steps, changed), replace(blocked, changed), workbenchReady,
                replace(displaySteps, changed), preview, stock);
    }

    private static List<Step> replace(List<Step> steps, Map<Step, Step> updated) {
        return steps.stream().map(step -> updated.getOrDefault(step, step)).collect(Collectors.toList());
    }

    Plan forMachine(List<Step> matching, RecipeId selected) {
        selected = unfinishedSelection(selected);
        Step focus = null;
        for (Step step : matching) {
            if (step.recipe == null) continue;
            if (step.crafts == 0) continue;
            if (step.recipe.equals(selected)) {
                focus = step;
                break;
            }
            if (selected != null) continue;
            if (focus == null || step.batchCrafts > 0
                    || focus.batchCrafts == 0 && step.status.ready() && !focus.status.ready()) {
                focus = step;
            }
        }
        if (focus == null) return preview == null ? this : new Plan(state, steps, blocked, workbenchReady, displaySteps, null, stock);
        if (focus.recipe.equals(preview) && !displaySteps.isEmpty() && displaySteps.get(0) == focus) return this;
        List<Step> display = new ArrayList<>(displaySteps);
        display.remove(focus);
        display.add(0, focus);
        return new Plan(state, steps, blocked, workbenchReady, display, focus.recipe, stock);
    }

    RecipeId unfinishedSelection(RecipeId selected) {
        if (selected == null) return null;
        for (Step step : steps) {
            if (selected.equals(step.recipe) && step.status == Status.PROCESSED) return null;
        }
        return selected;
    }

    static final class Step {
        final Status status;
        final long crafts;
        final long craftableCrafts;
        final long batchCrafts;
        final long processedCrafts;
        final transient RecipeId recipe;
        final transient String handlerId;
        final String handler;
        final String circuitSuffix;
        final transient List<ItemStack> circuits;
        private final transient List<ItemStack> inputIcons;
        final transient List<MachineReadiness.Demand> machineDemands;
        final transient List<MachineReadiness.OrderedInput> orderedInputs;
        final transient int recipeColor;
        final List<Product> items;

        Step(Product item) {
            this(Status.GATHER, 0, null, "", Collections.emptyList(), Collections.emptyList(),
                    Collections.singletonList(item), Collections.emptyList(), Collections.emptyList());
        }

        Step(Status status, long crafts, String handlerId, String handler, List<ItemStack> circuits,
                List<ItemStack> reusableItems, List<Product> items,
                List<MachineReadiness.Demand> machineDemands, List<MachineReadiness.OrderedInput> orderedInputs,
                RecipeId recipe, int recipeColor, long batchCrafts) {
            this(status, crafts, handlerId, handler, circuits, reusableItems, items, machineDemands, orderedInputs,
                    recipe, recipeColor, batchCrafts, 0);
        }

        Step(Status status, long crafts, String handlerId, String handler, List<ItemStack> circuits,
                List<ItemStack> reusableItems, List<Product> items,
                List<MachineReadiness.Demand> machineDemands, List<MachineReadiness.OrderedInput> orderedInputs,
                RecipeId recipe, int recipeColor, long batchCrafts, long processedCrafts) {
            this(status, crafts, handlerId, handler, circuits, reusableItems, items, machineDemands, orderedInputs,
                    recipe, recipeColor, batchCrafts, processedCrafts, 0);
        }

        private Step(Status status, long crafts, String handlerId, String handler, List<ItemStack> circuits,
                List<ItemStack> reusableItems, List<Product> items,
                List<MachineReadiness.Demand> machineDemands, List<MachineReadiness.OrderedInput> orderedInputs,
                RecipeId recipe, int recipeColor, long batchCrafts, long processedCrafts, long craftableCrafts) {
            this.recipe = recipe;
            this.craftableCrafts = craftableCrafts;
            this.batchCrafts = batchCrafts;
            this.processedCrafts = processedCrafts;
            this.status = status;
            this.crafts = crafts;
            this.handlerId = handlerId;
            this.handler = handler;
            this.circuits = Collections.unmodifiableList(circuits);
            if (reusableItems.isEmpty()) {
                inputIcons = this.circuits;
            } else {
                List<ItemStack> icons = new ArrayList<>(circuits);
                icons.addAll(reusableItems);
                inputIcons = Collections.unmodifiableList(icons);
            }
            this.circuitSuffix = circuits.isEmpty() ? "" : circuits.stream()
                    .map(stack -> Integer.toString(stack.getItemDamage()))
                    .collect(Collectors.joining(", ", "[", "]"));
            this.items = Collections.unmodifiableList(items);
            this.machineDemands = Collections.unmodifiableList(machineDemands);
            this.orderedInputs = Collections.unmodifiableList(orderedInputs);
            this.recipeColor = recipeColor;
        }

        Step(Status status, long crafts, String handlerId, String handler, List<ItemStack> circuits,
                List<ItemStack> reusableItems, List<Product> items, List<MachineReadiness.Demand> machineDemands,
                List<MachineReadiness.OrderedInput> orderedInputs) {
            this(status, crafts, handlerId, handler, circuits, reusableItems, items, machineDemands, orderedInputs,
                    null, 0, 0);
        }

        Step withCraftableCrafts(long count) {
            return new Step(status, crafts, handlerId, handler, circuits, inputIcons.subList(circuits.size(), inputIcons.size()),
                    items, machineDemands, orderedInputs, recipe, recipeColor, batchCrafts, processedCrafts, count);
        }

        List<ItemStack> inputIcons() {
            return Settings.showReusableItems ? inputIcons : circuits;
        }
    }

    static final class Product {
        final String name;
        final long amount;
        final boolean fluid;
        final boolean approximate;
        final transient ItemStack icon;
        final transient long perCraft;

        Product(ItemStack stack, long amount, boolean approximate) {
            this(stack, amount, approximate, 0);
        }

        Product(ItemStack stack, long amount, boolean approximate, long perCraft) {
            this.name = EnumChatFormatting.getTextWithoutFormattingCodes(stack.getDisplayName());
            this.amount = amount;
            this.perCraft = perCraft;
            this.fluid = StackInfo.isFluidDisplayItem(stack);
            this.approximate = approximate;
            this.icon = stack;
        }
    }
}
