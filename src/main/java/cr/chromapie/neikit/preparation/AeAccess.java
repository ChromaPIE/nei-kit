package cr.chromapie.neikit.preparation;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.fluids.FluidStack;

import appeng.api.AEApi;
import appeng.api.config.Actionable;
import appeng.api.config.PowerMultiplier;
import appeng.api.config.SecurityPermissions;
import appeng.api.features.IWirelessTermHandler;
import appeng.api.implementations.guiobjects.IPortableCell;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.networking.energy.IEnergyGrid;
import appeng.api.networking.energy.IEnergySource;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.networking.security.IActionHost;
import appeng.api.networking.security.ISecurityGrid;
import appeng.api.networking.security.PlayerSource;
import appeng.api.networking.storage.IStorageGrid;
import appeng.api.parts.IPart;
import appeng.api.storage.IMEMonitor;
import appeng.api.storage.IStorageMonitorable;
import appeng.api.storage.data.IAEFluidStack;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.util.DimensionalCoord;
import appeng.container.implementations.ContainerMEMonitorable;
import appeng.helpers.WirelessTerminalGuiObject;
import appeng.tile.networking.TileCableBus;
import appeng.util.Platform;
import appeng.util.item.AEFluidStack;
import appeng.util.item.AEItemStack;
import cpw.mods.fml.common.Loader;

final class AeAccess {
    private final IStorageMonitorable storage;
    private final IEnergySource power;
    private final BaseActionSource source;
    final Link link;

    private AeAccess(Link link, IStorageMonitorable storage, IEnergySource power, BaseActionSource source) {
        this.link = link;
        this.storage = storage;
        this.power = power;
        this.source = source;
    }

    static AeAccess terminal(EntityPlayerMP player, Container open) {
        if (!Loader.isModLoaded("appliedenergistics2") || !(open instanceof ContainerMEMonitorable)
                || player.openContainer != open || !player.isEntityAlive()
                || !open.canInteractWith(player) || !open.isPlayerNotUsingContainer(player)) return null;
        ContainerMEMonitorable terminal = (ContainerMEMonitorable) open;
        Object host = terminal.getTarget();
        if (!(host instanceof IStorageMonitorable) || terminal.getPowerSource() == null) return null;
        if (host instanceof IPortableCell) {
            IPortableCell cell = (IPortableCell) host;
            if (Platform.getItemFromPlayerInventoryBySlotIndex(player, cell.getInventorySlot()) != cell.getItemStack()) return null;
        }
        if (host instanceof WirelessTerminalGuiObject) {
            WirelessTerminalGuiObject wireless = (WirelessTerminalGuiObject) host;
            IGrid grid = wireless.getGrid();
            if (grid == null) return null;
            Link link = new Link(grid, null, null, wireless.getInventorySlot(), null);
            return link.check(player, SecurityPermissions.EXTRACT) ? link.wireless(player, link.wirelessSlot) : null;
        }
        Link link = null;
        if (host instanceof IActionHost) {
            IGridNode node = ((IActionHost) host).getActionableNode();
            if (node == null || !node.isActive() || node.getGrid() == null) return null;
            link = new Link(node.getGrid(), (IActionHost) host, node.getGridBlock().getLocation(), Integer.MIN_VALUE,
                    EntangledAccess.capture(player, open));
            if ((link.remote == null && !link.reachable(player)) || !link.check(player, SecurityPermissions.EXTRACT)) return null;
        }
        if (!powered(terminal.getPowerSource())) return null;
        return new AeAccess(link, (IStorageMonitorable) host, terminal.getPowerSource(), terminal.getActionSource());
    }

    private static boolean powered(IEnergySource source) {
        return source.extractAEPower(1, Actionable.SIMULATE, PowerMultiplier.CONFIG) >= 0.9;
    }

    ItemStack take(ItemStack item, int amount) {
        IMEMonitor<IAEItemStack> monitor = storage.getItemInventory();
        if (monitor == null) return null;
        IAEItemStack request = AEItemStack.create(StockMoves.copyWithCount(item, amount));
        IAEItemStack extracted = Platform.poweredExtraction(power, monitor, request, source);
        return extracted == null ? null : extracted.getItemStack();
    }

    int take(FluidStack fluid, int amount) {
        IMEMonitor<IAEFluidStack> monitor = storage.getFluidInventory();
        if (monitor == null) return 0;
        IAEFluidStack request = fluidRequest(fluid, amount);
        if (request == null) return 0;
        IAEFluidStack extracted = Platform.poweredExtraction(power, monitor, request, source);
        return extracted == null ? 0 : (int) extracted.getStackSize();
    }

    long available(ItemStack item, long amount) {
        IMEMonitor<IAEItemStack> monitor = storage.getItemInventory();
        if (monitor == null) return 0;
        IAEItemStack request = AEItemStack.create(StockMoves.copyWithCount(item, 1));
        IAEItemStack found = monitor.extractItems(request.setStackSize(amount), Actionable.SIMULATE, source);
        return found == null ? 0 : found.getStackSize();
    }

    long available(FluidStack fluid, long amount) {
        IMEMonitor<IAEFluidStack> monitor = storage.getFluidInventory();
        if (monitor == null) return 0;
        IAEFluidStack request = fluidRequest(fluid, amount);
        if (request == null) return 0;
        IAEFluidStack found = monitor.extractItems(request, Actionable.SIMULATE, source);
        return found == null ? 0 : found.getStackSize();
    }

    int put(FluidStack fluid, int amount) {
        IMEMonitor<IAEFluidStack> monitor = storage.getFluidInventory();
        if (monitor == null) return 0;
        IAEFluidStack request = fluidRequest(fluid, amount);
        if (request == null) return 0;
        IAEFluidStack left = Platform.poweredInsert(power, monitor, request, source);
        return amount - (left == null ? 0 : (int) left.getStackSize());
    }

    private static IAEFluidStack fluidRequest(FluidStack fluid, long amount) {
        IAEFluidStack request = AEFluidStack.create(new FluidStack(fluid, (int) Math.min(amount, Integer.MAX_VALUE)));
        if (fluid.tag != null && !fluid.isFluidEqual(request.getFluidStack())) return null;
        return request.setStackSize(amount);
    }

    static final class Link {
        private final IGrid grid;
        private final IActionHost terminal;
        private final DimensionalCoord location;
        private final int wirelessSlot;
        final EntangledAccess remote;
        String failure = "me_range";

        Link(IGrid grid, IActionHost terminal, DimensionalCoord location, int wirelessSlot, EntangledAccess remote) {
            this.grid = grid;
            this.terminal = terminal;
            this.location = location;
            this.wirelessSlot = wirelessSlot;
            this.remote = remote;
        }

        private boolean permitted(EntityPlayerMP player, SecurityPermissions permission) {
            ISecurityGrid security = grid.getCache(ISecurityGrid.class);
            return security != null && security.hasPermission(player, permission);
        }

        void checkRemoteLease(EntityPlayerMP player) {
            if (remote == null || !remote.hasLease() || player.ticksExisted % 20 != 0) return;
            IGridNode node = terminal.getActionableNode();
            if (node == null || node.getGrid() != grid || !permitted(player, SecurityPermissions.EXTRACT)
                    || !remote.valid(player)) remote.release();
        }

        private boolean check(EntityPlayerMP player, SecurityPermissions permission) {
            if (!permitted(player, permission)) {
                failure = "me_permission";
                return false;
            }
            IEnergyGrid energy = grid.getCache(IEnergyGrid.class);
            if (energy == null || !energy.isNetworkPowered()) {
                failure = "me_power";
                return false;
            }
            return true;
        }

        private boolean reachable(EntityPlayerMP player) {
            if (location == null || location.getWorld() != player.worldObj
                    || player.getDistanceSq(location.x + .5, location.y + .5, location.z + .5) > 64
                    || !player.worldObj.blockExists(location.x, location.y, location.z)) return false;
            TileEntity tile = player.worldObj.getTileEntity(location.x, location.y, location.z);
            if (tile == null || tile.isInvalid()) return false;
            if (tile == terminal) return !(tile instanceof IInventory) || ((IInventory) tile).isUseableByPlayer(player);
            if (!(terminal instanceof IPart)) return false;
            for (ForgeDirection side : ForgeDirection.VALID_DIRECTIONS) {
                IPart part = tile instanceof TileCableBus ? ((TileCableBus) tile).getPart(side) : Platform.getPartFromTE(tile, side);
                if (part == terminal) return true;
            }
            return false;
        }

        AeAccess open(EntityPlayerMP player, SecurityPermissions permission) {
            if (!player.isEntityAlive() || !check(player, permission)) return null;
            failure = "me_range";
            if (reachable(player) || remote != null && remote.valid(player)) {
                IGridNode node = terminal.getActionableNode();
                if (node == null || node.getGrid() != grid) failure = "me_network";
                else if (!node.isActive() || !powered(grid.getCache(IEnergyGrid.class))) failure = "me_power";
                else return access(player, terminal, grid.getCache(IEnergyGrid.class));
            }
            if (wirelessSlot != Integer.MIN_VALUE) {
                AeAccess access = wireless(player, wirelessSlot);
                if (access != null) return access;
            }
            for (int i = 0; i < player.inventory.mainInventory.length; i++) {
                if (i == wirelessSlot) continue;
                AeAccess access = wireless(player, i);
                if (access != null) return access;
            }
            return null;
        }

        private AeAccess wireless(EntityPlayerMP player, int slot) {
            ItemStack item = Platform.getItemFromPlayerInventoryBySlotIndex(player, slot);
            if (item == null) return null;
            IWirelessTermHandler handler = AEApi.instance().registries().wireless().getWirelessTerminalHandler(item);
            if (handler == null) return null;
            WirelessTerminalGuiObject wireless = new WirelessTerminalGuiObject(handler, item, player, player.worldObj, slot, 0, 0);
            if (wireless.getGrid() != grid) {
                if (wireless.getGrid() != null && failure.equals("me_range")) failure = "me_network";
                return null;
            }
            if (!wireless.rangeCheck()) return null;
            IGridNode node = wireless.getActionableNode();
            if (node == null || !node.isActive() || node.getGrid() != grid || !powered(wireless)) {
                failure = "me_power";
                return null;
            }
            return access(player, wireless, wireless);
        }

        private AeAccess access(EntityPlayerMP player, IActionHost via, IEnergySource energy) {
            IStorageGrid storage = grid.getCache(IStorageGrid.class);
            return storage == null ? null : new AeAccess(this, storage, energy, new PlayerSource(player, via));
        }
    }
}
