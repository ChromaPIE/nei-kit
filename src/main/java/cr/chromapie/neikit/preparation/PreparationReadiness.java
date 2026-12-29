package cr.chromapie.neikit.preparation;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

import net.minecraft.item.ItemStack;
import net.minecraftforge.fluids.FluidStack;

import codechicken.nei.ItemStackAmount;
import codechicken.nei.bookmark.BookmarkGrid;
import codechicken.nei.bookmark.BookmarkGroup;
import codechicken.nei.bookmark.BookmarkItem;
import codechicken.nei.bookmark.BookmarkItem.BookmarkItemType;
import codechicken.nei.recipe.Recipe.RecipeId;
import codechicken.nei.recipe.StackInfo;
import cr.chromapie.neikit.CraftableMaterialPull;
import cr.chromapie.neikit.MachineFluids;
import cr.chromapie.neikit.MaterialChain;

final class PreparationReadiness {
    private static final int SUFFICIENT = 0xC85C9E64;
    private static final int SHORT = 0xD4C3A24D;
    private ItemStack[] previousPlayer = new ItemStack[0];
    private PreparationContainer container;
    private BookmarkGrid grid;
    private int groupId;
    private BookmarkGroup group;
    private Demand demand;
    private Demand filtered;
    private String filter;
    private boolean filteredDirty;
    private List<BookmarkItem> chain = Collections.emptyList();
    private List<BookmarkItem> ingredients = Collections.emptyList();
    private final List<PreparationLayout.Credit> taken = new ArrayList<>();
    private long inventoryRevision;
    private long definitionRevision;
    private MachineFluids previousFluids;

    void update(PreparationContainer current, BookmarkGrid grid, int groupId, long treeRevision, MachineFluids fluids) {
        BookmarkGroup active = grid == null ? null : grid.getGroup(groupId);
        if (active == null || active.crafting == null) {
            if (group != null) PreparationClient.resetBatches();
            container = null;
            this.grid = null;
            group = null;
            demand = null;
            filtered = null;
            chain = Collections.emptyList();
            ingredients = Collections.emptyList();
            taken.clear();
            return;
        }
        boolean newTree = grid != this.grid || groupId != this.groupId || active != group
                || treeRevision != definitionRevision;
        if (newTree) {
            definitionRevision = treeRevision;
            chain = new ArrayList<>(new TreeMap<>(grid.createChainItems(groupId)).values());
            demand = new Demand(chain, active.collapsedRecipes);
            filtered = null;
            List<BookmarkItem> updated = new ArrayList<>();
            for (BookmarkItem item : demand.recipeIngredients) {
                if (item.getMultiplier() > 0) updated.add(item.copy());
            }
            if (grid != this.grid || groupId != this.groupId || active != group
                    || !sameIngredients(updated)) {
                PreparationClient.resetBatches();
                ingredients = updated;
                taken.clear();
            }
            this.grid = grid;
            this.groupId = groupId;
            group = active;
        }
        boolean newContainer = current != container;
        container = current;
        if (current == null) return;
        ItemStack[] player = current.getPlayer().inventory.mainInventory;
        boolean changed = newTree || newContainer || inventoryRevision != current.stock.revision || previousFluids != fluids;
        if (previousPlayer.length != player.length) {
            previousPlayer = Arrays.copyOf(previousPlayer, player.length);
            changed = true;
        }
        for (int i = 0; i < player.length; i++) {
            if (!ItemStack.areItemStacksEqual(previousPlayer[i], player[i])) {
                previousPlayer[i] = ItemStack.copyItemStack(player[i]);
                changed = true;
            }
        }
        if (!changed) return;
        inventoryRevision = current.stock.revision;
        previousFluids = fluids;
        filteredDirty = true;
        count(demand);
    }

    private void count(Demand target) {
        target.count(ItemStackAmount.of(Arrays.asList(previousPlayer)), Arrays.asList(container.stock.slots()),
                container.stock.fluids(), previousFluids, taken);
    }

    private Demand view(String machine) {
        if (machine == null || container == null || demand == null) return demand;
        if (filtered == null || !Objects.equals(filter, machine)) {
            filtered = new Demand(chain, group.collapsedRecipes, machine);
            filter = machine;
            filteredDirty = true;
        }
        if (filteredDirty) {
            count(filtered);
            filteredDirty = false;
        }
        return filtered;
    }

    Step step(RecipeId recipe, String machine) {
        Demand view = view(machine);
        return view == null ? null : view.steps.get(recipe);
    }

    List<BookmarkItem> ingredients(PreparationStock stock) {
        return container != null && container.stock == stock ? ingredients : Collections.emptyList();
    }

    List<PreparationLayout.Credit> taken() {
        return taken;
    }

    Map<Integer, Map<RecipeId, Long>> fluidUses(String machine) {
        Demand view = view(machine);
        return view == null ? Collections.emptyMap() : view.fluidUses;
    }

    private boolean sameIngredients(List<BookmarkItem> updated) {
        if (ingredients.size() != updated.size()) return false;
        for (int i = 0; i < ingredients.size(); i++) {
            BookmarkItem before = ingredients.get(i);
            BookmarkItem after = updated.get(i);
            if (!before.equals(after) || before.getAmount() != after.getAmount()
                    || !before.permutations.keySet().equals(after.permutations.keySet())) return false;
        }
        return true;
    }

    void noteTaken(List<BookmarkItem> recipeDefinition, RecipeId recipe, ItemStack stack, int count) {
        if (recipeDefinition != ingredients || recipe == null) return;
        for (PreparationLayout.Credit entry : taken) {
            if (entry.recipe.equals(recipe) && StockMoves.sameItem(entry.stack, stack)) {
                entry.stack.stackSize += count;
                return;
            }
        }
        taken.add(new PreparationLayout.Credit(recipe, StockMoves.copyWithCount(stack, count)));
    }

    Set<String> fluidHandlers() {
        return container == null ? Collections.emptySet() : demand.fluidHandlers();
    }

    void takeCraftable(PreparationContainer current, PreparationScreen screen, boolean single) {
        if (container == current && grid != null && grid.getGroup(groupId) == group && group.crafting != null) {
            CraftableMaterialPull.pull(grid, groupId, screen, single);
        }
    }

    enum MaterialStatus { BASE, READY, MISSING }

    static final class Step {
        final RecipeId recipe;
        final ItemStack result;
        private final Map<String, Step> producers = new HashMap<>();
        private final Map<String, Long> shortages = new HashMap<>();
        private boolean shortOfMaterials;

        Step(RecipeId recipe, ItemStack output) {
            this.recipe = recipe;
            ItemStack primary = recipe.getResult();
            result = StockMoves.copyWithCount(primary == null ? output : primary, 1);
        }

        void reset() {
            shortages.clear();
            shortOfMaterials = false;
        }

        void record(BookmarkItem input, long amount) {
            long count = input.getStackSize(amount);
            if (count > 0) shortOfMaterials = true;
            for (String variant : input.permutations.keySet()) {
                shortages.merge(PreparationLayout.materialKey(input, variant), count, Long::sum);
            }
        }

        long missing(String variant) {
            return shortages.getOrDefault(variant, 0L);
        }

        MaterialStatus materialStatus(String variant) {
            Step producer = producers.get(variant);
            if (producer == null) return MaterialStatus.BASE;
            return producer.shortOfMaterials ? MaterialStatus.MISSING : MaterialStatus.READY;
        }

        int color(String variant) {
            Long missing = shortages.get(variant);
            if (missing == null) return 0;
            return missing > 0 ? SHORT : SUFFICIENT;
        }
    }

    static final class Demand extends MaterialChain {
        final Map<RecipeId, Step> steps = new HashMap<>();
        Map<Integer, Map<RecipeId, Long>> fluidUses = Collections.emptyMap();
        private final Map<Integer, Map<RecipeId, Long>> usage = new HashMap<>();
        private final List<PreparationLayout.Credit> fluidCredits = new ArrayList<>();
        private final Map<BookmarkItem, Long> outstandingByInput = new IdentityHashMap<>();

        Demand(List<BookmarkItem> chain, Set<RecipeId> collapsedRecipes) {
            this(chain, collapsedRecipes, null);
        }

        Demand(List<BookmarkItem> chain, Set<RecipeId> collapsedRecipes, String machine) {
            super(machine == null ? chain : chain.stream().filter(item -> item.recipeId == null
                    || machine.equals(item.recipeId.getHandlerName())).collect(Collectors.toList()), collapsedRecipes);
            for (BookmarkItem output : recipeResults) {
                if (!output.emptyFactor()) {
                    steps.computeIfAbsent(output.recipeId, recipe -> new Step(recipe, output.itemStack));
                }
            }
            // Keep the tree's producer links even when stock covers an entire intermediate step.
            initialItems.clear();
            refresh();
            preferredItems.forEach((input, output) -> {
                Step consumer = steps.get(input.recipeId);
                if (consumer == null) return;
                Step producer = steps.get(output.recipeId);
                for (String variant : output.permutations.keySet()) {
                    if (input.permutations.containsKey(variant) && acceptsContainer(input, output.itemStack)) {
                        consumer.producers.put(PreparationLayout.materialKey(input, variant), producer);
                    }
                }
            });
        }

        void count(ItemStackAmount held, List<ItemStack> staged, MachineFluids fluids, List<PreparationLayout.Credit> taken) {
            count(held, staged, Collections.emptyList(), fluids, taken);
        }

        void count(ItemStackAmount held, List<ItemStack> staged, List<FluidStack> nativeFluids, MachineFluids fluids,
                List<PreparationLayout.Credit> taken) {
            fluidCredits.clear();
            for (PreparationLayout.Credit credit : taken) {
                if (held.contains(credit.stack) && credit.stack.getMaxStackSize() > 1 && StackInfo.getFluid(credit.stack) != null) {
                    fluidCredits.add(credit);
                }
            }
            outstandingByInput.clear();
            usage.clear();
            countStock(held, staged, Collections.emptyList(), nativeFluids, fluids);
            if (!usage.equals(fluidUses)) fluidUses = new HashMap<>(usage);
            for (Step step : steps.values()) step.reset();
            outstandingByInput.forEach((input, amount) -> steps.get(input.recipeId).record(input, amount));
        }

        @Override
        protected void usedFluid(int slot, BookmarkItem input, long amount) {
            usage.computeIfAbsent(slot, key -> new LinkedHashMap<>()).merge(input.recipeId, amount, Long::sum);
        }

        @Override
        protected long addRequiredAmount(BookmarkItem item, long amount, long maximum, List<ItemStack> returns) {
            if (!fluidCredits.isEmpty() && item.groupId == ON_HAND && current.type == BookmarkItemType.INGREDIENT
                    && StackInfo.isFluidDisplayItem(current.itemStack)) {
                maximum = availableForStep(item, maximum, amount);
            }
            long remaining = super.addRequiredAmount(item, amount, maximum, returns);
            if (returns == containerItemsCrafting) returns.clear();
            return remaining;
        }

        private long availableForStep(BookmarkItem item, long maximum, long requested) {
            long reserved = 0;
            for (PreparationLayout.Credit credit : fluidCredits) {
                if (!credit.recipe.equals(current.recipeId) && StockMoves.sameItem(credit.stack, item.itemStack)) {
                    reserved += (long) credit.stack.stackSize * item.fluidCellAmount;
                }
            }
            if (reserved == 0) return maximum;
            long staged = 0;
            for (BookmarkItem other : initialItems) {
                if (other.groupId < ON_HAND && StockMoves.sameItem(other.itemStack, item.itemStack)) {
                    staged += other.getAmount() - requiredAmount.getOrDefault(other, 0L);
                }
            }
            long used = requiredAmount.getOrDefault(item, 0L);
            long needed = item.getStackSize(requested) * item.fluidCellAmount;
            long minimum = used + Math.max(0, needed - staged);
            return Math.min(maximum, Math.max(minimum, maximum - reserved));
        }

        @Override
        protected void calculationStepTrigger(BookmarkItem input, BookmarkItem producer, long requested,
                long containers, long inventory, long outstanding, long produced) {
            if (input.type != BookmarkItemType.INGREDIENT || requested <= 0) return;
            outstandingByInput.merge(input, producer == null ? produced : outstanding, Long::sum);
        }
    }
}
