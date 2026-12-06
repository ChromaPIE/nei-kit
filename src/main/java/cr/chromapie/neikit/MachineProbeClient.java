package cr.chromapie.neikit;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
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
    private volatile NetworkManager remote;
    private WorldClient world;
    private int sequence;
    private int nextSend;
    private int tick;
    private int freshness = FRESH_TICKS;

    MachineProbeClient(MachineProbeNetwork network) {
        this.network = network;
        network.receiveReplies((reply, context) -> {
            if (context.getClientHandler().getNetworkManager() == remote) {
                replies.add(reply);
            }
            return null;
        });
    }

    @SubscribeEvent
    public void channelRegistration(FMLNetworkEvent.CustomPacketRegistrationEvent<?> event) {
        if (event.side == Side.CLIENT && event.registrations.contains(MachineProbeNetwork.CHANNEL)) {
            remote = "REGISTER".equals(event.operation) ? event.manager : null;
        }
    }

    @SubscribeEvent
    public void disconnected(FMLNetworkEvent.ClientDisconnectionFromServerEvent event) {
        if (remote == event.manager) {
            remote = null;
        }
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
            nextSend = tick;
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
                entry.received = tick;
            }
        }
        return changed;
    }

    boolean available() {
        return world != null;
    }

    MachineSnapshot snapshot(ChunkPosition pos, TileEntity tile) {
        Entry entry = entries.get(pos);
        return entry != null && entry.tile == tile && tick - entry.received <= freshness ? entry.snapshot : null;
    }

    void poll(List<MachineTracker.Marker> candidates) {
        if (world == null) {
            return;
        }
        for (MachineTracker.Marker candidate : candidates) {
            if (candidate.tile != null) {
                Entry entry = entries.get(candidate.pos);
                if (entry == null || entry.tile != candidate.tile) {
                    entry = new Entry(candidate.tile);
                    entries.put(candidate.pos, entry);
                }
                entry.seen = tick;
            }
        }
        entries.values().removeIf(entry -> tick - entry.seen > 20);
        int batches = (entries.size() + MachineProbeNetwork.BATCH - 1) / MachineProbeNetwork.BATCH;
        freshness = Math.max(FRESH_TICKS, (batches + 1) * MachineProbeNetwork.INTERVAL);
        if (tick < nextSend) {
            return;
        }
        List<Map.Entry<ChunkPosition, Entry>> eligible = new ArrayList<>();
        for (Map.Entry<ChunkPosition, Entry> candidate : entries.entrySet()) {
            Entry entry = candidate.getValue();
            int delay = entry.snapshot == null && entry.received >= entry.sent ? FRESH_TICKS : MachineProbeNetwork.INTERVAL * 2;
            if (entry.seen == tick && tick - entry.sent >= delay) {
                eligible.add(candidate);
            }
        }
        eligible.sort((a, b) -> Integer.compare(a.getValue().sent, b.getValue().sent));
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
    }

    private static final class Entry {
        final TileEntity tile;
        int sequence;
        int seen;
        int sent = -100;
        int received = -101;
        MachineSnapshot snapshot;

        Entry(TileEntity tile) {
            this.tile = tile;
        }
    }
}
