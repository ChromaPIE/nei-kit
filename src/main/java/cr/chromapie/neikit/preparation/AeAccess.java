package cr.chromapie.neikit.preparation;

import java.lang.ref.WeakReference;
import java.util.UUID;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.Container;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.MathHelper;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.Vec3;
import net.minecraft.world.World;
import net.minecraftforge.common.ForgeHooks;
import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.event.ForgeEventFactory;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.fluids.FluidStack;

import appeng.api.AEApi;
import appeng.api.config.Actionable;
import appeng.api.config.PowerMultiplier;
import appeng.api.config.SecurityPermissions;
import appeng.api.features.IWirelessTermHandler;
import appeng.api.implementations.guiobjects.IPortableCell;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridHost;
import appeng.api.networking.IGridNode;
import appeng.api.networking.energy.IEnergyGrid;
import appeng.api.networking.energy.IEnergySource;
import appeng.api.networking.pathing.IPathingGrid;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.networking.security.IActionHost;
import appeng.api.networking.security.ISecurityGrid;
import appeng.api.networking.security.PlayerSource;
import appeng.api.networking.storage.IStorageGrid;
import appeng.api.parts.IPart;
import appeng.api.parts.SelectedPart;
import appeng.api.storage.IMEMonitor;
import appeng.api.storage.IStorageMonitorable;
import appeng.api.storage.data.IAEFluidStack;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.util.DimensionalCoord;
import appeng.container.implementations.ContainerMEMonitorable;
import appeng.helpers.WirelessTerminalGuiObject;
import appeng.util.Platform;
import appeng.util.item.AEFluidStack;
import appeng.util.item.AEItemStack;
import cpw.mods.fml.common.eventhandler.Event;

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

    static Open terminal(EntityPlayerMP player, Container open) {
        if (!(open instanceof ContainerMEMonitorable) || player.openContainer != open || !player.isEntityAlive()
                || !open.canInteractWith(player) || !open.isPlayerNotUsingContainer(player)
                || !ForgeHooks.canInteractWith(player, open)) return new Open("me_terminal");
        ContainerMEMonitorable terminal = (ContainerMEMonitorable) open;
        Object host = terminal.getTarget();
        IEnergySource power = terminal.getPowerSource();
        if (!(host instanceof IStorageMonitorable) || power == null) return new Open("me_terminal");
        if (host instanceof IPortableCell) {
            IPortableCell cell = (IPortableCell) host;
            if (Platform.getItemFromPlayerInventoryBySlotIndex(player, cell.getInventorySlot()) != cell.getItemStack()) {
                return new Open("me_terminal");
            }
        }
        if (host instanceof WirelessTerminalGuiObject) return wireless(player, (WirelessTerminalGuiObject) host);
        Link link = null;
        if (host instanceof IActionHost) {
            IGridNode node = ((IActionHost) host).getActionableNode();
            IGrid grid = node == null ? null : node.getGrid();
            if (grid == null) return new Open("me_network");
            if (!EntangledAccess.canUse(player, open, reachable(player, host, node))) return new Open("me_range");
            String failure = check(grid, player, SecurityPermissions.EXTRACT);
            if (!failure.isEmpty()) return new Open(failure);
            if (!node.isActive()) return new Open("me_power");
            link = new Link(grid);
        }
        if (!powered(power)) return new Open("me_power");
        return new Open(new AeAccess(link, (IStorageMonitorable) host, power, terminal.getActionSource()));
    }

    private static Open wireless(EntityPlayerMP player, WirelessTerminalGuiObject terminal) {
        ItemStack item = terminal.getItemStack();
        IWirelessTermHandler handler = AEApi.instance().registries().wireless().getWirelessTerminalHandler(item);
        if (handler == null) return new Open("me_terminal");
        WirelessTerminalGuiObject current = new WirelessTerminalGuiObject(handler, item, player, player.worldObj,
                terminal.getInventorySlot(), 0, 0);
        IGrid grid = current.getGrid();
        if (grid == null || grid != terminal.getGrid()) return new Open("me_network");
        String failure = check(grid, player, SecurityPermissions.EXTRACT);
        if (!failure.isEmpty()) return new Open(failure);
        if (!current.rangeCheck()) return new Open("me_range");
        IGridNode node = current.getActionableNode();
        if (node == null || node.getGrid() != grid) return new Open("me_network");
        if (!node.isActive() || !powered(current)) return new Open("me_power");
        return new Open(new AeAccess(new Link(grid), current, current, new PlayerSource(player, current)));
    }

    private static boolean reachable(EntityPlayerMP player, Object host, IGridNode node) {
        DimensionalCoord location = node.getGridBlock().getLocation();
        World world = player.worldObj;
        if (location == null || location.getWorld() != world
                || player.getDistanceSq(location.x + .5, location.y + .5, location.z + .5) > 64
                || !world.blockExists(location.x, location.y, location.z)
                || !world.canMineBlock(player, location.x, location.y, location.z)) return false;
        TileEntity tile = world.getTileEntity(location.x, location.y, location.z);
        if (tile == null || tile.isInvalid()) return false;
        if (tile == host) return true;
        if (!(host instanceof IPart)) return false;
        for (ForgeDirection side : ForgeDirection.VALID_DIRECTIONS) {
            if (Platform.getPartFromTE(tile, side) == host) return true;
        }
        return false;
    }

    static Open target(EntityPlayerMP player) {
        if (!player.isEntityAlive()) return new Open("me_terminal");
        World world = player.worldObj;
        double reach = player.theItemInWorldManager.getBlockReachDistance();
        if (!Double.isFinite(reach) || reach <= 0) return new Open("me_range");
        Vec3 eyes = Vec3.createVectorHelper(player.posX, player.posY + player.getEyeHeight(), player.posZ);
        Vec3 look = player.getLook(1);
        Vec3 end = eyes.addVector(look.xCoord * reach, look.yCoord * reach, look.zCoord * reach);
        if (!world.checkChunksExist(MathHelper.floor_double(Math.min(eyes.xCoord, end.xCoord)), 0,
                MathHelper.floor_double(Math.min(eyes.zCoord, end.zCoord)),
                MathHelper.floor_double(Math.max(eyes.xCoord, end.xCoord)), 0,
                MathHelper.floor_double(Math.max(eyes.zCoord, end.zCoord)))) return new Open("me_range");
        MovingObjectPosition hit = world.rayTraceBlocks(eyes, end);
        if (hit == null || hit.typeOfHit != MovingObjectPosition.MovingObjectType.BLOCK) return new Open("me_range");
        int x = hit.blockX, y = hit.blockY, z = hit.blockZ;
        if (!world.blockExists(x, y, z)) return new Open("me_range");
        if (!world.canMineBlock(player, x, y, z)) return new Open("me_permission");
        PlayerInteractEvent interact = ForgeEventFactory.onPlayerInteract(player, PlayerInteractEvent.Action.RIGHT_CLICK_BLOCK,
                x, y, z, hit.sideHit, world);
        if (interact.isCanceled() || interact.useBlock == Event.Result.DENY) return new Open("me_permission");
        if (!world.blockExists(x, y, z)) return new Open("me_range");
        TileEntity tile = world.getTileEntity(x, y, z);
        if (tile == null || tile.isInvalid()) return new Open("me_terminal");
        SelectedPart part = Platform.selectPartFromTE(tile, hit.hitVec.addVector(-x, -y, -z));
        IGridNode node;
        if (part != null) {
            node = part.part == null ? null : part.part.getGridNode();
        } else {
            node = tile instanceof IGridHost ? ((IGridHost) tile).getGridNode(ForgeDirection.getOrientation(hit.sideHit)) : null;
        }
        IGrid grid = node == null ? null : node.getGrid();
        return grid == null ? new Open("me_terminal") : new Link(grid).open(player, SecurityPermissions.EXTRACT);
    }

    private static String check(IGrid grid, EntityPlayerMP player, SecurityPermissions permission) {
        if (!player.isEntityAlive() || grid == null || grid.isEmpty() || grid.getCache(IStorageGrid.class) == null) {
            return "me_network";
        }
        ISecurityGrid security = grid.getCache(ISecurityGrid.class);
        if (security == null || !security.hasPermission(player, permission)) return "me_permission";
        IEnergyGrid energy = grid.getCache(IEnergyGrid.class);
        IPathingGrid pathing = grid.getCache(IPathingGrid.class);
        if (energy == null || !energy.isNetworkPowered() || pathing != null && pathing.isNetworkBooting() || !powered(energy)) {
            return "me_power";
        }
        return "";
    }

    private static boolean powered(IEnergySource source) {
        return source.extractAEPower(1, Actionable.SIMULATE, PowerMultiplier.CONFIG) >= 0.9;
    }

    IMEMonitor<IAEItemStack> items() {
        return storage.getItemInventory();
    }

    IMEMonitor<IAEFluidStack> fluids() {
        return storage.getFluidInventory();
    }

    ItemStack take(ItemStack item, int amount) {
        IMEMonitor<IAEItemStack> monitor = items();
        if (monitor == null) return null;
        IAEItemStack request = AEItemStack.create(StockMoves.copyWithCount(item, amount));
        IAEItemStack extracted = Platform.poweredExtraction(power, monitor, request, source);
        return extracted == null ? null : extracted.getItemStack();
    }

    int take(FluidStack fluid, int amount) {
        IMEMonitor<IAEFluidStack> monitor = fluids();
        if (monitor == null) return 0;
        IAEFluidStack request = fluidRequest(fluid, amount);
        if (request == null) return 0;
        IAEFluidStack extracted = Platform.poweredExtraction(power, monitor, request, source);
        return extracted == null ? 0 : (int) extracted.getStackSize();
    }

    long available(ItemStack item, long amount) {
        IMEMonitor<IAEItemStack> monitor = items();
        if (monitor == null) return 0;
        IAEItemStack request = AEItemStack.create(StockMoves.copyWithCount(item, 1));
        IAEItemStack found = monitor.extractItems(request.setStackSize(amount), Actionable.SIMULATE, source);
        return found == null ? 0 : found.getStackSize();
    }

    long available(FluidStack fluid, long amount) {
        IMEMonitor<IAEFluidStack> monitor = fluids();
        if (monitor == null) return 0;
        IAEFluidStack request = fluidRequest(fluid, amount);
        if (request == null) return 0;
        IAEFluidStack found = monitor.extractItems(request, Actionable.SIMULATE, source);
        return found == null ? 0 : found.getStackSize();
    }

    int put(FluidStack fluid, int amount) {
        IMEMonitor<IAEFluidStack> monitor = fluids();
        if (monitor == null) return 0;
        IAEFluidStack request = fluidRequest(fluid, amount);
        if (request == null) return 0;
        IAEFluidStack left = Platform.poweredInsert(power, monitor, request, source);
        return amount - (left == null ? 0 : (int) left.getStackSize());
    }

    static IAEFluidStack fluidRequest(FluidStack fluid, long amount) {
        IAEFluidStack request = AEFluidStack.create(new FluidStack(fluid, (int) Math.min(amount, Integer.MAX_VALUE)));
        if (fluid.tag != null && !fluid.isFluidEqual(request.getFluidStack())) return null;
        return request.setStackSize(amount);
    }

    static final class Open {
        final AeAccess access;
        final String failure;

        Open(AeAccess access) {
            this.access = access;
            this.failure = "";
        }

        Open(String failure) {
            this.access = null;
            this.failure = failure;
        }
    }

    static final class Link {
        private final WeakReference<IGrid> grid;
        private final UUID id;

        Link(IGrid grid) {
            this.grid = new WeakReference<>(grid);
            this.id = grid.getId();
        }

        String id() {
            return id.toString();
        }

        private IGrid grid() {
            IGrid current = grid.get();
            return current != null && id.equals(current.getId()) ? current : null;
        }

        String status(EntityPlayerMP player) {
            return check(grid(), player, SecurityPermissions.EXTRACT);
        }

        Open open(EntityPlayerMP player, SecurityPermissions permission) {
            IGrid grid = grid();
            String failure = check(grid, player, permission);
            if (!failure.isEmpty()) return new Open(failure);
            IGridNode pivot = grid.getPivot();
            IGridHost host = pivot == null ? null : pivot.getMachine();
            IActionHost via = host instanceof IActionHost ? (IActionHost) host : null;
            IGridNode actionNode = via == null ? null : via.getActionableNode();
            if (actionNode == null || actionNode.getGrid() != grid) via = null;
            return new Open(new AeAccess(this, grid.getCache(IStorageGrid.class), grid.getCache(IEnergyGrid.class),
                    new PlayerSource(player, via)));
        }
    }
}
