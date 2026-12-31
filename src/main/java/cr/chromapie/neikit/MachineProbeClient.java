package cr.chromapie.neikit;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.inventory.Container;
import net.minecraft.network.NetworkManager;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.ChunkPosition;

import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.network.FMLNetworkEvent;
import cpw.mods.fml.relauncher.Side;

public final class MachineProbeClient {
    private static final int FRESH_TICKS = 50;
    private final MachineProbeNetwork network;
    private final Map<ChunkPosition, Entry> entries = new HashMap<>();
    private final ConcurrentLinkedQueue<MachineProbeNetwork.Reply> replies = new ConcurrentLinkedQueue<>();
    private final ConcurrentLinkedQueue<MachineProbeNetwork.Reply> windowReplies = new ConcurrentLinkedQueue<>();
    final Map<ChunkPosition, MachineSnapshot> inputs = new LinkedHashMap<>();
    private volatile NetworkManager windowRemote;
    private Container watched;
    private int windowSequence;
    private volatile NetworkManager remote;
    private WorldClient world;
    private int sequence;
    private int nextSend;
    private int tick;
    private int freshness = FRESH_TICKS;
    private Set<String> activePull;
    private int pullStarted;

    MachineProbeClient(MachineProbeNetwork network) {
        this.network = network;
        network.receiveReplies((reply, context) -> {
            if (context.getClientHandler().getNetworkManager() == remote) {
                replies.add(reply);
            }
            return null;
        });
        network.receiveWindow((reply, context) -> {
            if (context.getClientHandler().getNetworkManager() == windowRemote) windowReplies.add(reply);
            return null;
        });
    }

    @SubscribeEvent
    public void channelRegistration(FMLNetworkEvent.CustomPacketRegistrationEvent<?> event) {
        if (event.side == Side.CLIENT && event.registrations.contains(MachineProbeNetwork.WINDOW_CHANNEL)) {
            windowRemote = "REGISTER".equals(event.operation) ? event.manager : null;
        }
        if (event.side == Side.CLIENT && event.registrations.contains(MachineProbeNetwork.CHANNEL)) {
            remote = "REGISTER".equals(event.operation) ? event.manager : null;
        }
    }

    @SubscribeEvent
    public void disconnected(FMLNetworkEvent.ClientDisconnectionFromServerEvent event) {
        if (windowRemote == event.manager) windowRemote = null;
        if (remote == event.manager) {
            remote = null;
        }
    }

    boolean watch(Minecraft mc, Container container) {
        NetworkManager connection = windowRemote;
        boolean connected = connection != null && mc.getNetHandler() != null
                && mc.getNetHandler().getNetworkManager() == connection;
        Container next = connected ? container : null;
        boolean changed = watched != next;
        if (changed) {
            watched = next;
            inputs.clear();
            ++windowSequence;
            if (connected) {
                int id = next == null ? -1 : next.windowId;
                network.windows.sendToServer(new MachineProbeNetwork.Watch(id, windowSequence));
            }
        }
        MachineProbeNetwork.Reply reply;
        while ((reply = windowReplies.poll()) != null) {
            if (watched == null || reply.sequence != windowSequence || reply.dimension != mc.thePlayer.dimension) continue;
            if (reply.snapshot == null) inputs.remove(reply.pos);
            else inputs.put(reply.pos, reply.snapshot);
            changed = true;
        }
        return changed;
    }

    boolean begin(Minecraft mc, WorldClient current) {
        ++tick;
        NetworkManager connection = remote;
        boolean available = connection != null && mc.getNetHandler() != null
                && mc.getNetHandler().getNetworkManager() == connection;
        WorldClient next = available ? current : null;
        if (next != world) {
            world = next;
            entries.clear();
        }
        boolean changed = false;
        MachineProbeNetwork.Reply reply;
        while ((reply = replies.poll()) != null) {
            if (world == null || reply.dimension != world.provider.dimensionId) {
                continue;
            }
            Entry entry = entries.get(reply.pos);
            if (entry != null && entry.sequence == reply.sequence) {
                MachineSnapshot incoming = reply.snapshot;
                MachineSnapshot previous = entry.snapshot;
                if (incoming != null && previous != null) {
                    if (incoming.structureVersion != 0 && incoming.structureVersion == previous.structureVersion
                            && incoming.structure.isEmpty()) {
                        incoming = incoming.withStructure(previous.structure);
                    }
                    if (incoming.sameContents(previous)) {
                        incoming = previous;
                    }
                }
                changed |= previous != incoming;
                entry.snapshot = incoming;
                entry.answered = entry.sent;
                entry.received = tick;
            }
        }
        return changed;
    }

    boolean available() {
        return world != null;
    }

    MachineSnapshot snapshot(ChunkPosition pos, TileEntity tile) {
        return snapshot(pos, tile, false);
    }

    MachineSnapshot snapshot(ChunkPosition pos, TileEntity tile, boolean forPull) {
        Entry entry = entries.get(pos);
        if (entry == null || entry.tile != tile || tick - entry.received > freshness) return null;
        return forPull && entry.priority ? null : entry.snapshot;
    }

    boolean poll(List<MachineTracker.Marker> candidates, Set<String> pull) {
        if (world == null) {
            return false;
        }
        if (activePull != pull) {
            activePull = pull;
            pullStarted = tick;
        }
        boolean awaiting = false;
        for (MachineTracker.Marker candidate : candidates) {
            if (candidate.tile != null) {
                Entry entry = entries.get(candidate.pos);
                if (entry == null || entry.tile != candidate.tile) {
                    entry = new Entry(candidate.tile);
                    entries.put(candidate.pos, entry);
                }
                entry.seen = tick;
                entry.priority = !pull.isEmpty() && entry.answered < pullStarted
                        && !Collections.disjoint(candidate.fluidHandlers, pull);
                awaiting |= entry.priority;
            }
        }
        entries.values().removeIf(entry -> tick - entry.seen > 20);
        int batches = (entries.size() + MachineProbeNetwork.BATCH - 1) / MachineProbeNetwork.BATCH;
        freshness = Math.max(FRESH_TICKS, (batches + 1) * MachineProbeNetwork.INTERVAL);
        awaiting &= tick - pullStarted < freshness;
        if (tick < nextSend) {
            return awaiting;
        }
        List<Map.Entry<ChunkPosition, Entry>> eligible = new ArrayList<>();
        for (Map.Entry<ChunkPosition, Entry> candidate : entries.entrySet()) {
            Entry entry = candidate.getValue();
            int delay = MachineProbeNetwork.INTERVAL * 2;
            if (entry.snapshot != null && entry.snapshot.process != null) delay = MachineProbeNetwork.INTERVAL;
            if (entry.snapshot == null && entry.received >= entry.sent) delay = FRESH_TICKS;
            if (entry.seen == tick && (entry.priority && entry.sent < pullStarted || tick - entry.sent >= delay)) {
                eligible.add(candidate);
            }
        }
        eligible.sort((a, b) -> {
            int priority = Boolean.compare(b.getValue().priority, a.getValue().priority);
            return priority != 0 ? priority : Integer.compare(a.getValue().sent, b.getValue().sent);
        });
        if (!eligible.isEmpty()) {
            nextSend = tick + MachineProbeNetwork.INTERVAL;
            int nextSequence = ++sequence;
            List<MachineProbeNetwork.Probe> probes = new ArrayList<>(Math.min(eligible.size(), MachineProbeNetwork.BATCH));
            for (int i = 0; i < eligible.size() && i < MachineProbeNetwork.BATCH; i++) {
                Map.Entry<ChunkPosition, Entry> candidate = eligible.get(i);
                Entry entry = candidate.getValue();
                entry.sent = tick;
                entry.sequence = nextSequence;
                probes.add(new MachineProbeNetwork.Probe(candidate.getKey(),
                        entry.snapshot == null ? 0 : entry.snapshot.structureVersion));
            }
            network.channel.sendToServer(new MachineProbeNetwork.Request(world.provider.dimensionId, nextSequence, probes));
        }
        return awaiting;
    }

    private static final class Entry {
        final TileEntity tile;
        int sequence;
        int seen;
        int sent = -100;
        int answered = -101;
        int received = -101;
        boolean priority;
        MachineSnapshot snapshot;

        Entry(TileEntity tile) {
            this.tile = tile;
        }
    }
}
