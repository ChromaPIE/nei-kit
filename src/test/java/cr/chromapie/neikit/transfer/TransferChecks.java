package cr.chromapie.neikit.transfer;

import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;

import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.network.PacketBuffer;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.ItemFluidContainer;

import cr.chromapie.neikit.transfer.MachineRecipe.FluidInput;
import cr.chromapie.neikit.transfer.MachineRecipe.Ingredient;
import cr.chromapie.neikit.transfer.TransferPlanner.Capacity;
import cr.chromapie.neikit.transfer.TransferPlanner.Stock;
import io.netty.buffer.Unpooled;

public final class TransferChecks {
    private static int checks;
    private static final ItemFluidContainer CELL = new ItemFluidContainer(0, 8000);
    private static final Capacity BASIC = new Capacity() {
        @Override public int limit(int slot, ItemStack stack) { return stack.getMaxStackSize(); }
        @Override public int tankLimit(int slot, FluidStack fluid, FluidStack[] tanks) { return 2000; }
    };

    private TransferChecks() {}

    public static void run() throws IOException {
        Item.itemRegistry.addObject(23101, "neikit:transfer_cell", CELL);
        CELL.setMaxStackSize(1);
        items();
        overlappingInputs();
        reusableToolSwitch();
        fluids();
        multiblock();
        ordered();
        packet();
        System.out.println(checks + " machine transfer checks passed");
    }

    private static void items() {
        MachineRecipe recipe = new MachineRecipe();
        recipe.inputs.add(input(3, Items.iron_ingot));
        Stock stock = new Stock(new ItemStack[] {iron(4)}, new ItemStack[] {iron(1)}, new ItemStack[] {iron(5)},
                new ItemStack[] {iron(64), null});
        Stock next = plan(recipe, stock, 1);
        check(next.crafts == 2 && next.inputs[0].stackSize == 6, "Add one batch including partial inputs");
        check(next.outputs[0] == null && next.staged[0].stackSize == 4 && next.player[0].stackSize == 64,
                "Reuse output, then preparation stock, before inventory");
        check(stock.inputs[0].stackSize == 4 && stock.outputs[0].stackSize == 1 && stock.staged[0].stackSize == 5,
                "Planning does not mutate the machine or stock");
        next = plan(recipe, stock, 0);
        check(next.inputs[0].stackSize == 63 && next.crafts == 21, "Max fill stops at a whole craft");
        stock.inputs[0] = iron(63);
        check(plan(recipe, stock, 1) == null, "Full inputs leave the output alone");
        stock.inputs[0] = new ItemStack(Items.gold_ingot);
        stock.player[1] = iron(1);
        TransferPlanner planner = new TransferPlanner(recipe, null, stock, BASIC);
        check(planner.plan(1, false) == null && planner.failure == TransferPlanner.Failure.NO_ROOM,
                "Reject unrelated inputs without return space");
        stock.player[1] = null;
        next = plan(recipe, stock, 1);
        check(next.player[1].getItem() == Items.gold_ingot, "Return a foreign input to inventory");
        recipe.inputs.add(input(0, Items.stick));
        check(plan(recipe, stock, 1) == null, "A missing physical tool prevents a partial load");
        ItemStack mold = new ItemStack(Items.stick, 0);
        check(new TransferPlanner(recipe, mold, stock, BASIC).plan(1, false) != null, "Selected virtual mold uses no physical slot");
        stock = stock(2, iron(15), new ItemStack(Items.stick, 4));
        next = plan(recipe, stock, 0);
        check(next.crafts == 5 && next.player[1].stackSize == 3, "Load one tool for five crafts");
        recipe.special = input(1, Items.diamond);
        stock.special = new ItemStack(Items.diamond, 2);
        check(plan(recipe, stock, 0).crafts == 2, "The special slot independently limits crafts");
        recipe = new MachineRecipe();
        recipe.inputs.add(input(64, Items.iron_ingot));
        recipe.inputs.add(input(40, Items.iron_ingot));
        next = plan(recipe, stock(2, iron(64), iron(40)), 0);
        check(next.inputs[0].stackSize == 64 && next.inputs[1].stackSize == 40, "Split repeated items across slots");
        recipe.inputs.clear();
        recipe.inputs.add(new Ingredient(Arrays.asList(iron(1), new ItemStack(Items.gold_ingot)), 1, -1));
        recipe.inputs.add(input(1, Items.iron_ingot));
        check(plan(recipe, stock(2, iron(1), new ItemStack(Items.gold_ingot)), 1) != null, "Reserve exact inputs first");
    }

    private static void overlappingInputs() {
        ItemStack a = iron(1), b = new ItemStack(Items.gold_ingot);
        ItemStack c = new ItemStack(Items.diamond), d = new ItemStack(Items.coal);
        MachineRecipe recipe = new MachineRecipe();
        recipe.inputs.add(new Ingredient(Arrays.asList(a, b), 1, -1));
        recipe.inputs.add(new Ingredient(Arrays.asList(a, c), 1, -1));
        recipe.inputs.add(new Ingredient(Arrays.asList(a, d), 1, -1));
        recipe.inputs.add(new Ingredient(Arrays.asList(c, d), 1, -1));
        for (ItemStack[] available : new ItemStack[][] {{a, b, c, d}, {b, a, c, d}}) {
            TransferPlanner planner = new TransferPlanner(recipe, null, stock(4, available), BASIC);
            Stock next = planner.plan(1, true);
            check(next != null && next.crafts == 1 && next.moved == 4 && planner.assess().complete,
                    "AB, AC, AD and CD can be filled in either inventory order");
            Stock loaded = new Stock(available, new ItemStack[0], new ItemStack[0], new ItemStack[0]);
            check(new TransferPlanner(recipe, null, loaded, BASIC).currentCrafts() == 1,
                    "Installed overlapping choices cover the same craft in either slot order");
        }
        check(new TransferPlanner(recipe, null, stock(4, a, c, d), BASIC).plan(1, true) == null,
                "Overlapping choices cannot reuse a consumed item");
    }

    private static void reusableToolSwitch() {
        MachineRecipe recipe = new MachineRecipe();
        recipe.inputs.add(input(0, Items.emerald));
        recipe.inputs.add(input(1, Items.iron_ingot));
        Capacity capacity = new Capacity() {
            @Override public int limit(int slot, ItemStack stack) { return stack.getMaxStackSize(); }
            @Override public int coverLimit(int slot, ItemStack stack) { return 1; }
            @Override public boolean reusableItem(int slot, ItemStack stack) { return stack.getItem() == Items.diamond; }
            @Override public boolean keepUnrelated() { return true; }
        };
        Stock previous = stock(2, new ItemStack(Items.coal, 64));
        previous.inputs[0] = new ItemStack(Items.diamond);
        previous.inputs[1] = iron(4);
        previous.cover = new ItemStack[] {new ItemStack(Items.emerald)};
        Stock next = new TransferPlanner(recipe, null, previous, capacity).plan(4, true);
        check(next != null && next.crafts == 4
                        && ItemStack.areItemStacksEqual(next.inputs[0], new ItemStack(Items.emerald))
                        && ItemStack.areItemStacksEqual(next.inputs[1], iron(4)),
                "A recipe switch loads one physical tool for four crafts");
        check(ItemStack.areItemStacksEqual(next.cover[0], new ItemStack(Items.diamond))
                        && ItemStack.areItemStacksEqual(next.player[0], new ItemStack(Items.coal, 64)),
                "The replaced tool occupies the freed cover slot when the player inventory is full");
    }

    private static void fluids() {
        MachineRecipe recipe = new MachineRecipe();
        recipe.fluids.add(new FluidInput(water(144), -1));
        Stock stock = stock(0, cell(900), cell(100));
        stock.tanks = new FluidStack[] {water(20)};
        stock.outputTank = water(10);
        Stock next = plan(recipe, stock, 1);
        check(next.tanks[0].amount == 144 && next.outputTank == null, "Credit both tanks");
        check(CELL.getFluid(next.player[1]) == null && CELL.getFluid(next.player[0]).amount == 886,
                "Drain the smallest cell and part of the other");
        check(CELL.getFluid(stock.player[1]).amount == 100 && CELL.getFluid(stock.player[0]).amount == 900,
                "Simulated draining preserves the source NBT");
        check(!MachineRecipe.matches(cell(400), cell(100)) && !MachineRecipe.matches(new ItemStack(CELL), cell(100)),
                "Empty and filled cells require matching NBT");
        stock = stock(0, new ItemStack(Items.water_bucket));
        stock.tanks = new FluidStack[] {null};
        next = plan(recipe, stock, 1);
        check(next.tanks[0].amount == 1000 && next.player[0].getItem() == Items.bucket, "Use a whole bucket and return it");
        stock.tanks[0] = water(1800);
        check(plan(recipe, stock, 1) == null, "Never discard a whole container's surplus");
        FluidStack lava = new FluidStack(FluidRegistry.LAVA, 300);
        stock.tanks[0] = lava;
        TransferPlanner planner = new TransferPlanner(recipe, null, stock, BASIC);
        check(planner.plan(1, false) == null && planner.failure == TransferPlanner.Failure.OTHER_FLUID, "Block mismatched tanks");
        stock.tanks = new FluidStack[] {lava, null, water(100)};
        next = plan(recipe, stock, 1);
        check(next.tanks[0] == lava && next.tanks[1] == null && next.tanks[2].amount == 1100,
                "Prefer the partly filled hatch over an empty hatch");
        recipe.fluids.add(new FluidInput(lava, -1));
        check(plan(recipe, stock, 1).crafts == 1, "A second recipe fluid can come from another installed tank");
        recipe.fluids.clear();
        recipe.addFluid(water(50), -1);
        recipe.addFluid(water(150), -1);
        stock = stock(1, cell(100));
        stock.tanks = new FluidStack[] {water(100)};
        next = plan(recipe, stock, 1);
        check(next.tanks[0].amount == 200 && CELL.getFluid(next.player[0]) == null,
                "Repeated fluid inputs share the existing tank volume once");
        MachineRecipe nativeRecipe = new MachineRecipe();
        nativeRecipe.addFluid(water(1500), -1);
        Stock nativeStock = stock(0);
        nativeStock.tanks = new FluidStack[] {water(500)};
        nativeStock.stagedFluids = new FluidStack[] {water(1000)};
        next = plan(nativeRecipe, nativeStock, 1);
        check(next != null && next.tanks[0].amount == 1500 && next.stagedFluids[0] == null
                        && nativeStock.tanks[0].amount == 500 && nativeStock.stagedFluids[0].amount == 1000,
                "Plan the exact 1000 mB from staged native fluid without a container");
        nativeStock.tanks[0] = lava;
        check(plan(nativeRecipe, nativeStock, 1) == null && nativeStock.stagedFluids[0].amount == 1000
                        && nativeStock.tanks[0] == lava, "Keep native stock intact when the tank has an incompatible fluid");
        recipe.inputs.add(input(1, Items.water_bucket));
        stock = stock(1, new ItemStack(Items.water_bucket));
        stock.tanks = new FluidStack[1];
        check(plan(recipe, stock, 1) == null, "One bucket cannot be spent twice");
    }

    private static void multiblock() {
        Capacity ports = new Capacity() {
            @Override public int limit(int slot, ItemStack stack) { return stack.getMaxStackSize(); }
            @Override public int tankLimit(int slot, FluidStack fluid, FluidStack[] tanks) { return 32000; }
            @Override public boolean keepUnrelated() { return true; }
        };
        MachineRecipe recipe = new MachineRecipe();
        recipe.inputs.add(input(2, Items.iron_ingot));
        recipe.addFluid(water(144), -1);
        recipe.circuit = 3;
        Stock bus = stock(2, iron(6));
        bus.tanks = new FluidStack[] {water(576)};
        Stock next = new TransferPlanner(recipe, null, bus, ports).plan(2, true);
        check(next.crafts == 2 && next.inputs[0].stackSize == 4 && next.tanks[0] == bus.tanks[0],
                "An input bus uses the fluid in the selected group's hatch without a carried container");
        TransferPlanner loaded = new TransferPlanner(recipe, null, next, ports);
        check(loaded.plan(1, true).moved == 0 && loaded.plan(1, false).inputs[0].stackSize == 6,
                "A configured task can start with the existing batches while manual transfer still adds one");
        bus.inputs[0] = iron(2);
        next = new TransferPlanner(recipe, null, bus, ports).plan(2, true);
        check(next.inputs[0].stackSize == 4 && next.player[0].stackSize == 4, "Auto crafting counts an existing batch once");
        Stock dual = stock(9, iron(6), cell(1600));
        FluidStack lava = new FluidStack(FluidRegistry.LAVA, 28500);
        dual.tanks = new FluidStack[] {null, null, lava};
        next = new TransferPlanner(recipe, null, dual, ports).plan(3, true);
        check(next.inputs[0].stackSize == 6 && next.tanks[0].amount == 432 && next.tanks[2] == lava
                && CELL.getFluid(next.player[1]).amount == 1168, "A dual input hatch fills an empty tank from a large cell");
        dual.tanks[1] = water(200);
        next = new TransferPlanner(recipe, null, dual, ports).plan(3, true);
        check(next.tanks[0] == null && next.tanks[1].amount == 432 && CELL.getFluid(next.player[1]).amount == 1368,
                "The dual hatch tops up the matching tank first");
        ItemFluidContainer whole = new ItemFluidContainer(0, 1000) {
            @Override
            public FluidStack drain(ItemStack stack, int amount, boolean doDrain) {
                return amount < 1000 ? null : super.drain(stack, amount, doDrain);
            }
        };
        ItemStack sealed = new ItemStack(whole);
        whole.fill(sealed, water(1000), true);
        dual = stock(9, iron(2), sealed);
        dual.tanks = new FluidStack[3];
        next = new TransferPlanner(recipe, null, dual, ports).plan(1, true);
        check(next.tanks[0].amount == 1000 && whole.getFluid(next.player[1]) == null && whole.getFluid(sealed).amount == 1000,
                "A container requiring a full drain supplies one batch and keeps its surplus in the hatch");
    }

    private static void ordered() {
        MachineRecipe recipe = new MachineRecipe();
        recipe.inputs.add(new Ingredient(Collections.singletonList(iron(1)), 2, 1));
        recipe.fluids.add(new FluidInput(water(500), 0));
        Capacity line = new Capacity() {
            @Override public int limit(int slot, ItemStack stack) { return 64; }
            @Override public int tankLimit(int slot, FluidStack fluid, FluidStack[] tanks) { return 2000; }
            @Override public int itemLane(int slot) { return slot; }
            @Override public int tankLane(int slot) { return slot; }
            @Override public boolean keepUnrelated() { return true; }
        };
        Stock stock = stock(2, iron(2), cell(500));
        stock.inputs[0] = iron(32);
        stock.tanks = new FluidStack[] {null, water(750)};
        Stock next = new TransferPlanner(recipe, null, stock, line).plan(1, false);
        check(next.inputs[0].stackSize == 32 && next.inputs[1].stackSize == 2, "Only the requested bus receives the input");
        check(next.tanks[0].amount == 500 && next.tanks[1].amount == 750, "Only the requested tank counts");
        recipe.addFluid(water(500), 1);
        check(recipe.fluids.size() == 2, "The same fluid can occupy separate assembly line positions");
        stock.inputs[1] = new ItemStack(Items.diamond);
        check(new TransferPlanner(recipe, null, stock, line).plan(1, false) == null, "An occupied lane cannot spill into a sibling bus");
    }

    private static void packet() throws IOException {
        MachineRecipe recipe = new MachineRecipe();
        recipe.circuit = 12;
        recipe.inputs.add(input(0, Items.stick));
        recipe.special = input(1, Items.diamond);
        recipe.fluids.add(new FluidInput(water(144), -1));
        PacketBuffer buffer = new PacketBuffer(Unpooled.buffer());
        try {
            recipe.write(buffer);
            MachineRecipe copy = MachineRecipe.read(buffer);
            check(copy.circuit == 12 && copy.inputs.get(0).amount == 0 && copy.special.amount == 1
                    && copy.fluids.get(0).fluid.isFluidStackIdentical(water(144)) && !buffer.isReadable(),
                    "Transfer recipe round trip");
        } finally {
            buffer.release();
        }
    }

    private static Ingredient input(int count, Item item) {
        return new Ingredient(Collections.singletonList(new ItemStack(item)), count, -1);
    }

    private static Stock plan(MachineRecipe recipe, Stock stock, int crafts) {
        return new TransferPlanner(recipe, null, stock, BASIC).plan(crafts, false);
    }

    private static Stock stock(int slots, ItemStack... items) {
        return new Stock(new ItemStack[slots], new ItemStack[0], new ItemStack[0], items);
    }

    private static ItemStack iron(int count) { return new ItemStack(Items.iron_ingot, count); }
    private static FluidStack water(int amount) { return new FluidStack(FluidRegistry.WATER, amount); }

    private static ItemStack cell(int amount) {
        ItemStack stack = new ItemStack(CELL);
        CELL.fill(stack, water(amount), true);
        return stack;
    }

    private static void check(boolean result, String message) {
        if (!result) throw new AssertionError(message);
        checks++;
    }
}
