package cr.chromapie.neikit.preparation;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.function.Predicate;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.ContainerChest;
import net.minecraft.inventory.IInventory;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;

import appeng.api.storage.data.IAEItemStack;
import appeng.container.implementations.ContainerMEMonitorable;
import appeng.container.implementations.ContainerSkyChest;
import appeng.util.Platform;
import appeng.util.item.AEItemStack;
import cpw.mods.fml.common.Loader;

final class PreparationSources {
    private PreparationSources() {}

    static boolean supports(Container container, String handler) {
        switch (handler) {
            case "codechicken.nei.DefaultBookmarkContainerHandler":
                return isChest(container);
            case "appeng.integration.modules.NEIHelpers.NEIAEBookmarkContainerHandler":
                return Loader.isModLoaded("appliedenergistics2") && Ae2.isSkyChest(container);
            case "appeng.integration.modules.NEIHelpers.NEIAETerminalBookmarkContainerHandler":
            case "com.github.vfyjxf.nee.nei.NEETerminalBookmarkContainerHandler":
                return Loader.isModLoaded("appliedenergistics2") && Ae2.isTerminal(container);
            case "tconstruct.plugins.nei.NEITConstructBookmarkContainerHandler":
                return TinkersAccess.INSTANCE != null && TinkersAccess.INSTANCE.container.isInstance(container);
            case "com.zerofall.ezstorage.nei.EZStorageBookmarkContainerHandler":
            case "dev.domenic.ezstorage.neibookmarks.nei.EZStorageBookmarkContainerHandler":
                return EZAccess.INSTANCE != null && EZAccess.INSTANCE.container.isInstance(container);
            case "com.hepdd.toms_storage.nei.TerminalBookmarkContainerHandler":
                return Loader.isModLoaded("tomsstorage") && TomsAccess.INSTANCE != null
                        && TomsAccess.INSTANCE.container.isInstance(container);
            default:
                return false;
        }
    }

    static void pull(EntityPlayerMP player, Container container, PullPriority priority, Iterable<ItemStack> items) {
        if (container instanceof PreparationContainer) {
            if (priority != PullPriority.PLAYER_ONLY || player.inventory.getItemStack() != null
                    || !container.canInteractWith(player) || !container.isPlayerNotUsingContainer(player)) return;
            PreparationStock stock = ((PreparationContainer) container).stock;
            stock.transferToPlayer(player, items);
            container.detectAndSendChanges();
            stock.sync(player);
            return;
        }
        Source source = source(player, container);
        if (source == null || !container.canInteractWith(player) || !container.isPlayerNotUsingContainer(player)) return;
        PreparationStock stock = PreparationStock.of(player);
        for (ItemStack request : items) {
            int stageRoom = priority == PullPriority.PLAYER_ONLY ? 0 : stock.room(request);
            int playerRoom = StockMoves.playerRoom(player.inventory, request);
            int amount = Math.min(request.stackSize, stageRoom + playerRoom);
            if (amount <= 0) continue;
            ItemStack moved = source.extract(request, amount);
            if (moved == null || moved.stackSize <= 0) continue;
            if (priority == PullPriority.PLAYER_FIRST) StockMoves.putInPlayer(player.inventory, moved);
            if (moved.stackSize > 0 && priority != PullPriority.PLAYER_ONLY) {
                int before = moved.stackSize;
                stock.store(moved);
                stock.noteStored(before - moved.stackSize);
            }
            if (moved.stackSize > 0) StockMoves.giveOrDrop(player, moved);
        }
        container.detectAndSendChanges();
        stock.sync(player);
    }

    static Predicate<Slot> storageSlots(Container container) {
        if (isChest(container) || Loader.isModLoaded("appliedenergistics2") && Ae2.isSkyChest(container)) {
            return slot -> !(slot.inventory instanceof InventoryPlayer);
        }
        if (container.getClass().getName().startsWith("tconstruct.") && TinkersAccess.INSTANCE != null
                && TinkersAccess.INSTANCE.container.isInstance(container)) {
            IInventory attached = TinkersAccess.INSTANCE.attached(container);
            return slot -> attached != null && slot.inventory == attached;
        }
        return null;
    }

    private static Source source(EntityPlayerMP player, Container container) {
        Predicate<Slot> slots = storageSlots(container);
        if (slots != null) return (stack, count) -> takeFromSlots(player, container, slots, stack, count);
        if (Loader.isModLoaded("appliedenergistics2") && Ae2.isTerminal(container)) {
            return (stack, count) -> Ae2.take(container, stack, count);
        }
        if (container.getClass().getName().startsWith("com.zerofall.ezstorage.") && EZAccess.INSTANCE != null
                && EZAccess.INSTANCE.container.isInstance(container)) {
            return (stack, count) -> EZAccess.INSTANCE.take(container, stack, count);
        }
        if (Loader.isModLoaded("tomsstorage") && TomsAccess.INSTANCE != null
                && TomsAccess.INSTANCE.container.isInstance(container)) {
            return (stack, count) -> TomsAccess.INSTANCE.take(container, stack, count);
        }
        return null;
    }

    private static boolean isChest(Container container) {
        String name = container.getClass().getName();
        return container instanceof ContainerChest || name.equals("cpw.mods.ironchest.ContainerIronChest")
                // Et Futurum's GuiBarrel uses this container on both sides, not ContainerChest.
                || name.equals("ganymedes01.etfuturum.inventory.ContainerChestGeneric")
                || name.equals("wanion.avaritiaddons.block.chest.compressed.ContainerCompressedChest");
    }

    private static ItemStack takeFromSlots(EntityPlayerMP player, Container container, Predicate<Slot> source,
            ItemStack request, int count) {
        ItemStack pulled = null;
        for (Object entry : container.inventorySlots) {
            Slot slot = (Slot) entry;
            if (!source.test(slot) || !StockMoves.sameItem(request, slot.getStack()) || !slot.canTakeStack(player)) continue;
            ItemStack removed = slot.decrStackSize(count);
            if (removed != null) {
                count -= removed.stackSize;
                slot.onPickupFromSlot(player, removed);
                if (pulled == null) pulled = removed.copy();
                else pulled.stackSize += removed.stackSize;
            }
            if (count <= 0) break;
        }
        return pulled;
    }

    @FunctionalInterface
    private interface Source {
        ItemStack extract(ItemStack stack, int count);
    }

    private static final class Ae2 {
        static boolean isTerminal(Container container) {
            return container instanceof ContainerMEMonitorable;
        }

        static boolean isSkyChest(Container container) {
            return container instanceof ContainerSkyChest;
        }

        static ItemStack take(Container container, ItemStack stack, int count) {
            ContainerMEMonitorable terminal = (ContainerMEMonitorable) container;
            if (terminal.getItemMonitor() == null) return null;
            IAEItemStack request = AEItemStack.create(StockMoves.copyWithCount(stack, count));
            IAEItemStack extracted = Platform.poweredExtraction(terminal.getPowerSource(), terminal.getItemMonitor(),
                    request, terminal.getActionSource());
            return extracted == null ? null : extracted.getItemStack();
        }
    }

    private static final class TinkersAccess {
        static final TinkersAccess INSTANCE = load();
        final Class<?> container;
        final Field logic;
        final Method firstInventory;

        private TinkersAccess() throws ReflectiveOperationException {
            container = Class.forName("tconstruct.tools.inventory.CraftingStationContainer");
            logic = container.getField("logic");
            firstInventory = logic.getType().getMethod("getFirstInventory");
        }

        private static TinkersAccess load() {
            try {
                return new TinkersAccess();
            } catch (ReflectiveOperationException e) {
                return null;
            }
        }

        IInventory attached(Container openContainer) {
            try {
                return (IInventory) firstInventory.invoke(logic.get(openContainer));
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("Cannot read the crafting station's attached inventory", e);
            }
        }
    }

    private static final class EZAccess {
        static final EZAccess INSTANCE = load();
        final Class<?> container;
        final Field inventory;
        final Method indexOf;
        final Method extract;
        final Method publish;

        private EZAccess() throws ReflectiveOperationException {
            container = Class.forName("com.zerofall.ezstorage.container.ContainerStorageCore");
            inventory = container.getField("inventory");
            Class<?> storage = inventory.getType();
            indexOf = storage.getMethod("getIndexOf", ItemStack.class);
            extract = storage.getMethod("getItemStackAt", int.class, int.class);
            publish = Class.forName("com.zerofall.ezstorage.util.EZInventoryManager").getMethod("sendToClients", storage);
        }

        private static EZAccess load() {
            try {
                return new EZAccess();
            } catch (ReflectiveOperationException e) {
                return null;
            }
        }

        ItemStack take(Container openContainer, ItemStack requested, int amount) {
            try {
                Object storage = inventory.get(openContainer);
                if (storage == null) return null;
                int index = (Integer) indexOf.invoke(storage, requested);
                if (index < 0) return null;
                ItemStack stack = (ItemStack) extract.invoke(storage, index, amount);
                if (stack != null) publish.invoke(null, storage);
                return stack;
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("EZ Storage bookmark extraction failed", e);
            }
        }
    }

    private static final class TomsAccess {
        static final TomsAccess INSTANCE = load();
        final Class<?> container;
        final Constructor<?> storedStack;
        final Method terminal;
        final Method pull;
        final Method actualStack;

        private TomsAccess() throws ReflectiveOperationException {
            container = Class.forName("com.hepdd.toms_storage.gui.ContainerStorageTerminal");
            Class<?> stored = Class.forName("com.hepdd.toms_storage.StoredItemStack");
            storedStack = stored.getConstructor(ItemStack.class);
            terminal = container.getMethod("getTerminal");
            pull = terminal.getReturnType().getMethod("pullStack", stored, long.class);
            actualStack = stored.getMethod("getActualStack");
        }

        private static TomsAccess load() {
            try {
                return new TomsAccess();
            } catch (ReflectiveOperationException e) {
                return null;
            }
        }

        ItemStack take(Container openContainer, ItemStack stack, int count) {
            try {
                Object extracted = pull.invoke(terminal.invoke(openContainer), storedStack.newInstance(stack), (long) count);
                return extracted == null ? null : (ItemStack) actualStack.invoke(extracted);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("Tom's Storage bookmark extraction failed", e);
            }
        }
    }
}
