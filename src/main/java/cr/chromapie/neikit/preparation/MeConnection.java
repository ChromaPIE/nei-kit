package cr.chromapie.neikit.preparation;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.Container;
import net.minecraft.item.ItemStack;
import net.minecraftforge.fluids.FluidStack;

import appeng.api.config.SecurityPermissions;
import appeng.api.networking.IGrid;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.networking.storage.IBaseMonitor;
import appeng.api.storage.IMEMonitor;
import appeng.api.storage.IMEMonitorHandlerReceiver;
import appeng.api.storage.data.IAEFluidStack;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IAEStack;
import appeng.util.item.AEItemStack;

final class MeConnection {
    static final int MAX_CHOICES = 8;
    private static final int STATUS_INTERVAL = 20;

    private final PreparationStock stock;
    private final Map<String, AeAccess.Link> known = new LinkedHashMap<>();
    private final Watch<IAEItemStack> items = new Watch<>();
    private final Watch<IAEFluidStack> fluids = new Watch<>();
    private MeNetworkIdentity saved;
    private AeAccess.Link selected;
    private AeAccess.Link manualReturn;
    private Container lastWindow;
    private boolean started;
    private String lastStatus = "";
    private int lastTree;
    private int lastSequence;
    private int lastDeposit;

    private MeConnection(PreparationStock stock) {
        this.stock = stock;
        saved = MeNetworkIdentity.load(stock.meSelection);
    }

    static MeConnection of(PreparationStock stock) {
        if (stock.meConnection == null) stock.meConnection = new MeConnection(stock);
        return stock.meConnection;
    }

    void start(EntityPlayerMP player) {
        if (started) return;
        started = true;
        if (player.isEntityAlive()) restore();
    }

    boolean started() {
        return started;
    }

    void resume(MeConnection previous) {
        started = previous.started;
        lastTree = previous.lastTree;
        lastSequence = previous.lastSequence;
        lastDeposit = previous.lastDeposit;
        known.putAll(previous.known);
        lastStatus = null;
    }

    String bind(EntityPlayerMP player, int window) {
        Container open = player.openContainer;
        return open == null || open.windowId != window ? "me_terminal" : bind(AeAccess.terminal(player, open));
    }

    String bindTarget(EntityPlayerMP player) {
        return bind(AeAccess.target(player));
    }

    private String bind(AeAccess.Open opening) {
        if (opening.access == null) return opening.failure;
        AeAccess.Link link = opening.access.link;
        return link == null ? "me_terminal" : choose(link);
    }

    String select(EntityPlayerMP player, String id) {
        AeAccess.Link link = known.get(id);
        if (link == null) return "me_network";
        String failure = link.selectionStatus(player);
        return failure.isEmpty() ? choose(link) : failure;
    }

    private String choose(AeAccess.Link link) {
        IGrid grid = link.grid();
        MeNetworkIdentity identity = MeNetworkIdentity.capture(grid);
        if (identity == null) return "me_network";
        String failure = identity.status(grid);
        if (!failure.isEmpty()) return failure;
        if (!id().equals(link.id())) clearWatch();
        saved = identity;
        stock.meSelection = identity.save();
        selected = link;
        manualReturn = null;
        remember(link);
        return "";
    }

    private void remember(AeAccess.Link link) {
        known.remove(link.id());
        known.put(link.id(), link);
        if (known.size() > MAX_CHOICES) known.remove(known.keySet().iterator().next());
    }

    private void restore() {
        if (saved == null || selected != null && saved.matches(selected.grid())) return;
        if (selected != null) clearWatch();
        IGrid grid = saved.resolve();
        if (grid == null) return;
        if (selected != null) known.remove(selected.id());
        selected = new AeAccess.Link(grid);
        remember(selected);
    }

    void unbind(EntityPlayerMP player) {
        clearWatch();
        saved = null;
        stock.meSelection = null;
        selected = null;
        manualReturn = null;
        lastWindow = player.openContainer;
    }

    String id() {
        if (selected != null) return selected.id();
        return saved == null ? "" : saved.id();
    }

    List<String> choices() {
        return new ArrayList<>(known.keySet());
    }

    String refreshStatus(EntityPlayerMP player) {
        if (started && player.isEntityAlive()) restore();
        lastStatus = saved == null ? "" : status(player);
        return lastStatus;
    }

    private String status(EntityPlayerMP player) {
        String failure = selectionStatus();
        return failure.isEmpty() ? selected.status(player) : failure;
    }

    private String selectionStatus() {
        return selected == null ? "me_network" : saved.status(selected.grid());
    }

    // Keep request cursors through cancellation and network switches so old requests cannot be replayed.
    boolean accept(int tree, int sequence) {
        if (tree < lastTree || tree == lastTree && sequence <= lastSequence) return false;
        if (tree != lastTree) clearWatch();
        lastTree = tree;
        lastSequence = sequence;
        return true;
    }

    boolean acceptDeposit(int request) {
        if (request <= lastDeposit) return false;
        lastDeposit = request;
        return true;
    }

    AeAccess.Open open(EntityPlayerMP player) {
        return open(player, SecurityPermissions.EXTRACT);
    }

    AeAccess.Open openForInsert(EntityPlayerMP player) {
        return open(player, SecurityPermissions.INJECT);
    }

    private AeAccess.Open open(EntityPlayerMP player, SecurityPermissions permission) {
        String failure = selectionStatus();
        return failure.isEmpty() ? selected.open(player, permission) : new AeAccess.Open(failure);
    }

    void rememberTerminal(AeAccess.Link link) {
        if (saved == null) manualReturn = link;
    }

    AeAccess.Link returnLink() {
        if (saved == null) return manualReturn;
        return selectionStatus().isEmpty() ? selected : null;
    }

    void watch(List<MeRefill> needs) {
        Set<IAEItemStack> itemVariants = new HashSet<>();
        Set<IAEFluidStack> fluidVariants = new HashSet<>();
        for (MeRefill need : needs) {
            for (ItemStack item : need.itemVariants()) {
                IAEItemStack variant = AEItemStack.create(StockMoves.copyWithCount(item, 1));
                if (variant != null) itemVariants.add(variant);
            }
            for (FluidStack fluid : need.fluidVariants()) {
                IAEFluidStack variant = AeAccess.fluidRequest(fluid, 1);
                if (variant != null) fluidVariants.add(variant);
            }
        }
        items.watch(itemVariants);
        fluids.watch(fluidVariants);
    }

    void clearWatch() {
        items.clear();
        fluids.clear();
    }

    void tick(EntityPlayerMP player) {
        if (!started || !player.isEntityAlive()) return;
        Container open = player.openContainer;
        boolean newWindow = open != lastWindow;
        lastWindow = open;
        if (saved == null) {
            if (newWindow && bind(AeAccess.opened(player, open)).isEmpty()) {
                MeRefillNetwork.autoLinked(player, this);
            }
            return;
        }

        boolean periodic = lastStatus == null || player.ticksExisted % STATUS_INTERVAL == 0;
        if (!periodic && !items.dirty && !fluids.dirty) return;
        String before = id();
        if (periodic) restore();
        boolean watching = items.active() || fluids.active();
        AeAccess.Open opening = watching ? open(player) : null;
        String status = watching ? opening.failure : status(player);
        if (!status.equals(lastStatus) || !id().equals(before)) {
            lastStatus = status;
            MeRefillNetwork.sendState(player, this, 0, "", status);
        }
        if (!watching) return;
        AeAccess access = opening.access;
        items.connect(access != null && items.active() ? access.items() : null);
        fluids.connect(access != null && fluids.active() ? access.fluids() : null);
        if (items.consumeChange() | fluids.consumeChange()) MeRefillNetwork.changed(player);
    }

    private static final class Watch<T extends IAEStack<T>> implements IMEMonitorHandlerReceiver<T> {
        private Set<T> watched = Collections.emptySet();
        private IMEMonitor<T> monitor;
        private boolean dirty;

        boolean active() {
            return !watched.isEmpty();
        }

        void watch(Set<T> variants) {
            Set<T> previous = watched;
            watched = variants;
            if (!active()) {
                connect(null);
                dirty = false;
            } else if (!previous.containsAll(variants)) dirty = true;
        }

        void clear() {
            watched = Collections.emptySet();
            connect(null);
            dirty = false;
        }

        void connect(IMEMonitor<T> next) {
            if (monitor == next) return;
            if (monitor != null) monitor.removeListener(this);
            monitor = next;
            dirty = next != null;
            if (next != null) next.addListener(this, next);
        }

        boolean consumeChange() {
            boolean changed = dirty && monitor != null;
            dirty = false;
            return changed;
        }

        @Override
        public boolean isValid(Object verificationToken) {
            return monitor != null && monitor == verificationToken;
        }

        @Override
        public void postChange(IBaseMonitor<T> sender, Iterable<T> changes, BaseActionSource source) {
            if (sender != monitor || dirty) return;
            for (T change : changes) {
                if (watched.contains(change)) {
                    dirty = true;
                    return;
                }
            }
        }

        @Override
        public void onListUpdate() {
            dirty = true;
        }
    }
}
