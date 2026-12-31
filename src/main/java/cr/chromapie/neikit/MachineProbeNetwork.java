package cr.chromapie.neikit;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.Container;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.ChunkPosition;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.IFluidHandler;

import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
import cpw.mods.fml.common.network.ByteBufUtils;
import cpw.mods.fml.common.network.NetworkRegistry;
import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.IMessageHandler;
import cpw.mods.fml.common.network.simpleimpl.SimpleNetworkWrapper;
import cpw.mods.fml.relauncher.Side;
import io.netty.buffer.ByteBuf;

public final class MachineProbeNetwork {
    static final String CHANNEL = "neikit:inputs2";
    static final String WINDOW_CHANNEL = "neikit:window";
    static final int BATCH = 12;
    static final int INTERVAL = 10;
    static final int MAX_STRUCTURE = 8192;
    static final int MAX_PORTS = 128;
    static final int MAX_STACKS = 256;
    static final int MAX_DISTANCE = 64;
    static final int MAX_CONTROLLER_DISTANCE = 160;
    private final Map<EntityPlayerMP, Request> pending = new ConcurrentHashMap<>();
    private final Map<EntityPlayerMP, Watch> subscriptions = new ConcurrentHashMap<>();
    private final Map<EntityPlayerMP, Watch> watching = new HashMap<>();
    private final Map<EntityPlayerMP, Long> lastProbe = new WeakHashMap<>();
    private final boolean gregTech;
    private long tick;
    private IMessageHandler<Reply, IMessage> receiveReply = (reply, context) -> null;
    private IMessageHandler<Reply, IMessage> receiveWindow = (reply, context) -> null;
    final SimpleNetworkWrapper channel = NetworkRegistry.INSTANCE.newSimpleChannel(CHANNEL);
    final SimpleNetworkWrapper windows = NetworkRegistry.INSTANCE.newSimpleChannel(WINDOW_CHANNEL);

    MachineProbeNetwork(boolean gregTech) {
        this.gregTech = gregTech;
        channel.registerMessage((request, context) -> {
            EntityPlayerMP player = context.getServerHandler().playerEntity;
            pending.putIfAbsent(player, request);
            return null;
        }, Request.class, 0, Side.SERVER);
        // The dedicated server also needs the discriminator to encode its replies.
        channel.registerMessage((reply, context) -> receiveReply.onMessage(reply, context), Reply.class, 1, Side.CLIENT);
        windows.registerMessage((watch, context) -> {
            subscriptions.put(context.getServerHandler().playerEntity, watch);
            return null;
        }, Watch.class, 0, Side.SERVER);
        windows.registerMessage((reply, context) -> receiveWindow.onMessage(reply, context), Reply.class, 1, Side.CLIENT);
    }

    void receiveReplies(IMessageHandler<Reply, IMessage> handler) {
        receiveReply = handler;
    }

    void receiveWindow(IMessageHandler<Reply, IMessage> handler) {
        receiveWindow = handler;
    }

    @SubscribeEvent
    public void serverTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        ++tick;
        subscriptions.forEach((player, watch) -> {
            if (!subscriptions.remove(player, watch)) return;
            watching.remove(player);
            Container container = player.openContainer;
            if (container != player.inventoryContainer && container.windowId == watch.window) {
                watch.container = container;
                watch.tile = MachineWindow.tile(container);
                if (watch.tile != null) watching.put(player, watch);
            }
        });
        watching.entrySet().removeIf(entry -> !updateWindow(entry.getKey(), entry.getValue()));
        pending.forEach((player, request) -> {
            if (!pending.remove(player, request) || !player.playerNetServerHandler.netManager.isChannelOpen()
                    || player.dimension != request.dimension
                    || tick - lastProbe.getOrDefault(player, -INTERVAL - 1L) < INTERVAL - 2) {
                return;
            }
            lastProbe.put(player, tick);
            WorldServer world = player.getServerForPlayer();
            for (Probe probe : request.probes) {
                MachineSnapshot result = read(world, player, probe.pos);
                if (result != null && result.structureVersion != 0 && result.structureVersion == probe.structureVersion) {
                    result = result.withStructure(Collections.emptyList());
                }
                channel.sendTo(new Reply(request.dimension, request.sequence, probe.pos, result), player);
            }
        });
    }

    private boolean updateWindow(EntityPlayerMP player, Watch watch) {
        TileEntity tile = watch.tile;
        if (!player.playerNetServerHandler.netManager.isChannelOpen() || player.openContainer != watch.container) return false;
        Map<ChunkPosition, MachineSnapshot> current = new HashMap<>();
        if (!tile.isInvalid() && tile.getWorldObj() == player.worldObj && watch.container.canInteractWith(player)) {
            if (gregTech && GregTechMachineProbe.isGregTech(tile)) {
                GregTechMachineProbe.window(tile, player, current);
            } else if (tile instanceof IFluidHandler) {
                ChunkPosition pos = new ChunkPosition(tile.xCoord, tile.yCoord, tile.zCoord);
                current.put(pos, ForgeMachineProbe.window((IFluidHandler) tile, pos));
            }
        }
        current.forEach((pos, snapshot) -> {
            MachineSnapshot previous = watch.last.remove(pos);
            if (previous == null || !snapshot.sameContents(previous)) {
                windows.sendTo(new Reply(player.dimension, watch.sequence, pos, snapshot), player);
            }
        });
        for (ChunkPosition removed : watch.last.keySet()) {
            windows.sendTo(new Reply(player.dimension, watch.sequence, removed, null), player);
        }
        watch.last = current;
        return true;
    }

    public static final class Watch implements IMessage {
        int window;
        int sequence;
        private Container container;
        private TileEntity tile;
        private Map<ChunkPosition, MachineSnapshot> last = new HashMap<>();

        public Watch() {}

        Watch(int window, int sequence) {
            this.window = window;
            this.sequence = sequence;
        }

        @Override
        public void fromBytes(ByteBuf buf) {
            window = buf.readInt();
            sequence = buf.readInt();
        }

        @Override
        public void toBytes(ByteBuf buf) {
            buf.writeInt(window);
            buf.writeInt(sequence);
        }
    }

    private MachineSnapshot read(WorldServer world, EntityPlayerMP player, ChunkPosition pos) {
        int x = pos.chunkPosX;
        int y = pos.chunkPosY;
        int z = pos.chunkPosZ;
        if (y < 0 || y >= world.getHeight() || !world.getChunkProvider().chunkExists(x >> 4, z >> 4)
                || !within(player, pos, MAX_CONTROLLER_DISTANCE)) {
            return null;
        }
        TileEntity tile = world.getTileEntity(x, y, z);
        if (tile == null || tile.isInvalid()) {
            return null;
        }
        if (gregTech && GregTechMachineProbe.isGregTech(tile)) {
            return GregTechMachineProbe.read(tile, player, pos);
        }
        if (!within(player, pos, MAX_DISTANCE)) {
            return null;
        }
        return ForgeMachineProbe.read(tile, player, pos);
    }

    static boolean within(EntityPlayerMP player, ChunkPosition pos, int range) {
        return player.getDistanceSq(pos.chunkPosX + 0.5, pos.chunkPosY + 0.5, pos.chunkPosZ + 0.5) <= range * range;
    }

    public static final class Request implements IMessage {
        int dimension;
        int sequence;
        List<Probe> probes;

        public Request() {}

        Request(int dimension, int sequence, List<Probe> probes) {
            this.dimension = dimension;
            this.sequence = sequence;
            this.probes = probes;
        }

        @Override
        public void fromBytes(ByteBuf buf) {
            dimension = buf.readInt();
            sequence = buf.readInt();
            int count = buf.readUnsignedByte();
            if (count > BATCH || buf.readableBytes() != count * 16) {
                throw new IllegalArgumentException("Invalid number of machine probes");
            }
            probes = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                probes.add(new Probe(readPos(buf), buf.readInt()));
            }
        }

        @Override
        public void toBytes(ByteBuf buf) {
            buf.writeInt(dimension);
            buf.writeInt(sequence);
            buf.writeByte(probes.size());
            for (Probe probe : probes) {
                writePos(buf, probe.pos);
                buf.writeInt(probe.structureVersion);
            }
        }
    }

    static final class Probe {
        final ChunkPosition pos;
        final int structureVersion;

        Probe(ChunkPosition pos, int structureVersion) {
            this.pos = pos;
            this.structureVersion = structureVersion;
        }
    }

    public static final class Reply implements IMessage {
        int dimension;
        int sequence;
        ChunkPosition pos;
        MachineSnapshot snapshot;

        public Reply() {}

        Reply(int dimension, int sequence, ChunkPosition pos, MachineSnapshot snapshot) {
            this.dimension = dimension;
            this.sequence = sequence;
            this.pos = pos;
            this.snapshot = snapshot;
        }

        @Override
        public void fromBytes(ByteBuf buf) {
            dimension = buf.readInt();
            sequence = buf.readInt();
            pos = readPos(buf);
            if (!buf.readBoolean()) {
                return;
            }
            boolean formed = buf.readBoolean();
            boolean separated = buf.readBoolean();
            boolean ordered = buf.readBoolean();
            int structureVersion = buf.readInt();
            int count = readSize(buf, MAX_STRUCTURE);
            List<ChunkPosition> structure = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                structure.add(readRelativePos(buf, pos));
            }
            count = readSize(buf, MAX_PORTS);
            List<MachineSnapshot.Port> ports = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                ChunkPosition portPos = readRelativePos(buf, pos);
                int kinds = buf.readUnsignedByte();
                int color = buf.readByte();
                boolean buffered = buf.readBoolean();
                boolean networked = buf.readBoolean();
                int index = buf.readByte();
                int fluidSlots = buf.readUnsignedShort();
                List<ItemStack> items = readItems(buf);
                List<FluidStack> fluids = readFluids(buf);
                ports.add(new MachineSnapshot.Port(portPos, kinds, color, buffered, networked, index, fluidSlots, items, fluids));
            }
            String recipeMap = buf.isReadable() ? ByteBufUtils.readUTF8String(buf) : null;
            MachineSnapshot.Process process = null;
            if (buf.isReadable()) {
                int elapsed = buf.readInt();
                int duration = buf.readInt();
                if (elapsed < 0 || duration <= 0 || elapsed > duration) {
                    throw new IllegalArgumentException("Invalid machine progress");
                }
                process = new MachineSnapshot.Process(elapsed, duration, buf.readBoolean(), readItems(buf), readFluids(buf));
            }
            snapshot = new MachineSnapshot(formed, separated, ordered, structureVersion, structure, ports, recipeMap, process);
        }

        private static List<ItemStack> readItems(ByteBuf buf) {
            int count = readSize(buf, MAX_STACKS);
            List<ItemStack> items = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                ItemStack stack = ItemStack.loadItemStackFromNBT(ByteBufUtils.readTag(buf));
                int amount = buf.readInt();
                if (stack != null && amount > 0) {
                    stack.stackSize = amount;
                    items.add(stack);
                }
            }
            return items;
        }

        private static List<FluidStack> readFluids(ByteBuf buf) {
            int count = readSize(buf, MAX_STACKS);
            List<FluidStack> fluids = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                FluidStack fluid = FluidStack.loadFluidStackFromNBT(ByteBufUtils.readTag(buf));
                if (fluid != null && fluid.amount > 0) fluids.add(fluid);
            }
            return fluids;
        }

        @Override
        public void toBytes(ByteBuf buf) {
            buf.writeInt(dimension);
            buf.writeInt(sequence);
            writePos(buf, pos);
            buf.writeBoolean(snapshot != null);
            if (snapshot == null) {
                return;
            }
            buf.writeBoolean(snapshot.formed);
            buf.writeBoolean(snapshot.separated);
            buf.writeBoolean(snapshot.ordered);
            buf.writeInt(snapshot.structureVersion);
            buf.writeShort(snapshot.structure.size());
            for (ChunkPosition member : snapshot.structure) {
                writeRelativePos(buf, pos, member);
            }
            buf.writeShort(snapshot.ports.size());
            for (MachineSnapshot.Port port : snapshot.ports) {
                writeRelativePos(buf, pos, port.pos);
                buf.writeByte(port.kinds);
                buf.writeByte(port.color);
                buf.writeBoolean(port.buffered);
                buf.writeBoolean(port.networked);
                buf.writeByte(port.index);
                buf.writeShort(port.fluidSlots);
                writeStacks(buf, port.items, port.fluids);
            }
            if (snapshot.recipeMap != null) {
                ByteBufUtils.writeUTF8String(buf, snapshot.recipeMap);
                MachineSnapshot.Process process = snapshot.process;
                if (process != null) {
                    buf.writeInt(process.elapsed);
                    buf.writeInt(process.duration);
                    buf.writeBoolean(process.running);
                    writeStacks(buf, process.items, process.fluids);
                }
            }
        }

        private static void writeStacks(ByteBuf buf, List<ItemStack> items, List<FluidStack> fluids) {
            buf.writeShort(items.size());
            for (ItemStack item : items) {
                ByteBufUtils.writeTag(buf, item.writeToNBT(new NBTTagCompound()));
                buf.writeInt(item.stackSize);
            }
            buf.writeShort(fluids.size());
            for (FluidStack fluid : fluids) {
                ByteBufUtils.writeTag(buf, fluid.writeToNBT(new NBTTagCompound()));
            }
        }
    }

    private static int readSize(ByteBuf buf, int limit) {
        int size = buf.readUnsignedShort();
        if (size > limit) {
            throw new IllegalArgumentException("Invalid machine snapshot size");
        }
        return size;
    }

    private static ChunkPosition readPos(ByteBuf buf) {
        return new ChunkPosition(buf.readInt(), buf.readInt(), buf.readInt());
    }

    private static void writePos(ByteBuf buf, ChunkPosition pos) {
        buf.writeInt(pos.chunkPosX);
        buf.writeInt(pos.chunkPosY);
        buf.writeInt(pos.chunkPosZ);
    }

    private static ChunkPosition readRelativePos(ByteBuf buf, ChunkPosition origin) {
        return new ChunkPosition(origin.chunkPosX + buf.readShort(), origin.chunkPosY + buf.readShort(),
                origin.chunkPosZ + buf.readShort());
    }

    private static void writeRelativePos(ByteBuf buf, ChunkPosition origin, ChunkPosition pos) {
        buf.writeShort(pos.chunkPosX - origin.chunkPosX);
        buf.writeShort(pos.chunkPosY - origin.chunkPosY);
        buf.writeShort(pos.chunkPosZ - origin.chunkPosZ);
    }
}
