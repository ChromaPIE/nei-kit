package cr.chromapie.neikit.preparation;

import java.io.IOException;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.List;

import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.network.NetHandlerPlayServer;
import net.minecraft.network.PacketBuffer;

import com.gtnewhorizon.gtnhlib.network.base.IPacket;
import com.gtnewhorizon.gtnhlib.network.base.NetworkChannel;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

public final class MeRefillNetwork {
    static final String NAME = "neikit:me2";
    private static final NetworkChannel CHANNEL = new NetworkChannel(NAME);
    private static final int MAX_NEEDS = 96;

    enum Action { LINK, BIND, SELECT, UNBIND, STATUS }

    private MeRefillNetwork() {}

    static void initialize() {
        CHANNEL.toServer(new Selection());
        CHANNEL.toServer(new Request());
        CHANNEL.toClient(new State());
        CHANNEL.toClient(new Reply());
        CHANNEL.toClient(new Changed());
    }

    static boolean select(Action action, int request, int window, String network) {
        Selection selection = new Selection();
        selection.action = action;
        selection.request = request;
        selection.window = window;
        selection.network = network;
        return PreparationNetwork.send(CHANNEL, selection);
    }

    static void sendState(EntityPlayerMP player, MeConnection connection, int request, String error, String status) {
        State state = new State();
        state.request = request;
        state.error = error;
        state.status = status;
        state.network = connection.id();
        state.choices = connection.choices();
        CHANNEL.sendTo(state, player);
    }

    static void changed(EntityPlayerMP player) {
        CHANNEL.sendTo(new Changed(), player);
    }

    public static final class Selection implements IPacket {
        private Action action;
        private int request;
        private int window;
        private String network;

        @Override
        public void encode(PacketBuffer buf) throws IOException {
            buf.writeByte(action.ordinal()).writeInt(request);
            if (action == Action.LINK) buf.writeByte(window);
            if (action == Action.SELECT) buf.writeStringToBuffer(network);
        }

        @Override
        public void decode(PacketBuffer buf) throws IOException {
            int id = buf.readUnsignedByte();
            request = buf.readInt();
            if (id >= Action.values().length || request <= 0) throw new IOException("Invalid ME selection");
            action = Action.values()[id];
            if (action == Action.LINK) window = buf.readUnsignedByte();
            if (action == Action.SELECT) network = buf.readStringFromBuffer(36);
        }

        @Override
        public IPacket executeServer(NetHandlerPlayServer handler) {
            EntityPlayerMP player = handler.playerEntity;
            PreparationStock stock = PreparationStock.of(player);
            if (!player.isEntityAlive() || !stock.subscribed()) return null;
            MeConnection connection = MeConnection.of(stock);
            String error = "";
            switch (action) {
                case LINK: error = connection.bind(player, window); break;
                case BIND:
                    error = connection.bindTarget(player);
                    if ("me_range".equals(error) || "me_terminal".equals(error)) error = "me_target";
                    break;
                case SELECT: error = connection.select(player, network); break;
                case UNBIND: connection.unbind(); break;
                case STATUS: break;
            }
            sendState(player, connection, request, error, connection.refreshStatus(player));
            return null;
        }
    }

    public static final class State implements IPacket {
        int request;
        String error;
        String status;
        String network;
        List<String> choices;

        @Override
        public void encode(PacketBuffer buf) throws IOException {
            buf.writeInt(request);
            buf.writeStringToBuffer(error);
            buf.writeStringToBuffer(status);
            buf.writeStringToBuffer(network);
            buf.writeByte(choices.size());
            for (String id : choices) buf.writeStringToBuffer(id);
        }

        @Override
        public void decode(PacketBuffer buf) throws IOException {
            request = buf.readInt();
            error = buf.readStringFromBuffer(32);
            status = buf.readStringFromBuffer(32);
            network = buf.readStringFromBuffer(36);
            int count = buf.readUnsignedByte();
            if (count > MeConnection.MAX_CHOICES) throw new IOException("Too many ME networks");
            choices = new ArrayList<>(count);
            for (int i = 0; i < count; i++) choices.add(buf.readStringFromBuffer(36));
        }

        @Override
        @SideOnly(Side.CLIENT)
        public IPacket executeClient(NetHandlerPlayClient handler) {
            PreparationClient.meState(handler, this);
            return null;
        }
    }

    public static final class Changed implements IPacket {
        @Override
        public void encode(PacketBuffer buf) {}

        @Override
        public void decode(PacketBuffer buf) {}

        @Override
        @SideOnly(Side.CLIENT)
        public IPacket executeClient(NetHandlerPlayClient handler) {
            PreparationClient.meChanged(handler);
            return null;
        }
    }

    static void cancel(int tree, int sequence) {
        PreparationNetwork.send(CHANNEL, new Request(tree, sequence, "", Collections.emptyList()));
    }

    static boolean refill(int tree, int sequence, String network, List<MeRefill> needs) {
        return !network.isEmpty() && !needs.isEmpty()
                && PreparationNetwork.send(CHANNEL, new Request(tree, sequence, network, needs));
    }

    public static final class Request implements IPacket {
        private int tree;
        private int sequence;
        private String network;
        private List<MeRefill> needs;

        public Request() {}

        Request(int tree, int sequence, String network, List<MeRefill> needs) {
            this.tree = tree;
            this.sequence = sequence;
            this.network = network;
            this.needs = needs;
        }

        @Override
        public void encode(PacketBuffer buf) throws IOException {
            if (needs.size() > MAX_NEEDS) throw new IOException("Too many ME demands");
            buf.writeInt(tree).writeInt(sequence);
            buf.writeStringToBuffer(network);
            buf.writeByte(needs.size());
            for (MeRefill need : needs) need.write(buf);
        }

        @Override
        public void decode(PacketBuffer buf) throws IOException {
            tree = buf.readInt();
            sequence = buf.readInt();
            network = buf.readStringFromBuffer(36);
            int count = buf.readUnsignedByte();
            if (tree <= 0 || sequence <= 0 || count > MAX_NEEDS || network.isEmpty() != (count == 0)) {
                throw new IOException("Invalid ME request");
            }
            needs = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                MeRefill need = MeRefill.read(buf);
                if (i > 0 && needs.get(0).observing() != need.observing()) throw new IOException("Mixed ME actions");
                needs.add(need);
            }
        }

        @Override
        public IPacket executeServer(NetHandlerPlayServer handler) {
            EntityPlayerMP player = handler.playerEntity;
            PreparationStock stock = PreparationStock.of(player);
            Reply reply = handle(player, stock);
            if (reply != null) {
                stock.sync(player);
                CHANNEL.sendTo(reply, player);
            }
            return null;
        }

        Reply handle(EntityPlayerMP player, PreparationStock stock) {
            if (!player.isEntityAlive() || !stock.subscribed()) return null;
            MeConnection connection = MeConnection.of(stock);
            if (!needs.isEmpty() && !network.equals(connection.id())) return reply("me_network", null);
            if (!connection.accept(tree, sequence)) return null;
            if (needs.isEmpty()) {
                connection.clearWatch();
                return null;
            }
            AeAccess.Open opening = connection.open(player);
            if (opening.access == null) return reply(opening.failure, null);
            MeRefill.Result result = MeRefill.refill(player, stock, opening.access, needs);
            connection.watch(result.pending, needs.get(0).observing());
            return reply(result.full ? "me_full" : "", result);
        }

        private Reply reply(String status, MeRefill.Result result) {
            Reply reply = new Reply();
            reply.tree = tree;
            reply.sequence = sequence;
            reply.status = status;
            if (result != null) {
                reply.pending = !result.pending.isEmpty();
                reply.confirmed = result.confirmed;
                reply.moved = result.moved;
            }
            return reply;
        }
    }

    public static final class Reply implements IPacket {
        private int tree;
        private int sequence;
        private String status;
        private boolean pending;
        private BitSet confirmed = new BitSet();
        private int[] moved = new int[0];

        @Override
        public void encode(PacketBuffer buf) throws IOException {
            buf.writeInt(tree).writeInt(sequence);
            buf.writeStringToBuffer(status);
            byte[] bits = confirmed.toByteArray();
            buf.writeBoolean(pending).writeByte(bits.length).writeBytes(bits);
            buf.writeByte(moved.length);
            for (int count : moved) buf.writeVarIntToBuffer(count);
        }

        @Override
        public void decode(PacketBuffer buf) throws IOException {
            tree = buf.readInt();
            sequence = buf.readInt();
            status = buf.readStringFromBuffer(32);
            pending = buf.readBoolean();
            int size = buf.readUnsignedByte();
            if (size > (MAX_NEEDS + 7) / 8) throw new IOException("Invalid ME confirmations");
            byte[] bits = new byte[size];
            buf.readBytes(bits);
            confirmed = BitSet.valueOf(bits);
            int count = buf.readUnsignedByte();
            if (count > MAX_NEEDS) throw new IOException("Invalid ME delivery count");
            moved = new int[count];
            for (int i = 0; i < count; i++) {
                moved[i] = buf.readVarIntFromBuffer();
                if (moved[i] < 0) throw new IOException("Invalid ME delivery");
            }
        }

        @Override
        @SideOnly(Side.CLIENT)
        public IPacket executeClient(NetHandlerPlayClient handler) {
            PreparationClient.meReply(handler, tree, sequence, status, pending, confirmed, moved);
            return null;
        }
    }
}
