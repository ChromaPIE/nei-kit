package cr.chromapie.neikit.preparation;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.Container;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.NetHandlerPlayServer;
import net.minecraft.network.PacketBuffer;
import net.minecraft.network.play.server.S2FPacketSetSlot;
import net.minecraft.util.ChatComponentTranslation;
import net.minecraftforge.fluids.FluidContainerRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.IFluidContainerItem;

import com.gtnewhorizon.gtnhlib.network.base.IPacket;
import com.gtnewhorizon.gtnhlib.network.base.NetworkChannel;

import appeng.api.config.SecurityPermissions;
import cpw.mods.fml.common.Loader;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

public final class PreparationFluidNetwork {
    static final String NAME = "neikit:fluid1";
    private static final NetworkChannel CHANNEL = new NetworkChannel(NAME);
    private static final int BATCH = 16;
    enum Move { SUBSCRIBE, PULL, FILL, RETURN }

    private PreparationFluidNetwork() {}

    static void initialize() {
        CHANNEL.toServer(new Action());
        CHANNEL.toClient(new Stock());
    }

    static boolean send(Move move, int window, FluidStack fluid) {
        return PreparationNetwork.send(CHANNEL, new Action(move, window, fluid));
    }

    static void sync(EntityPlayerMP player, List<FluidStack> fluids) {
        for (int start = 0; start < fluids.size() || start == 0; start += BATCH) {
            int end = Math.min(start + BATCH, fluids.size());
            CHANNEL.sendTo(new Stock(start == 0, end == fluids.size(), fluids.subList(start, end)), player);
        }
    }

    static void writeFluid(PacketBuffer buf, FluidStack fluid) throws IOException {
        buf.writeNBTTagCompoundToBuffer(fluid.writeToNBT(new NBTTagCompound()));
    }

    static FluidStack readFluid(PacketBuffer buf) throws IOException {
        NBTTagCompound tag = buf.readNBTTagCompoundFromBuffer();
        FluidStack fluid = tag == null ? null : FluidStack.loadFluidStackFromNBT(tag);
        if (fluid == null || fluid.amount <= 0) throw new IOException("Invalid preparation fluid");
        return fluid;
    }

    public static final class Action implements IPacket {
        private Move move;
        private int window;
        private FluidStack fluid;

        public Action() {}

        private Action(Move move, int window, FluidStack fluid) {
            this.move = move;
            this.window = window;
            this.fluid = fluid;
        }

        @Override
        public void encode(PacketBuffer buf) throws IOException {
            buf.writeByte(move.ordinal());
            if (move != Move.SUBSCRIBE) {
                buf.writeByte(window);
                writeFluid(buf, fluid);
            }
        }

        @Override
        public void decode(PacketBuffer buf) throws IOException {
            int action = buf.readUnsignedByte();
            if (action >= Move.values().length) throw new IOException("Invalid fluid move");
            move = Move.values()[action];
            if (move != Move.SUBSCRIBE) {
                window = buf.readUnsignedByte();
                fluid = readFluid(buf);
            }
        }

        @Override
        public IPacket executeServer(NetHandlerPlayServer handler) {
            EntityPlayerMP player = handler.playerEntity;
            PreparationStock stock = PreparationStock.of(player);
            if (move == Move.SUBSCRIBE) {
                stock.subscribeFluids(player);
                return null;
            }
            Container container = player.openContainer;
            if (!player.isEntityAlive() || !stock.fluidSubscribed() || container.windowId != window
                    || !container.canInteractWith(player) || !container.isPlayerNotUsingContainer(player)) return null;
            if (move == Move.PULL) {
                if (!Loader.isModLoaded("appliedenergistics2")) return null;
                AeAccess.Open opening = AeAccess.terminal(player, container);
                AeAccess access = opening.access;
                if (access == null) {
                    notice(player, opening.failure);
                } else {
                    if (access.link != null) MeConnection.of(stock).rememberTerminal(access.link);
                    if (pull(stock, access, fluid) == 0) {
                        notice(player, stock.fluidRoom(fluid) == 0 ? "fluid_full" : "fluid_unavailable");
                    }
                }
            } else if (container instanceof PreparationContainer) {
                int amount = Math.min(fluid.amount, stock.fluidAmount(fluid));
                if (amount == 0) return null;
                if (move == Move.FILL) fill(player, stock, new FluidStack(fluid, amount));
                else returnToNetwork(player, stock, amount);
            }
            container.detectAndSendChanges();
            stock.sync(player);
            return null;
        }

        private void returnToNetwork(EntityPlayerMP player, PreparationStock stock, int amount) {
            if (player.inventory.getItemStack() != null) return;
            AeAccess.Link link = stock.meConnection == null ? null : stock.meConnection.returnLink();
            if (link == null) {
                notice(player, "me_terminal");
                return;
            }
            AeAccess.Open opening = link.open(player, SecurityPermissions.INJECT);
            if (opening.access == null) notice(player, opening.failure);
            else {
                int returned = opening.access.put(fluid, amount);
                stock.changeFluid(fluid, -returned);
                if (returned < amount) notice(player, "fluid_return_short");
            }
        }
    }

    static int pull(PreparationStock stock, AeAccess access, FluidStack fluid) {
        int amount = Math.min(stock.fluidRoom(fluid), fluid.amount);
        if (amount == 0) return 0;
        int taken = access.take(fluid, amount);
        stock.changeFluid(fluid, taken);
        return taken;
    }

    static void notice(EntityPlayerMP player, String key) {
        player.addChatMessage(new ChatComponentTranslation("neikit.preparation." + key));
    }

    private static void fill(EntityPlayerMP player, PreparationStock stock, FluidStack fluid) {
        ItemStack hand = player.inventory.getItemStack();
        if (hand == null) return;
        ItemStack filled = StockMoves.copyWithCount(hand, 1);
        if (filled.getItem() instanceof IFluidContainerItem) {
            IFluidContainerItem container = (IFluidContainerItem) filled.getItem();
            if (container.getFluid(filled) != null || container.fill(filled, fluid.copy(), true) <= 0) return;
        } else filled = FluidContainerRegistry.fillFluidContainer(fluid, filled);
        FluidStack actual = filled == null ? null : FluidContainerRegistry.getFluidForFilledItem(filled);
        if (filled != null && filled.getItem() instanceof IFluidContainerItem) {
            actual = ((IFluidContainerItem) filled.getItem()).getFluid(filled);
        }
        if (!fluid.isFluidEqual(actual) || actual.amount <= 0 || actual.amount > fluid.amount) return;
        if (hand.stackSize == 1) player.inventory.setItemStack(filled);
        else {
            if (StockMoves.playerRoom(player.inventory, filled) < filled.stackSize) return;
            StockMoves.putInPlayer(player.inventory, filled);
            hand.stackSize--;
        }
        stock.changeFluid(fluid, -actual.amount);
        player.inventory.markDirty();
        player.playerNetServerHandler.sendPacket(new S2FPacketSetSlot(-1, -1, player.inventory.getItemStack()));
    }

    public static final class Stock implements IPacket {
        private boolean reset;
        private boolean last;
        private List<FluidStack> fluids;

        public Stock() {}

        private Stock(boolean reset, boolean last, List<FluidStack> fluids) {
            this.reset = reset;
            this.last = last;
            this.fluids = fluids;
        }

        @Override
        public void encode(PacketBuffer buf) throws IOException {
            buf.writeBoolean(reset).writeBoolean(last).writeByte(fluids.size());
            for (FluidStack fluid : fluids) writeFluid(buf, fluid);
        }

        @Override
        public void decode(PacketBuffer buf) throws IOException {
            reset = buf.readBoolean();
            last = buf.readBoolean();
            int count = buf.readUnsignedByte();
            if (count > BATCH) throw new IOException("Invalid preparation fluid snapshot");
            fluids = new ArrayList<>(count);
            for (int i = 0; i < count; i++) fluids.add(readFluid(buf));
        }

        @Override
        @SideOnly(Side.CLIENT)
        public IPacket executeClient(NetHandlerPlayClient handler) {
            PreparationClient.receiveFluids(handler, reset, last, fluids);
            return null;
        }
    }
}
