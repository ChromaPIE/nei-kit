package cr.chromapie.neikit.preparation;

import java.io.IOException;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;

import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.Container;
import net.minecraft.network.NetHandlerPlayServer;
import net.minecraft.network.PacketBuffer;

import com.gtnewhorizon.gtnhlib.network.base.IPacket;
import com.gtnewhorizon.gtnhlib.network.base.NetworkChannel;

import appeng.api.config.SecurityPermissions;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

public final class MeRefillNetwork {
    static final String NAME = "neikit:me1";
    private static final NetworkChannel CHANNEL = new NetworkChannel(NAME);
    private static final int MAX_NEEDS = 96;
    enum Action { LINK, CANCEL, REFILL }

    private MeRefillNetwork() {}

    static void initialize() {
        CHANNEL.toServer(new Request());
        CHANNEL.toClient(new Reply());
    }

    static boolean link(int tree, int sequence, int window) {
        return PreparationNetwork.send(CHANNEL, new Request(Action.LINK, tree, sequence, window, null));
    }

    static void cancel(int tree, int sequence) {
        PreparationNetwork.send(CHANNEL, new Request(Action.CANCEL, tree, sequence, 0, null));
    }

    static boolean refill(int tree, int sequence, List<MeRefill> needs) {
        return PreparationNetwork.send(CHANNEL, new Request(Action.REFILL, tree, sequence, 0, needs));
    }

    static final class Session {
        final int tree;
        final int sequence;
        final AeAccess.Link link;

        Session(int tree, int sequence, AeAccess.Link link) {
            this.tree = tree;
            this.sequence = sequence;
            this.link = link;
        }
    }

    public static final class Request implements IPacket {
        private Action action;
        private int tree;
        private int sequence;
        private int window;
        private List<MeRefill> needs;

        public Request() {}

        Request(Action action, int tree, int sequence, int window, List<MeRefill> needs) {
            this.action = action;
            this.tree = tree;
            this.sequence = sequence;
            this.window = window;
            this.needs = needs;
        }

        @Override
        public void encode(PacketBuffer buf) throws IOException {
            buf.writeByte(action.ordinal()).writeInt(tree).writeInt(sequence);
            if (action == Action.LINK) buf.writeByte(window);
            if (action == Action.REFILL) {
                if (needs.isEmpty() || needs.size() > MAX_NEEDS) throw new IOException("Too many ME demands");
                buf.writeByte(needs.size());
                for (MeRefill need : needs) need.write(buf);
            }
        }

        @Override
        public void decode(PacketBuffer buf) throws IOException {
            int id = buf.readUnsignedByte();
            tree = buf.readInt();
            sequence = buf.readInt();
            if (tree <= 0 || sequence <= 0 || id >= Action.values().length) throw new IOException("Invalid ME request");
            action = Action.values()[id];
            if (action == Action.LINK) window = buf.readUnsignedByte();
            if (action == Action.REFILL) {
                int count = buf.readUnsignedByte();
                if (count == 0 || count > MAX_NEEDS) throw new IOException("Invalid ME demands");
                needs = new ArrayList<>(count);
                for (int i = 0; i < count; i++) needs.add(MeRefill.read(buf));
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
            Session session = stock.meSession;
            if (session != null && (tree < session.tree || tree == session.tree && sequence <= session.sequence)) return null;
            if (action == Action.CANCEL) {
                stock.setMeSession(new Session(tree, sequence, null));
                return null;
            }
            if (!player.isEntityAlive() || !stock.subscribed()) return null;
            if (action == Action.LINK) {
                Container open = player.openContainer;
                AeAccess access = open.windowId == window ? AeAccess.terminal(player, open) : null;
                AeAccess.Link link = access == null ? null : access.link;
                if (link != null) {
                    if (link.remote != null) link.remote.retain();
                    stock.fluidTerminal = link;
                }
                stock.setMeSession(new Session(tree, sequence, link));
                return reply(link == null ? "me_terminal" : "", null);
            }
            if (session == null || session.tree != tree || session.link == null) {
                return reply("me_terminal", null);
            }
            AeAccess access = session.link.open(player, SecurityPermissions.EXTRACT);
            stock.setMeSession(new Session(tree, sequence, access == null ? null : session.link));
            if (access == null) {
                return reply(session.link.failure, null);
            }
            MeRefill.Result result = MeRefill.refill(player, stock, access, needs);
            return reply(result.full ? "me_full" : "", result);
        }

        private Reply reply(String status, MeRefill.Result result) {
            Reply reply = new Reply();
            reply.tree = tree;
            reply.sequence = sequence;
            reply.status = status;
            if (result != null) {
                reply.items = result.items;
                reply.fluids = result.fluids;
                reply.confirmed = result.confirmed;
            }
            return reply;
        }
    }

    public static final class Reply implements IPacket {
        private int tree;
        private int sequence;
        private String status;
        private long items;
        private long fluids;
        private BitSet confirmed = new BitSet();

        @Override
        public void encode(PacketBuffer buf) throws IOException {
            buf.writeInt(tree).writeInt(sequence);
            buf.writeStringToBuffer(status);
            byte[] bits = confirmed.toByteArray();
            buf.writeLong(items).writeLong(fluids).writeByte(bits.length).writeBytes(bits);
        }

        @Override
        public void decode(PacketBuffer buf) throws IOException {
            tree = buf.readInt();
            sequence = buf.readInt();
            status = buf.readStringFromBuffer(32);
            items = buf.readLong();
            fluids = buf.readLong();
            int size = buf.readUnsignedByte();
            if (size > (MAX_NEEDS + 7) / 8) throw new IOException("Invalid ME confirmations");
            byte[] bits = new byte[size];
            buf.readBytes(bits);
            confirmed = BitSet.valueOf(bits);
        }

        @Override
        @SideOnly(Side.CLIENT)
        public IPacket executeClient(NetHandlerPlayClient handler) {
            PreparationClient.meReply(handler, tree, sequence, status, items, fluids, confirmed);
            return null;
        }
    }
}
