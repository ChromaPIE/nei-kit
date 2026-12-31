package cr.chromapie.neikit.preparation;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.Container;
import net.minecraft.item.ItemStack;
import net.minecraft.network.NetHandlerPlayServer;
import net.minecraft.network.PacketBuffer;
import net.minecraft.network.play.server.S2FPacketSetSlot;
import net.minecraft.util.ChatComponentTranslation;

import com.gtnewhorizon.gtnhlib.network.base.IPacket;
import com.gtnewhorizon.gtnhlib.network.base.NetworkChannel;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import io.netty.buffer.Unpooled;

public final class PreparationNetwork {
    static final String NAME = "neikit:prep2";
    static final String BATCH_NAME = "neikit:batch1";
    static final String WORKBENCH_NAME = "neikit:bench1";
    static final String DEPOSIT_NAME = "neikit:deposit1";
    private static final int STOCK_BATCH = 16;
    private static final int CLIENT_PAYLOAD_LIMIT = 32766;
    private static final NetworkChannel CHANNEL = new NetworkChannel(NAME);
    private static final NetworkChannel BATCH_CHANNEL = new NetworkChannel(BATCH_NAME);
    private static final NetworkChannel WORKBENCH_CHANNEL = new NetworkChannel(WORKBENCH_NAME);
    private static final NetworkChannel DEPOSIT_CHANNEL = new NetworkChannel(DEPOSIT_NAME);

    private PreparationNetwork() {}

    static void initialize() {
        CHANNEL.toServer(new Subscribe());
        CHANNEL.toServer(new Pull());
        CHANNEL.toServer(new Workbench());
        CHANNEL.toClient(new Stock());
        CHANNEL.toClient(new WorkbenchResult());
        CHANNEL.toServer(new Take());
        CHANNEL.toClient(new TakeResult());
        BATCH_CHANNEL.toServer(new Batch());
        BATCH_CHANNEL.toClient(new BatchResult());
        WORKBENCH_CHANNEL.toServer(new Workbench());
        DEPOSIT_CHANNEL.toServer(new Deposit());
    }

    static boolean sendWorkbench(Workbench packet, boolean nativeWorkbench) {
        return send(nativeWorkbench ? WORKBENCH_CHANNEL : CHANNEL, packet);
    }

    static boolean sendDeposit(Deposit packet) {
        return send(DEPOSIT_CHANNEL, packet);
    }

    static boolean send(IPacket packet) {
        return send(CHANNEL, packet);
    }

    public static boolean send(NetworkChannel channel, IPacket packet) {
        // Legacy C17 packets reserve one byte for the SimpleImpl discriminator.
        PacketBuffer buffer = new PacketBuffer(Unpooled.buffer());
        try {
            packet.encode(buffer);
            if (buffer.writerIndex() + 1 > CLIENT_PAYLOAD_LIMIT) return false;
        } catch (IOException e) {
            return false;
        } finally {
            buffer.release();
        }
        channel.sendToServer(packet);
        return true;
    }

    static void sendStock(EntityPlayerMP player, int capacity, List<SlotUpdate> changes, boolean reset, long version) {
        for (int start = 0; start < changes.size() || start == 0; start += STOCK_BATCH) {
            int end = Math.min(changes.size(), start + STOCK_BATCH);
            CHANNEL.sendTo(new Stock(capacity, reset && start == 0, end == changes.size(),
                    changes.subList(start, end), version), player);
        }
    }

    public static final class Subscribe implements IPacket {
        private Boolean mainInventoryOnly;

        public Subscribe() {}

        Subscribe(Boolean mainInventoryOnly) {
            this.mainInventoryOnly = mainInventoryOnly;
        }

        @Override
        public void encode(PacketBuffer buf) {
            if (mainInventoryOnly != null) buf.writeBoolean(mainInventoryOnly);
        }

        @Override
        public void decode(PacketBuffer buf) {
            mainInventoryOnly = buf.isReadable() ? buf.readBoolean() : null;
        }

        @Override
        public IPacket executeServer(NetHandlerPlayServer handler) {
            PreparationStock.of(handler.playerEntity).subscribe(handler.playerEntity, mainInventoryOnly);
            return null;
        }
    }

    public static final class Deposit implements IPacket {
        private int window;
        private long version;
        private final int[] counts = new int[StockMoves.MAIN_INVENTORY_SLOTS];
        private final ItemStack[] expected = new ItemStack[counts.length];

        public Deposit() {}

        Deposit(int window, long version, ItemStack[] inventory, int[] amounts) {
            this.window = window;
            this.version = version;
            for (int i = 0; i < counts.length; i++) {
                counts[i] = amounts[i];
                if (counts[i] > 0) expected[i] = inventory[StockMoves.HOTBAR_SLOTS + i].copy();
            }
        }

        @Override
        public void encode(PacketBuffer buf) throws IOException {
            buf.writeByte(window).writeLong(version);
            for (int i = 0; i < counts.length; i++) {
                buf.writeInt(counts[i]);
                if (counts[i] > 0) {
                    buf.writeItemStackToBuffer(expected[i]);
                    buf.writeInt(expected[i].stackSize);
                }
            }
        }

        @Override
        public void decode(PacketBuffer buf) throws IOException {
            window = buf.readUnsignedByte();
            version = buf.readLong();
            for (int i = 0; i < counts.length; i++) {
                int count = buf.readInt();
                counts[i] = count;
                if (count < 0) throw new IOException("Invalid preparation deposit count");
                if (count == 0) continue;
                ItemStack stack = buf.readItemStackFromBuffer();
                int size = buf.readInt();
                if (stack == null || size < count) throw new IOException("Invalid preparation deposit stack");
                stack.stackSize = size;
                expected[i] = stack;
            }
        }

        @Override
        public IPacket executeServer(NetHandlerPlayServer handler) {
            EntityPlayerMP player = handler.playerEntity;
            Container open = player.openContainer;
            if (open == null || open.windowId != window || !player.isEntityAlive()
                    || open != player.inventoryContainer && !(open instanceof PreparationContainer)
                    || player.inventory.getItemStack() != null || !open.canInteractWith(player)
                    || !open.isPlayerNotUsingContainer(player)) return null;
            PreparationStock stock = PreparationStock.of(player);
            if (stock == null || !stock.subscribed()) return null;
            stock.sync(player);
            int moved = stock.hasStockVersion(version) ? stock.deposit(player.inventory, counts, expected) : -1;
            if (moved > 0) {
                stock.noteStored(moved);
                open.detectAndSendChanges();
                stock.sync(player);
            } else {
                player.addChatMessage(new ChatComponentTranslation(moved == 0
                        ? "neikit.preparation.deposit_full" : "neikit.preparation.deposit_changed"));
            }
            return null;
        }
    }

    static boolean sendBatch(Batch packet) {
        return send(BATCH_CHANNEL, packet);
    }

    public static final class Batch implements IPacket {
        private int window;
        private int requestId;
        private List<ItemStack> requests;

        public Batch() {}

        Batch(int window, int requestId, List<ItemStack> requests) {
            this.window = window;
            this.requestId = requestId;
            this.requests = requests;
        }

        @Override
        public void encode(PacketBuffer buf) throws IOException {
            buf.writeByte(window).writeInt(requestId);
            writeItems(buf, requests);
        }

        @Override
        public void decode(PacketBuffer buf) throws IOException {
            window = buf.readUnsignedByte();
            requestId = buf.readInt();
            requests = readItems(buf, 255);
        }

        @Override
        public IPacket executeServer(NetHandlerPlayServer handler) {
            EntityPlayerMP player = handler.playerEntity;
            Container open = player.openContainer;
            boolean moved = open instanceof PreparationContainer && open.windowId == window && player.isEntityAlive()
                    && player.inventory.getItemStack() == null && open.canInteractWith(player)
                    && open.isPlayerNotUsingContainer(player)
                    && ((PreparationContainer) open).stock.transferBatch(player, requests);
            if (moved) {
                open.detectAndSendChanges();
                ((PreparationContainer) open).stock.sync(player);
            }
            BATCH_CHANNEL.sendTo(new BatchResult(requestId, moved), player);
            return null;
        }
    }

    public static final class BatchResult implements IPacket {
        private int requestId;
        private boolean moved;

        public BatchResult() {}

        private BatchResult(int requestId, boolean moved) {
            this.requestId = requestId;
            this.moved = moved;
        }

        @Override
        public void encode(PacketBuffer buf) {
            buf.writeInt(requestId).writeBoolean(moved);
        }

        @Override
        public void decode(PacketBuffer buf) {
            requestId = buf.readInt();
            moved = buf.readBoolean();
        }

        @Override
        @SideOnly(Side.CLIENT)
        public IPacket executeClient(NetHandlerPlayClient handler) {
            PreparationClient.batchResult(handler, requestId, moved);
            return null;
        }
    }

    private static void writeItems(PacketBuffer buf, List<ItemStack> requests) throws IOException {
        if (requests.size() > 255) throw new IOException("Too many preparation items");
        buf.writeByte(requests.size());
        for (ItemStack stack : requests) {
            buf.writeItemStackToBuffer(stack);
            buf.writeInt(stack.stackSize);
        }
    }

    private static List<ItemStack> readItems(PacketBuffer buf, int limit) throws IOException {
        int count = buf.readUnsignedByte();
        if (count > limit) throw new IOException("Invalid preparation pull");
        List<ItemStack> items = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            ItemStack stack = buf.readItemStackFromBuffer();
            int amount = buf.readInt();
            if (stack == null || amount <= 0) throw new IOException("Invalid preparation item");
            stack.stackSize = amount;
            items.add(stack);
        }
        return items;
    }

    public static final class Pull implements IPacket {
        private static final int BATCH = 12;
        private int window;
        private PullPriority priority;
        private List<ItemStack> requests;

        public Pull() {}

        private Pull(int window, PullPriority priority, List<ItemStack> requests) {
            this.window = window;
            this.priority = priority;
            this.requests = requests;
        }

        static boolean sendItems(int window, PullPriority priority, List<ItemStack> requests) {
            boolean allSent = true;
            for (int start = 0; start < requests.size(); start += BATCH) {
                allSent &= sendBatch(window, priority, requests.subList(start, Math.min(start + BATCH, requests.size())));
            }
            return allSent;
        }

        private static boolean sendBatch(int window, PullPriority priority, List<ItemStack> requests) {
            if (send(new Pull(window, priority, requests))) return true;
            if (requests.size() == 1) return false;
            int middle = requests.size() / 2;
            boolean first = sendBatch(window, priority, requests.subList(0, middle));
            return sendBatch(window, priority, requests.subList(middle, requests.size())) && first;
        }

        @Override
        public void encode(PacketBuffer buf) throws IOException {
            buf.writeByte(window).writeByte(priority.ordinal());
            writeItems(buf, requests);
        }

        @Override
        public void decode(PacketBuffer buf) throws IOException {
            window = buf.readUnsignedByte();
            int mode = buf.readUnsignedByte();
            if (mode >= PullPriority.values().length) throw new IOException("Invalid preparation pull");
            priority = PullPriority.values()[mode];
            requests = readItems(buf, BATCH);
        }

        @Override
        public IPacket executeServer(NetHandlerPlayServer handler) {
            EntityPlayerMP player = handler.playerEntity;
            Container container = player.openContainer;
            if (player.isEntityAlive() && container.windowId == window) {
                PreparationSources.pull(player, container, priority, requests);
            }
            return null;
        }
    }

    public static final class Take implements IPacket {
        private int window;
        private int requestId;
        private int source;
        private ItemStack expected;
        private int amount;
        private int mode;
        private int button;

        public Take() {}

        Take(int window, int requestId, int source, ItemStack expected, int amount, int mode, int button) {
            this.window = window;
            this.requestId = requestId;
            this.source = source;
            this.expected = expected;
            this.amount = amount;
            this.mode = mode;
            this.button = button;
        }

        @Override
        public void encode(PacketBuffer buf) throws IOException {
            buf.writeByte(window).writeInt(requestId).writeShort(source).writeByte(amount).writeByte(mode).writeByte(button);
            buf.writeItemStackToBuffer(expected);
        }

        @Override
        public void decode(PacketBuffer buf) throws IOException {
            window = buf.readUnsignedByte();
            requestId = buf.readInt();
            source = buf.readUnsignedShort();
            amount = buf.readUnsignedByte();
            mode = buf.readUnsignedByte();
            button = buf.readUnsignedByte();
            expected = buf.readItemStackFromBuffer();
        }

        @Override
        public IPacket executeServer(NetHandlerPlayServer handler) {
            EntityPlayerMP player = handler.playerEntity;
            Container open = player.openContainer;
            int taken = 0;
            if (open instanceof PreparationContainer && window == open.windowId && source < PreparationStock.SIZE
                    && player.isEntityAlive() && open.canInteractWith(player) && open.isPlayerNotUsingContainer(player)) {
                PreparationContainer container = (PreparationContainer) open;
                taken = container.stock.takeSlice(player, source, expected, amount, mode, button);
            }
            CHANNEL.sendTo(new TakeResult(window, requestId, taken), player);
            if (taken > 0) {
                open.detectAndSendChanges();
                if (mode == 0 || mode == 6) {
                    player.playerNetServerHandler.sendPacket(new S2FPacketSetSlot(-1, -1, player.inventory.getItemStack()));
                }
                ((PreparationContainer) open).stock.sync(player);
            }
            return null;
        }
    }

    public static final class TakeResult implements IPacket {
        private int window;
        private int requestId;
        private int count;

        public TakeResult() {}

        private TakeResult(int window, int requestId, int count) {
            this.window = window;
            this.requestId = requestId;
            this.count = count;
        }

        @Override
        public void encode(PacketBuffer buf) {
            buf.writeByte(window).writeInt(requestId).writeByte(count);
        }

        @Override
        public void decode(PacketBuffer buf) {
            window = buf.readUnsignedByte();
            requestId = buf.readInt();
            count = buf.readUnsignedByte();
        }

        @Override
        @SideOnly(Side.CLIENT)
        public IPacket executeClient(NetHandlerPlayClient handler) {
            PreparationClient.taken(handler, window, requestId, count);
            return null;
        }
    }

    static final class SlotUpdate {
        final int index;
        final ItemStack stack;

        SlotUpdate(int index, ItemStack stack) {
            this.index = index;
            this.stack = stack;
        }
    }

    public static final class Stock implements IPacket {
        int capacity;
        long version;
        boolean reset;
        boolean last;
        List<SlotUpdate> slots;

        public Stock() {}

        private Stock(int capacity, boolean reset, boolean last, List<SlotUpdate> slots, long version) {
            this.version = version;
            this.capacity = capacity;
            this.reset = reset;
            this.last = last;
            this.slots = slots;
        }

        @Override
        public void encode(PacketBuffer buf) throws IOException {
            buf.writeShort(capacity).writeBoolean(reset).writeBoolean(last).writeByte(slots.size());
            for (SlotUpdate slot : slots) {
                buf.writeShort(slot.index);
                buf.writeItemStackToBuffer(slot.stack);
            }
            if (last && version != 0) buf.writeLong(version);
        }

        @Override
        public void decode(PacketBuffer buf) throws IOException {
            capacity = buf.readUnsignedShort();
            reset = buf.readBoolean();
            last = buf.readBoolean();
            int count = buf.readUnsignedByte();
            if (capacity > PreparationStock.SIZE || count > STOCK_BATCH) throw new IOException("Invalid preparation stock");
            slots = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                int index = buf.readUnsignedShort();
                if (index >= PreparationStock.SIZE) throw new IOException("Invalid preparation slot");
                slots.add(new SlotUpdate(index, buf.readItemStackFromBuffer()));
            }
            version = last && buf.isReadable() ? buf.readLong() : 0;
        }

        @Override
        @SideOnly(Side.CLIENT)
        public IPacket executeClient(NetHandlerPlayClient handler) {
            PreparationClient.receiveStock(handler, this);
            return null;
        }
    }

    public static final class Workbench implements IPacket {
        private int window;
        private int requestId;
        private int crafts;
        private ItemStack[] grid;
        private ItemStack result;

        public Workbench() {}

        Workbench(int window, int requestId, int crafts, ItemStack[] grid, ItemStack result) {
            this.window = window;
            this.requestId = requestId;
            this.crafts = crafts;
            this.grid = grid;
            this.result = result;
        }

        @Override
        public void encode(PacketBuffer buf) throws IOException {
            buf.writeByte(window).writeInt(requestId).writeByte(crafts);
            for (ItemStack stack : grid) buf.writeItemStackToBuffer(stack);
            buf.writeItemStackToBuffer(result);
        }

        @Override
        public void decode(PacketBuffer buf) throws IOException {
            window = buf.readUnsignedByte();
            requestId = buf.readInt();
            crafts = buf.readUnsignedByte();
            if (crafts > 64) throw new IOException("Invalid preparation craft count");
            grid = new ItemStack[9];
            for (int i = 0; i < grid.length; i++) grid[i] = buf.readItemStackFromBuffer();
            result = buf.readItemStackFromBuffer();
        }

        @Override
        public IPacket executeServer(NetHandlerPlayServer handler) {
            EntityPlayerMP player = handler.playerEntity;
            int done = 0;
            Container open = player.openContainer;
            if (player.isEntityAlive() && open != null && open.windowId == window
                    && player.inventory.getItemStack() == null) {
                PreparationWorkbench workbench = PreparationWorkbench.of(open);
                if ((open instanceof PreparationContainer || workbench != null) && open.canInteractWith(player)
                        && open.isPlayerNotUsingContainer(player)) {
                    PreparationStock stock;
                    if (open instanceof PreparationContainer) {
                        PreparationContainer container = (PreparationContainer) open;
                        stock = container.stock;
                        done = container.process(grid, result, crafts, requestId == 0);
                    } else {
                        stock = PreparationStock.of(player);
                        if (stock != null && stock.subscribed()) {
                            done = workbench.process(player, stock, grid, result, crafts, requestId == 0);
                        }
                    }
                    if (stock != null) {
                        open.detectAndSendChanges();
                        stock.sync(player);
                    }
                }
            }
            if (requestId != 0) CHANNEL.sendTo(new WorkbenchResult(requestId, done), player);
            return null;
        }
    }

    public static final class WorkbenchResult implements IPacket {
        private int requestId;
        private int crafted;

        public WorkbenchResult() {}

        private WorkbenchResult(int requestId, int crafted) {
            this.requestId = requestId;
            this.crafted = crafted;
        }

        @Override
        public void encode(PacketBuffer buf) {
            buf.writeInt(requestId).writeByte(crafted);
        }

        @Override
        public void decode(PacketBuffer buf) {
            requestId = buf.readInt();
            crafted = buf.readUnsignedByte();
        }

        @Override
        @SideOnly(Side.CLIENT)
        public IPacket executeClient(NetHandlerPlayClient handler) {
            PreparationClient.crafted(handler, requestId, crafted);
            return null;
        }
    }
}
