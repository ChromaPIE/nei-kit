package cr.chromapie.neikit;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraftforge.fluids.FluidStack;

import appeng.api.storage.data.IAEItemStack;
import appeng.client.me.ItemRepo;
import codechicken.nei.BookmarkContainerInfo;
import codechicken.nei.ItemPanels;
import codechicken.nei.ItemStackAmount;
import codechicken.nei.api.IBookmarkContainerHandler;
import codechicken.nei.api.IGuiContainerOverlay;
import codechicken.nei.bookmark.BookmarkGrid;
import codechicken.nei.bookmark.BookmarkGroup;
import codechicken.nei.bookmark.BookmarkItem;
import codechicken.nei.bookmark.BookmarkItem.BookmarkItemType;
import codechicken.nei.recipe.Recipe.RecipeId;
import codechicken.nei.recipe.StackInfo;
import codechicken.nei.recipe.chain.RecipeChainMath;
import cpw.mods.fml.common.Loader;
import cr.chromapie.neikit.preparation.Preparation;
import cr.chromapie.neikit.preparation.PreparationClient;
import cr.chromapie.neikit.preparation.StockMoves;

public final class CraftableMaterialPull {
    private static CraftableMaterialPull pending;
    private final GuiContainer gui;
    private final GuiScreen screen;
    private final BookmarkGrid grid;
    private final int groupId;
    private final BookmarkGroup group;
    private final MaterialChain chain;
    private final String machine;
    private final boolean single;

    private CraftableMaterialPull(BookmarkGrid grid, int groupId, BookmarkGroup group, GuiContainer gui, boolean single) {
        this.gui = gui;
        this.single = single;
        machine = Preparation.enabled ? PreparationClient.machineFilter(gui) : null;
        screen = gui.mc.currentScreen;
        this.grid = grid;
        this.groupId = groupId;
        this.group = group;
        chain = new MaterialChain(new ArrayList<>(new TreeMap<>(grid.createChainItems(groupId)).values()),
                group.collapsedRecipes);
    }

    public static boolean supports(GuiContainer gui) {
        return gui != null && (Preparation.enabled && PreparationClient.isPreparationScreen(gui)
                || BookmarkContainerInfo.getBookmarkContainerHandler(gui) != null);
    }

    private static boolean isOpenSource(GuiContainer gui) {
        if (gui == null || gui.mc == null || gui.mc.theWorld == null || gui.mc.thePlayer == null) return false;
        GuiScreen current = gui.mc.currentScreen;
        return current == gui || current instanceof IGuiContainerOverlay
                && ((IGuiContainerOverlay) current).getFirstScreen() == gui;
    }

    public static void focusNative(BookmarkGrid grid, int groupId, GuiContainer gui, RecipeChainMath math) {
        if (math != null && !math.outputRecipes.isEmpty() && isOpenSource(gui)
                && BookmarkContainerInfo.getBookmarkContainerHandler(gui) != null) {
            ClientTracker.focusPulledTree(grid, groupId, gui);
        }
    }

    public static void pull(BookmarkGrid grid, int groupId, GuiContainer gui) {
        pull(grid, groupId, gui, false);
    }

    public static void pull(BookmarkGrid grid, int groupId, GuiContainer gui, boolean single) {
        BookmarkGroup group = grid == null ? null : grid.getGroup(groupId);
        if (group == null || group.crafting == null || !supports(gui) || !isOpenSource(gui)) return;
        if (Preparation.enabled && PreparationClient.isPreparationScreen(gui)
                && (gui.mc.thePlayer.openContainer != gui.inventorySlots || gui.mc.thePlayer.inventory.getItemStack() != null
                || single && !PreparationClient.supportsBatches())) return;
        CraftableMaterialPull request = new CraftableMaterialPull(grid, groupId, group, gui, single);
        if (!request.chain.outputRecipes.isEmpty()) ClientTracker.focusPulledTree(grid, groupId, gui);
        pending = request;
        if (pending.chain.fluidHandlers().isEmpty()) finish(MachineFluids.EMPTY, false);
    }

    public static void treeChanged(BookmarkGrid grid) {
        if (pending != null && pending.grid == grid) pending = null;
    }

    static Set<String> fluidHandlers() {
        return pending == null ? Collections.emptySet() : pending.chain.fluidHandlers();
    }

    static void finish(MachineFluids fluids, boolean awaitingProbe) {
        CraftableMaterialPull request = pending;
        if (request == null) return;
        Minecraft mc = request.gui.mc;
        if (mc.currentScreen != request.screen || !isOpenSource(request.gui)
                || request.grid.getGroup(request.groupId) != request.group || request.group.crafting == null) {
            pending = null;
            return;
        }
        if (awaitingProbe) return;
        pending = null;
        request.execute(fluids);
    }

    private void execute(MachineFluids fluids) {
        boolean taking = Preparation.enabled && PreparationClient.isPreparationScreen(gui);
        InventoryPlayer inventory = gui.mc.thePlayer.inventory;
        ItemStackAmount held = ItemStackAmount.of(Arrays.asList(inventory.mainInventory));
        ItemStackAmount source = new ItemStackAmount();
        List<FluidStack> nativeSource = new ArrayList<>();
        if (Preparation.enabled) PreparationClient.addStock(taking ? source : held);
        if (!taking) {
            IBookmarkContainerHandler handler = BookmarkContainerInfo.getBookmarkContainerHandler(gui);
            if (handler == null) return;
            boolean read = Preparation.enabled && PreparationClient.readStorageSlots(gui, source);
            boolean terminal = !read && Loader.isModLoaded("appliedenergistics2") && Terminal.read(gui, chain, source, nativeSource);
            if (!read && !terminal) {
                source.addAll(handler.getStorageStacks(gui));
            }
        }
        List<FluidStack> nativeHeld = Preparation.enabled ? PreparationClient.stagedFluids() : Collections.emptyList();
        Batch selection = select(chain, held, source, nativeHeld, nativeSource, fluids, machine,
                taking && single ? inventory.mainInventory : null, inventory.getInventoryStackLimit(),
                taking && PreparationClient.mainInventoryOnly());
        ItemStackAmount materials = selection.materials;
        if (materials.isEmpty() && selection.fluids.isEmpty()) {
            if (taking) PreparationClient.notice("no_batch");
            return;
        }
        boolean sent = taking && single ? PreparationClient.pullBatch(gui, selection)
                : Preparation.enabled && PreparationClient.pull(gui, materials);
        if (!selection.fluids.isEmpty()) sent |= PreparationClient.pullFluids(gui, selection.fluids);
        if (sent) {
            ItemPanels.bookmarkPanel.clearTooltips();
            return;
        }
        if (taking) return;
        List<BookmarkItem> items = new ArrayList<>();
        for (ItemStack stack : materials.values()) items.add(BookmarkItem.of(groupId, stack));
        ItemPanels.bookmarkPanel.pullBookmarkItems(RecipeChainMath.of(items, Collections.emptySet()), false);
    }

    private static final class Terminal {
        static boolean read(GuiContainer gui, MaterialChain chain, ItemStackAmount source, List<FluidStack> nativeSource) {
            ItemRepo repo = TerminalFluidPull.repo(gui);
            if (repo == null) return false;
            Set<Item> types = new HashSet<>();
            for (BookmarkItem input : chain.recipeIngredients) {
                for (ItemStack variant : input.permutations.values()) types.add(variant.getItem());
            }
            for (BookmarkItem result : chain.recipeResults) types.add(result.itemStack.getItem());
            boolean fluids = !chain.fluidHandlers().isEmpty();
            boolean nativeFluids = fluids && Preparation.enabled && PreparationClient.supportsFluids();
            for (Object entry : TerminalFluidPull.entries(repo)) {
                FluidStack fluid = nativeFluids ? TerminalFluidPull.stored(entry) : null;
                if (fluid != null) {
                    if (chain.recipeIngredients.stream().anyMatch(input -> StackInfo.isFluidDisplayItem(input.itemStack)
                            && input.permutations.values().stream().anyMatch(stack -> fluid.isFluidEqual(StackInfo.getFluid(stack))))) {
                        nativeSource.add(fluid);
                    }
                    continue;
                }
                if (!(entry instanceof IAEItemStack)) continue;
                IAEItemStack item = (IAEItemStack) entry;
                if (item.getStackSize() <= 0) continue;
                if (TerminalFluidPull.encoded(item.getItem())) continue;
                if (types.contains(item.getItem())) {
                    source.add(item.getItemStack(), item.getStackSize());
                } else if (fluids) {
                    ItemStack stack = item.getItemStack();
                    if (StackInfo.isFluidContainer(stack)) source.add(stack, item.getStackSize());
                }
            }
            return true;
        }
    }

    public static final class Batch {
        public final RecipeId recipe;
        public final long crafts;
        public final ItemStackAmount materials;
        final List<FluidStack> fluids;
        private final ItemStackAmount batchInputs;
        private final List<FluidStack> nativeInputs;

        Batch(RecipeId recipe, long crafts, ItemStackAmount materials, ItemStackAmount batchInputs) {
            this(recipe, crafts, materials, batchInputs, Collections.emptyList(), Collections.emptyList());
        }

        private Batch(RecipeId recipe, long crafts, ItemStackAmount materials, ItemStackAmount batchInputs,
                List<FluidStack> fluids, List<FluidStack> nativeInputs) {
            this.recipe = recipe;
            this.crafts = crafts;
            this.materials = materials;
            this.batchInputs = batchInputs;
            this.fluids = fluids;
            this.nativeInputs = nativeInputs;
        }

        boolean hasMaterials(ItemStackAmount carried) {
            return batchInputs.values().stream().anyMatch(carried::contains);
        }

        boolean matches(List<ItemStack> items, List<FluidStack> fluids) {
            for (ItemStack input : batchInputs.values()) {
                if (items.stream().anyMatch(item -> item.stackSize > 0 && StockMoves.sameItem(input, item))) return true;
            }
            return fluids.stream().anyMatch(tank -> tank.amount > 0 && nativeInputs.stream().anyMatch(tank::isFluidEqual));
        }
    }

    static ItemStackAmount select(MaterialChain chain, ItemStackAmount player, ItemStackAmount container,
            MachineFluids fluids) {
        return select(chain, player, container, fluids, null, null).materials;
    }

    static Batch select(MaterialChain chain, ItemStackAmount player, ItemStackAmount container,
            MachineFluids fluids, String machine, ItemStack[] inventory) {
        return select(chain, player, container, Collections.emptyList(), Collections.emptyList(), fluids, machine, inventory);
    }

    static Batch select(MaterialChain chain, ItemStackAmount player, ItemStackAmount container, List<FluidStack> heldFluids,
            List<FluidStack> sourceFluids, MachineFluids fluids, String machine, ItemStack[] inventory) {
        return select(chain, player, container, heldFluids, sourceFluids, fluids, machine, inventory, 64, false);
    }

    static Batch select(MaterialChain chain, ItemStackAmount player, ItemStackAmount container, List<FluidStack> heldFluids,
            List<FluidStack> sourceFluids, MachineFluids fluids, String machine, ItemStack[] inventory, int inventoryLimit,
            boolean mainInventoryOnly) {
        if (chain.outputRecipes.isEmpty() || container.isEmpty() && sourceFluids.isEmpty()) {
            return new Batch(null, 0, new ItemStackAmount(), null);
        }
        chain.countStock(player, container.values(), heldFluids, sourceFluids, fluids);

        Map<RecipeId, Long> pending = new LinkedHashMap<>();
        for (BookmarkItem result : chain.recipeResults) {
            if (result.getMultiplier() > 0) {
                pending.putIfAbsent(result.recipeId, result.getMultiplier());
            }
        }
        List<RecipeId> order = new ArrayList<>();
        Set<RecipeId> visited = new HashSet<>();
        for (RecipeId recipe : pending.keySet()) {
            addInDependencyOrder(recipe, chain, pending, visited, order);
        }

        if (inventory != null && order.size() > 1) {
            Map<RecipeId, Integer> depths = withdrawalDepths(chain, order);
            order.sort(Comparator.<RecipeId>comparingInt(depths::get).reversed());
        }
        PhysicalStock stock = new PhysicalStock(chain);
        StackInfo.pauseItemDamageSound(true);
        try {
            for (RecipeId recipe : order) {
                if (machine != null && !machine.equals(recipe.getHandlerName())) continue;
                long crafts = stock.reserve(recipe, pending.get(recipe), inventory, inventoryLimit, mainInventoryOnly);
                if (inventory != null && crafts > 0) {
                    List<FluidStack> nativeInputs = new ArrayList<>();
                    for (BookmarkItem input : chain.inputs(recipe)) {
                        if (!StackInfo.isFluidDisplayItem(input.itemStack)) continue;
                        for (ItemStack variant : input.permutations.values()) nativeInputs.add(StackInfo.getFluid(variant));
                    }
                    return new Batch(recipe, crafts, stock.materials(stock.reserved.amounts, false),
                            stock.materials(stock.reserved.amounts, true), Collections.emptyList(), nativeInputs);
                }
            }
        } finally {
            StackInfo.pauseItemDamageSound(false);
        }
        return new Batch(null, 0, stock.materials(stock.reserved.amounts, false), null, stock.fluidMaterials(),
                Collections.emptyList());
    }

    private static void addInDependencyOrder(RecipeId recipe, MaterialChain chain, Map<RecipeId, Long> pending,
            Set<RecipeId> visited, List<RecipeId> order) {
        if (!visited.add(recipe)) {
            return;
        }
        for (BookmarkItem ingredient : chain.inputs(recipe)) {
            if (ingredient.emptyFactor()) continue;
            BookmarkItem producer = chain.preferredItems.get(ingredient);
            if (producer != null && pending.containsKey(producer.recipeId)) {
                addInDependencyOrder(producer.recipeId, chain, pending, visited, order);
            }
        }
        order.add(recipe);
    }

    private static Map<RecipeId, Integer> withdrawalDepths(MaterialChain chain, List<RecipeId> order) {
        Map<RecipeId, Integer> depth = new HashMap<>();
        for (RecipeId recipe : order) depth.put(recipe, 0);
        for (int i = order.size() - 1; i >= 0; i--) {
            RecipeId recipe = order.get(i);
            int next = depth.get(recipe) + 1;
            for (BookmarkItem input : chain.inputs(recipe)) {
                BookmarkItem producer = chain.preferredItems.get(input);
                if (!input.emptyFactor() && producer != null && !recipe.equals(producer.recipeId)
                        && depth.containsKey(producer.recipeId)) depth.merge(producer.recipeId, next, Math::max);
            }
        }
        return depth;
    }

    static final class PhysicalStock extends MaterialChain {
        private Reservation reserved = new Reservation(Collections.emptyMap(), Collections.emptyList(), Collections.emptyList(),
                Collections.emptySet());
        private final Set<BookmarkItem> setups = new HashSet<>();
        private boolean missing;
        private Match evaluating;

        PhysicalStock(MaterialChain chain) {
            super(chain);
        }

        PhysicalStock(ItemStackAmount inventory, Map<RecipeId, List<BookmarkItem>> inputs) {
            super(Collections.emptyList(), Collections.emptySet());
            countStock(inventory, Collections.emptyList(), MachineFluids.EMPTY);
            ingredientsByRecipe.putAll(inputs);
        }

        static final class Match {
            boolean complete;
            int kinds;
            final List<Double> ratios = new ArrayList<>();

            double score(long planned) {
                int matched = ratios.size();
                if (matched == 0) return 0;
                // Compare every input against the same number of whole crafts.
                double rounds = complete ? Math.max(1, Math.min(planned, Math.floor(Collections.min(ratios)))) : 1;
                double quantities = 0;
                for (double ratio : ratios) quantities += Math.min(ratio, rounds) / Math.max(ratio, rounds);
                return (matched + quantities) * matched / kinds;
            }
        }

        Match match(RecipeId recipe) {
            Match result = new Match();
            evaluating = result;
            try {
                result.complete = !inputs(recipe).isEmpty() && tryReserve(recipe, 1);
                return result;
            } finally {
                evaluating = null;
            }
        }

        private ItemStackAmount materials(Map<BookmarkItem, Long> amounts, boolean includeCarried) {
            ItemStackAmount result = new ItemStackAmount();
            for (BookmarkItem item : initialItems) {
                if (item instanceof NativeFluid) continue;
                long amount = amounts.getOrDefault(item, 0L);
                if ((includeCarried || item.groupId != ON_HAND) && amount > 0) result.add(item.getItemStack(amount));
            }
            return result;
        }

        private List<FluidStack> fluidMaterials() {
            List<FluidStack> result = new ArrayList<>();
            for (BookmarkItem item : initialItems) {
                if (!(item instanceof NativeFluid) || item.groupId == ON_HAND) continue;
                long amount = reserved.amounts.getOrDefault(item, 0L);
                if (amount > 0) result.add(new FluidStack(((NativeFluid) item).fluid, (int) amount));
            }
            return result;
        }

        long reserve(RecipeId recipe, long crafts, ItemStack[] inventory, int inventoryLimit, boolean mainInventoryOnly) {
            // Aggregate pulls keep earlier reservations. Single pulls also check backpack space.
            Reservation best = null;
            long low = 0;
            long high = crafts;
            long count = crafts;
            while (low < high) {
                if (!tryReserve(recipe, count)
                        || inventory != null && !StockMoves.fits(inventory, materials(requiredAmount, false).values(),
                                inventoryLimit, mainInventoryOnly)) {
                    high = count - 1;
                } else {
                    low = count;
                    best = new Reservation(new HashMap<>(requiredAmount), new ArrayList<>(containerItemsInventory),
                            new ArrayList<>(reservedFluids), new HashSet<>(setups));
                }
                count = high - (high - low) / 2;
            }
            if (best == null || inventory != null && materials(best.amounts, false).isEmpty()) return 0;
            reserved = best;
            return low;
        }

        private boolean tryReserve(RecipeId recipe, long crafts) {
            requiredAmount.clear();
            requiredAmount.putAll(reserved.amounts);
            containerItemsInventory.clear();
            for (ItemStack tool : reserved.tools) {
                containerItemsInventory.add(tool.copy());
            }
            reservedFluids.clear();
            reservedFluids.addAll(reserved.fluids);
            setups.clear();
            setups.addAll(reserved.setups);
            missing = false;
            prepareIngredients(recipe, crafts, Collections.emptyList());
            if (missing || evaluating != null) return !missing;
            for (BookmarkItem setup : reusable(recipe)) {
                if (setups.stream().anyMatch(item -> item.containsItems(setup))) continue;
                boolean found = false;
                for (BookmarkItem item : initialItems) {
                    long used = requiredAmount.getOrDefault(item, 0L);
                    long reservedWhole = item.getStackSize(used) * item.fluidCellAmount;
                    if (item.getAmount() - reservedWhole < item.fluidCellAmount || !item.containsItems(setup)) continue;
                    requiredAmount.put(item, reservedWhole + item.fluidCellAmount);
                    setups.add(item);
                    found = true;
                    break;
                }
                if (!found) return false;
            }
            return true;
        }

        @Override
        protected void calculateSuitableRecipe(BookmarkItem input, long crafts, List<RecipeId> visited) {
            if (!missing || evaluating != null) super.calculateSuitableRecipe(input, crafts, visited);
        }

        @Override
        protected long addRequiredAmount(BookmarkItem item, long amount, long maximum, List<ItemStack> containers) {
            return item.type == BookmarkItemType.ITEM ? super.addRequiredAmount(item, amount, maximum, containers) : amount;
        }

        @Override
        protected void calculationStepTrigger(BookmarkItem ingredient, BookmarkItem producer, long requested,
                long containers, long inventory, long outstanding, long produced) {
            missing |= outstanding > 0;
            if (evaluating == null || requested <= 0) return;
            evaluating.kinds++;
            long held = requested - outstanding;
            if (held <= 0) return;
            for (BookmarkItem item : initialItems) {
                if (item.containsItems(ingredient)) {
                    long used = requiredAmount.getOrDefault(item, 0L);
                    if (StackInfo.isFluidDisplayItem(ingredient.itemStack)) {
                        held += Math.max(0L, item.getAmount() - used);
                    } else {
                        long count = item.getStackSize() - item.getStackSize(used);
                        held += Math.max(0L, count) * ingredient.fluidCellAmount;
                    }
                }
            }
            evaluating.ratios.add((double) held / requested);
        }
    }

    private static final class Reservation {
        final Map<BookmarkItem, Long> amounts;
        final List<ItemStack> tools;
        final List<MachineFluids.Withdrawal> fluids;
        final Set<BookmarkItem> setups;

        Reservation(Map<BookmarkItem, Long> amounts, List<ItemStack> tools, List<MachineFluids.Withdrawal> fluids,
                Set<BookmarkItem> setups) {
            this.amounts = amounts;
            this.tools = tools;
            this.fluids = fluids;
            this.setups = setups;
        }
    }
}
