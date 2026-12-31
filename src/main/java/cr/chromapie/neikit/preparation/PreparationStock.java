package cr.chromapie.neikit.preparation;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.inventory.InventoryBasic;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.ChatComponentTranslation;
import net.minecraft.world.World;
import net.minecraftforge.common.IExtendedEntityProperties;
import net.minecraftforge.common.util.Constants.NBT;
import net.minecraftforge.event.entity.EntityEvent;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.oredict.OreDictionary;

import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.PlayerEvent.PlayerLoggedOutEvent;
import cpw.mods.fml.common.gameevent.TickEvent;

final class PreparationStock implements IExtendedEntityProperties {
    private static final String KEY = "neikit.preparation";
    private static final String ME_KEY = "MeNetwork";
    static final int CHESTS = 32;
    static final int CHEST_SIZE = 27;
    static final int PAGE_SIZE = 54;
    static final int SIZE = CHESTS * CHEST_SIZE;
    private static final int FLUID_PER_SLOT = 64_000;

    final InventoryBasic expansion = new InventoryBasic("neikit.preparation.chests", false, 1) {
        @Override
        public int getInventoryStackLimit() {
            return CHESTS;
        }

        @Override
        public void markDirty() {
            super.markDirty();
            revision++;
        }
    };
    final InventoryBasic items = new InventoryBasic(KEY, false, SIZE) {
        @Override
        public boolean isItemValidForSlot(int index, ItemStack stack) {
            return false;
        }

        @Override
        public void markDirty() {
            super.markDirty();
            revision++;
        }
    };
    long revision;
    private long sentRevision = -1;
    private long countedRevision = -1;
    private int occupied;
    private int sentCapacity;
    private boolean subscribed;
    private boolean mainInventoryOnly;
    private boolean versioned;
    private long stockVersion;
    private boolean resetSync = true;
    private ItemStack[] syncedSlots;
    private int storedNotice;
    private final List<FluidStack> fluids = new ArrayList<>();
    private boolean fluidSubscribed;
    private List<FluidStack> sentFluids;
    NBTTagCompound meSelection;
    MeConnection meConnection;

    private void clearMe() {
        if (meConnection != null) meConnection.clearWatch();
        meConnection = null;
    }

    static PreparationStock of(EntityPlayer player) {
        return (PreparationStock) player.getExtendedProperties(KEY);
    }

    static boolean isChest(ItemStack stack) {
        return stack != null && stack.getItem() == Item.getItemFromBlock(Blocks.chest) && stack.getItemDamage() == 0;
    }

    int capacity() {
        ItemStack chest = expansion.getStackInSlot(0);
        return chest == null ? 0 : chest.stackSize * CHEST_SIZE;
    }

    int used() {
        if (countedRevision != revision) {
            occupied = 0;
            for (int slot = 0; slot < SIZE; slot++) {
                if (items.getStackInSlot(slot) != null) occupied++;
            }
            for (FluidStack fluid : fluids) occupied += fluidSlots(fluid.amount);
            countedRevision = revision;
        }
        return occupied;
    }

    ItemStack[] slots() {
        ItemStack[] slots = new ItemStack[SIZE];
        for (int i = 0; i < SIZE; i++) slots[i] = items.getStackInSlot(i);
        return slots;
    }

    private static int fluidSlots(int amount) {
        return 1 + (amount - 1) / FLUID_PER_SLOT;
    }

    List<FluidStack> fluids() {
        return new ArrayList<>(fluids);
    }

    int fluidAmount(FluidStack fluid) {
        for (FluidStack stored : fluids) if (stored.isFluidEqual(fluid)) return stored.amount;
        return 0;
    }

    int fluidRoom(FluidStack fluid) {
        int amount = fluidAmount(fluid);
        int unused = amount == 0 ? 0 : fluidSlots(amount) * FLUID_PER_SLOT - amount;
        return Math.max(0, capacity() - used()) * FLUID_PER_SLOT + unused;
    }

    void changeFluid(FluidStack fluid, int delta) {
        if (delta == 0) return;
        int index = 0;
        while (index < fluids.size() && !fluids.get(index).isFluidEqual(fluid)) index++;
        int total = (index == fluids.size() ? 0 : fluids.get(index).amount) + delta;
        if (total < 0 || delta > 0 && delta > fluidRoom(fluid)) throw new IllegalArgumentException("Invalid fluid transfer");
        if (total == 0) fluids.remove(index);
        else if (index == fluids.size()) fluids.add(new FluidStack(fluid, total));
        else fluids.set(index, new FluidStack(fluid, total));
        revision++;
    }

    boolean replaceFluids(List<FluidStack> expected, List<FluidStack> replacement) {
        if (!sameFluids(expected, fluids)) return false;
        if (!sameFluids(fluids, replacement)) {
            fluids.clear();
            for (FluidStack fluid : replacement) if (fluid != null) fluids.add(fluid.copy());
            revision++;
        }
        return true;
    }

    static boolean sameFluids(List<FluidStack> left, List<FluidStack> right) {
        if (left.size() != right.size()) return false;
        for (int i = 0; i < left.size(); i++) {
            if (left.get(i) == null ? right.get(i) != null : !left.get(i).isFluidStackIdentical(right.get(i))) return false;
        }
        return true;
    }

    void subscribeFluids(EntityPlayerMP player) {
        fluidSubscribed = true;
        sentFluids = fluids();
        PreparationFluidNetwork.sync(player, sentFluids);
    }

    boolean fluidSubscribed() {
        return fluidSubscribed;
    }

    int room(ItemStack stack) {
        int limit = StockMoves.limit(stack);
        int room = Math.max(0, capacity() - used()) * limit;
        for (int i = 0; i < SIZE; i++) {
            ItemStack current = items.getStackInSlot(i);
            if (StockMoves.sameItem(stack, current)) room += Math.max(0, limit - current.stackSize);
        }
        return room;
    }

    void store(ItemStack remainder) {
        int free = capacity() - used();
        int limit = StockMoves.limit(remainder);
        for (int i = 0; i < SIZE && remainder.stackSize > 0; i++) {
            ItemStack current = items.getStackInSlot(i);
            if (StockMoves.sameItem(remainder, current) && current.stackSize < limit) {
                int count = Math.min(limit - current.stackSize, remainder.stackSize);
                items.setInventorySlotContents(i, StockMoves.copyWithCount(current, current.stackSize + count));
                remainder.stackSize -= count;
            }
        }
        for (int i = 0; i < SIZE && free > 0 && remainder.stackSize > 0; i++) {
            if (items.getStackInSlot(i) == null) {
                items.setInventorySlotContents(i, remainder.splitStack(Math.min(limit, remainder.stackSize)));
                free--;
            }
        }
    }

    int deposit(InventoryPlayer inventory, int[] counts, ItemStack[] expected) {
        if (inventory.mainInventory.length < StockMoves.PLAYER_STORAGE_SLOTS
                || counts.length != StockMoves.MAIN_INVENTORY_SLOTS || expected.length != counts.length) return -1;
        for (int i = 0; i < counts.length; i++) {
            if (counts[i] == 0) continue;
            ItemStack stack = inventory.mainInventory[StockMoves.HOTBAR_SLOTS + i];
            if (stack == null || counts[i] < 0 || counts[i] > stack.stackSize
                    || !ItemStack.areItemStacksEqual(stack, expected[i])) return -1;
        }
        int moved = 0;
        for (int i = 0; i < counts.length; i++) {
            if (counts[i] == 0) continue;
            int slot = StockMoves.HOTBAR_SLOTS + i;
            ItemStack stack = inventory.mainInventory[slot];
            ItemStack remainder = StockMoves.copyWithCount(stack, counts[i]);
            store(remainder);
            int accepted = counts[i] - remainder.stackSize;
            if (accepted == 0) continue;
            inventory.mainInventory[slot] = accepted == stack.stackSize ? null
                    : StockMoves.copyWithCount(stack, stack.stackSize - accepted);
            moved += accepted;
        }
        if (moved > 0) inventory.markDirty();
        return moved;
    }

    void transferToPlayer(EntityPlayer player, boolean dropOverflow) {
        boolean mainOnly = !dropOverflow && mainInventoryOnly;
        for (int i = 0; i < SIZE; i++) transferSlotToPlayer(player, i, Integer.MAX_VALUE, mainOnly, dropOverflow);
    }

    boolean transferBatch(EntityPlayer player, List<ItemStack> requests) {
        ItemStack[] inventory = player.inventory.mainInventory.clone();
        ItemStack[] available = slots();
        if (!planBatch(available, inventory, player.inventory.getInventoryStackLimit(), requests, mainInventoryOnly)) {
            return false;
        }
        for (int i = 0; i < available.length; i++) {
            if (available[i] != items.getStackInSlot(i)) items.setInventorySlotContents(i, available[i]);
        }
        System.arraycopy(inventory, 0, player.inventory.mainInventory, 0, inventory.length);
        player.inventory.markDirty();
        return true;
    }

    static boolean planBatch(ItemStack[] available, ItemStack[] inventory, int limit, List<ItemStack> requests) {
        return planBatch(available, inventory, limit, requests, false);
    }

    // Both arrays are snapshots. Replace stacks so a failed batch can be discarded intact.
    static boolean planBatch(ItemStack[] available, ItemStack[] inventory, int limit, List<ItemStack> requests,
            boolean mainInventoryOnly) {
        for (ItemStack request : requests) {
            if (request.stackSize <= 0 || !StockMoves.storeInPlayer(inventory, request, limit, mainInventoryOnly)) return false;
            int remaining = request.stackSize;
            for (int i = 0; i < available.length && remaining > 0; i++) {
                ItemStack stack = available[i];
                if (!StockMoves.sameItem(request, stack)) continue;
                int count = Math.min(stack.stackSize, remaining);
                remaining -= count;
                available[i] = count == stack.stackSize ? null : StockMoves.copyWithCount(stack, stack.stackSize - count);
            }
            if (remaining != 0) return false;
        }
        return !requests.isEmpty();
    }

    void transferToPlayer(EntityPlayer player, Iterable<ItemStack> requests) {
        for (ItemStack request : requests) {
            int room = StockMoves.playerRoom(player.inventory.mainInventory, request,
                    player.inventory.getInventoryStackLimit(), mainInventoryOnly);
            int remaining = Math.min(request.stackSize, room);
            for (int i = 0; i < SIZE && remaining > 0; i++) {
                if (StockMoves.sameItem(request, items.getStackInSlot(i))) {
                    remaining -= transferSlotToPlayer(player, i, remaining, mainInventoryOnly, false);
                }
            }
        }
    }

    private int transferSlotToPlayer(EntityPlayer player, int index, int limit, boolean mainOnly, boolean dropOverflow) {
        ItemStack current = items.getStackInSlot(index);
        if (current == null) return 0;
        int count = Math.min(limit, current.stackSize);
        ItemStack remainder = StockMoves.copyWithCount(current, count);
        StockMoves.putInPlayer(player.inventory, remainder, mainOnly);
        if (dropOverflow && remainder.stackSize > 0 && StockMoves.dropOverflow(player, remainder)) {
            remainder.stackSize = 0;
        }
        int moved = count - remainder.stackSize;
        if (moved > 0) items.decrStackSize(index, moved);
        return moved;
    }

    int takeSlice(EntityPlayer player, int index, ItemStack expected, int amount, int mode, int button) {
        ItemStack current = items.getStackInSlot(index);
        if (expected == null || !ItemStack.areItemStacksEqual(current, expected) || amount <= 0
                || amount > current.stackSize || amount > StockMoves.limit(current)) return 0;
        ItemStack held = player.inventory.getItemStack();
        if (mode == 0) {
            if (button < 0 || button > 1) return 0;
            if (held == null) {
                int count = button == 0 ? amount : (amount + 1) / 2;
                player.inventory.setItemStack(items.decrStackSize(index, count));
                return count;
            }
            if (StockMoves.sameItem(held, current) && held.stackSize + amount <= StockMoves.limit(held)) {
                items.decrStackSize(index, amount);
                held.stackSize += amount;
                return amount;
            }
            return 0;
        }
        if (mode == 6) {
            if (!StockMoves.sameItem(held, current)) return 0;
            int count = Math.min(amount, StockMoves.limit(held) - held.stackSize);
            if (count <= 0) return 0;
            items.decrStackSize(index, count);
            held.stackSize += count;
            return count;
        }
        if (held != null) return 0;
        if (mode == 1) return transferSlotToPlayer(player, index, amount, mainInventoryOnly, false);
        if (mode == 2 && button >= 0 && button < StockMoves.HOTBAR_SLOTS) {
            ItemStack hotbar = player.inventory.getStackInSlot(button);
            if (hotbar == null) {
                player.inventory.setInventorySlotContents(button, items.decrStackSize(index, amount));
                return amount;
            } else if (StockMoves.sameItem(hotbar, current)) {
                int count = Math.min(amount, StockMoves.limit(hotbar) - hotbar.stackSize);
                if (count <= 0) return 0;
                items.decrStackSize(index, count);
                player.inventory.setInventorySlotContents(button, StockMoves.copyWithCount(hotbar, hotbar.stackSize + count));
                return count;
            }
        }
        if (mode == 4 && (button == 0 || button == 1)) {
            int count = button == 0 ? 1 : amount;
            if (StockMoves.dropOverflow(player, StockMoves.copyWithCount(current, count))) {
                items.decrStackSize(index, count);
                return count;
            }
        }
        return 0;
    }

    void noteStored(int amount) {
        storedNotice += amount;
    }

    void notifyPlayer(EntityPlayerMP player) {
        if (storedNotice > 0) {
            player.addChatMessage(new ChatComponentTranslation(storedNotice == 1
                    ? "neikit.preparation.added.one" : "neikit.preparation.added", storedNotice));
            storedNotice = 0;
        }
    }

    void subscribe(EntityPlayerMP player) {
        subscribe(player, null);
    }

    void subscribe(EntityPlayerMP player, Boolean mainOnly) {
        subscribed = true;
        sentRevision = -1;
        resetSync = true;
        versioned = mainOnly != null;
        mainInventoryOnly = Boolean.TRUE.equals(mainOnly);
        sync(player);
    }

    boolean hasStockVersion(long expected) {
        return versioned && sentRevision == revision && expected != 0 && expected == stockVersion;
    }

    boolean subscribed() {
        return subscribed;
    }

    ItemStack takeIngredient(InventoryCrafting grid, int index, ItemStack template, IRecipe recipe,
            ItemStack output, World world) {
        if (used() == 0) return null;
        for (int i = 0; i < SIZE; i++) {
            if (StockMoves.sameItem(items.getStackInSlot(i), template)) return items.decrStackSize(i, 1);
        }

        // Check alternatives against the server's recipe, including output metadata and NBT.
        int[] ores = OreDictionary.getOreIDs(template);
        ItemStack original = grid.getStackInSlot(index);
        try {
            for (int i = 0; i < SIZE; i++) {
                ItemStack item = items.getStackInSlot(i);
                if (item == null || item.getItem() != template.getItem() && !sharesOre(item, ores)) continue;
                grid.setInventorySlotContents(index, StockMoves.copyWithCount(item, 1));
                if (recipe.matches(grid, world) && ItemStack.areItemStacksEqual(output, recipe.getCraftingResult(grid))) {
                    return items.decrStackSize(i, 1);
                }
            }
            return null;
        } finally {
            grid.setInventorySlotContents(index, original);
        }
    }

    private static boolean sharesOre(ItemStack item, int[] ores) {
        if (ores.length == 0) return false;
        for (int id : OreDictionary.getOreIDs(item)) {
            for (int ore : ores) if (id == ore) return true;
        }
        return false;
    }

    void sync(EntityPlayerMP player) {
        if (!subscribed || sentRevision == revision) return;
        sentRevision = revision;
        if (fluidSubscribed && (sentFluids == null || !sameFluids(sentFluids, fluids))) {
            sentFluids = fluids();
            PreparationFluidNetwork.sync(player, sentFluids);
        }
        if (syncedSlots == null) syncedSlots = new ItemStack[SIZE];
        if (resetSync) Arrays.fill(syncedSlots, null);
        List<PreparationNetwork.SlotUpdate> changes = new ArrayList<>();
        for (int i = 0; i < SIZE; i++) {
            ItemStack stack = items.getStackInSlot(i);
            if (!ItemStack.areItemStacksEqual(stack, syncedSlots[i])) {
                ItemStack snapshot = ItemStack.copyItemStack(stack);
                syncedSlots[i] = snapshot;
                changes.add(new PreparationNetwork.SlotUpdate(i, snapshot));
            }
        }
        int capacity = capacity();
        if (!versioned && !resetSync && sentCapacity == capacity && changes.isEmpty()) return;
        PreparationNetwork.sendStock(player, capacity, changes, resetSync, versioned ? ++stockVersion : 0);
        sentCapacity = capacity;
        resetSync = false;
    }

    @Override
    public void init(Entity entity, World world) {}

    @Override
    public void saveNBTData(NBTTagCompound root) {
        NBTTagCompound saved = new NBTTagCompound();
        ItemStack chest = expansion.getStackInSlot(0);
        if (chest != null) saved.setTag("Chests", chest.writeToNBT(new NBTTagCompound()));
        NBTTagList list = new NBTTagList();
        for (int i = 0; i < SIZE; i++) {
            ItemStack stack = items.getStackInSlot(i);
            if (stack == null) continue;
            NBTTagCompound entry = stack.writeToNBT(new NBTTagCompound());
            entry.setShort("Slot", (short) i);
            list.appendTag(entry);
        }
        saved.setTag("Items", list);
        NBTTagList tanks = new NBTTagList();
        for (FluidStack fluid : fluids) tanks.appendTag(fluid.writeToNBT(new NBTTagCompound()));
        saved.setTag("Fluids", tanks);
        if (meSelection != null) saved.setTag(ME_KEY, meSelection.copy());
        root.setTag(KEY, saved);
    }

    @Override
    public void loadNBTData(NBTTagCompound root) {
        NBTTagCompound saved = root.getCompoundTag(KEY);
        meSelection = saved.hasKey(ME_KEY, NBT.TAG_COMPOUND) ? saved.getCompoundTag(ME_KEY) : null;
        ItemStack chest = ItemStack.loadItemStackFromNBT(saved.getCompoundTag("Chests"));
        if (isChest(chest) && chest.stackSize > 0) expansion.setInventorySlotContents(0, chest);
        NBTTagList list = saved.getTagList("Items", NBT.TAG_COMPOUND);
        for (int i = 0; i < list.tagCount(); i++) {
            NBTTagCompound entry = list.getCompoundTagAt(i);
            int slot = entry.getShort("Slot");
            ItemStack stack = ItemStack.loadItemStackFromNBT(entry);
            if (slot >= 0 && slot < SIZE && stack != null && stack.stackSize > 0) {
                items.setInventorySlotContents(slot, stack);
            }
        }
        fluids.clear();
        NBTTagList tanks = saved.getTagList("Fluids", NBT.TAG_COMPOUND);
        for (int i = 0; i < Math.min(SIZE, tanks.tagCount()); i++) {
            FluidStack fluid = FluidStack.loadFluidStackFromNBT(tanks.getCompoundTagAt(i));
            if (fluid != null && fluid.amount > 0) changeFluid(fluid, Math.min(fluid.amount, fluidRoom(fluid)));
        }
    }

    public static final class Events {
        @SubscribeEvent
        public void attach(EntityEvent.EntityConstructing event) {
            if (event.entity instanceof EntityPlayer && event.entity.getExtendedProperties(KEY) == null) {
                event.entity.registerExtendedProperties(KEY, new PreparationStock());
            }
        }

        @SubscribeEvent
        public void clonePlayer(net.minecraftforge.event.entity.player.PlayerEvent.Clone event) {
            if (event.entityPlayer.worldObj.isRemote) return;
            PreparationStock previous = of(event.original);
            PreparationStock replacement = of(event.entityPlayer);
            if (replacement != previous) {
                NBTTagCompound saved = new NBTTagCompound();
                previous.saveNBTData(saved);
                replacement.loadNBTData(saved);
                replacement.subscribed = previous.subscribed;
                replacement.mainInventoryOnly = previous.mainInventoryOnly;
                replacement.versioned = previous.versioned;
                replacement.stockVersion = previous.stockVersion;
                replacement.fluidSubscribed = previous.fluidSubscribed;
            }
            if (previous.meConnection != null) {
                MeConnection connection = previous.meConnection;
                previous.clearMe();
                MeConnection.of(replacement).resume(connection);
            }
        }

        @SubscribeEvent
        public void logout(PlayerLoggedOutEvent event) {
            PreparationStock stock = of(event.player);
            if (stock != null) stock.clearMe();
        }

        @SubscribeEvent
        public void tick(TickEvent.PlayerTickEvent event) {
            if (event.phase == TickEvent.Phase.END && event.player instanceof EntityPlayerMP) {
                EntityPlayerMP player = (EntityPlayerMP) event.player;
                PreparationStock stock = of(player);
                stock.sync(player);
                if (stock.meConnection != null) stock.meConnection.tick(player);
                stock.notifyPlayer(player);
            }
        }
    }
}
