package cr.chromapie.neikit.preparation;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.common.util.Constants.NBT;

import appeng.api.AEApi;
import appeng.api.features.ILocatable;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.networking.security.IActionHost;
import appeng.api.networking.security.ISecurityGrid;
import appeng.api.networking.security.ISecurityProvider;
import appeng.core.worlddata.IWorldData;
import appeng.core.worlddata.WorldData;
import appeng.me.GridStorage;
import appeng.me.cache.SecurityCache;

final class MeNetworkIdentity {
    private static final long UNSECURED = -1;

    private final long storageId;
    private final long securityKey;

    private MeNetworkIdentity(long storageId, long securityKey) {
        this.storageId = storageId;
        this.securityKey = securityKey;
    }

    static MeNetworkIdentity load(NBTTagCompound saved) {
        if (saved == null || !saved.hasKey("Storage", NBT.TAG_LONG) || saved.getLong("Storage") < 0) return null;
        return new MeNetworkIdentity(saved.getLong("Storage"),
                saved.hasKey("Security", NBT.TAG_LONG) ? saved.getLong("Security") : UNSECURED);
    }

    NBTTagCompound save() {
        NBTTagCompound saved = new NBTTagCompound();
        saved.setLong("Storage", storageId);
        if (securityKey != UNSECURED) saved.setLong("Security", securityKey);
        return saved;
    }

    String id() {
        return Long.toHexString(storageId);
    }

    static MeNetworkIdentity capture(IGrid grid) {
        if (grid == null || grid.isEmpty()) return null;
        IGridNode pivot = grid.getPivot();
        if (pivot == null || pivot.getGrid() != grid) return null;
        NBTTagCompound saved = new NBTTagCompound();
        pivot.saveToNBT("Node", saved);
        NBTTagCompound node = saved.getCompoundTag("Node");
        if (!node.hasKey("g", NBT.TAG_LONG)) return null;
        return new MeNetworkIdentity(node.getLong("g"), node.hasKey("k", NBT.TAG_LONG) ? node.getLong("k") : UNSECURED);
    }

    IGrid resolve() {
        IWorldData world = WorldData.instance();
        if (world == null) return null;
        GridStorage storage = world.storageData().getGridStorage(storageId);
        IGrid grid = storage == null ? null : storage.getGrid();
        MeNetworkIdentity current = capture(grid);
        if (current != null && current.storageId == storageId
                && (securityKey == UNSECURED || current.securityKey == securityKey)) return grid;
        if (securityKey == UNSECURED) return null;

        ILocatable terminal = AEApi.instance().registries().locatable().getLocatableBy(securityKey);
        if (!(terminal instanceof ISecurityProvider) || !(terminal instanceof IActionHost)
                || terminal.getLocatableSerial() != securityKey
                || ((ISecurityProvider) terminal).getSecurityKey() != securityKey) return null;
        IGridNode node = ((IActionHost) terminal).getActionableNode();
        grid = node == null ? null : node.getGrid();
        current = capture(grid);
        return current != null && current.securityKey == securityKey ? grid : null;
    }

    boolean matches(IGrid grid) {
        if (grid == null || grid.isEmpty()) return false;
        if (securityKey == UNSECURED) return true;
        ISecurityGrid security = grid.getCache(ISecurityGrid.class);
        return security instanceof SecurityCache && ((SecurityCache) security).getSecurityKey() == securityKey;
    }

    String status(IGrid grid) {
        if (!matches(grid)) return "me_network";
        ISecurityGrid security = grid.getCache(ISecurityGrid.class);
        // AE grants default access before a security terminal finishes initializing.
        return security instanceof SecurityCache && ((SecurityCache) security).getSecurityKey() != UNSECURED
                && !security.isAvailable() ? "me_power" : "";
    }
}
