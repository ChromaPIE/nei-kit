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

    private final Map<String, AeAccess.Link> known = new LinkedHashMap<>();
    private final Watch<IAEItemStack> items = new Watch<>();
    private final Watch<IAEFluidStack> fluids = new Watch<>();
    private AeAccess.Link selected;
    private AeAccess.Link manualReturn;
    private String lastStatus = "";
    private int lastTree;
    private int lastSequence;

    private MeConnection() {}

    static MeConnection of(PreparationStock stock) {
        if (stock.meConnection == null) stock.meConnection = new MeConnection();
        return stock.meConnection;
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
        if (opening.access.link == null) return "me_terminal";
        choose(opening.access.link);
        return "";
    }

    String select(EntityPlayerMP player, String id) {
        AeAccess.Link link = known.get(id);
        if (link == null) return "me_network";
        String failure = link.status(player);
        if (failure.isEmpty()) choose(link);
        return failure;
    }

    private void choose(AeAccess.Link link) {
        if (!id().equals(link.id())) clearWatch();
        selected = link;
        manualReturn = null;
        known.remove(link.id());
        known.put(link.id(), link);
        if (known.size() > MAX_CHOICES) known.remove(known.keySet().iterator().next());
    }

    void unbind() {
        clearWatch();
        selected = null;
        manualReturn = null;
    }

    String id() {
        return selected == null ? "" : selected.id();
    }

    List<String> choices() {
        return new ArrayList<>(known.keySet());
    }

    String refreshStatus(EntityPlayerMP player) {
        lastStatus = selected == null ? "" : selected.status(player);
        return lastStatus;
    }

    // Keep the cursor through cancellation and network switches so old receipts cannot be replayed.
    boolean accept(int tree, int sequence) {
        if (tree < lastTree || tree == lastTree && sequence <= lastSequence) return false;
        if (tree != lastTree) clearWatch();
        lastTree = tree;
        lastSequence = sequence;
        return true;
    }

    AeAccess.Open open(EntityPlayerMP player) {
        return selected == null ? new AeAccess.Open("me_network") : selected.open(player, SecurityPermissions.EXTRACT);
    }

    void rememberTerminal(AeAccess.Link link) {
        if (selected == null) manualReturn = link;
    }

    AeAccess.Link returnLink() {
        return selected == null ? manualReturn : selected;
    }

    void watch(List<MeRefill> needs, boolean observe) {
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
        items.watch(itemVariants, observe);
        fluids.watch(fluidVariants, observe);
    }

    void clearWatch() {
        items.clear();
        fluids.clear();
    }

    void tick(EntityPlayerMP player) {
        if (selected == null || !items.dirty && !fluids.dirty && player.ticksExisted % STATUS_INTERVAL != 0) return;
        boolean watching = items.active() || fluids.active();
        AeAccess.Open opening = watching ? open(player) : null;
        String status = watching ? opening.failure : selected.status(player);
        if (!lastStatus.equals(status)) {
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
        private Set<T> refill = Collections.emptySet();
        private Set<T> observe = Collections.emptySet();
        private IMEMonitor<T> monitor;
        private boolean dirty;

        boolean active() {
            return !refill.isEmpty() || !observe.isEmpty();
        }

        void watch(Set<T> variants, boolean observing) {
            Set<T> previous = observing ? observe : refill;
            if (observing) observe = variants;
            else refill = variants;
            if (!active()) {
                connect(null);
                dirty = false;
            } else if (!previous.containsAll(variants)) dirty = true;
        }

        void clear() {
            refill = Collections.emptySet();
            observe = Collections.emptySet();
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
                if (refill.contains(change) || observe.contains(change)) {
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
