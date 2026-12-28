package cr.chromapie.neikit.transfer;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.Container;
import net.minecraft.network.NetHandlerPlayServer;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.PacketBuffer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ChatComponentTranslation;
import net.minecraft.world.ChunkPosition;

import com.gtnewhorizon.gtnhlib.network.base.IPacket;
import com.gtnewhorizon.gtnhlib.network.base.NetworkChannel;

import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
import cpw.mods.fml.common.network.FMLNetworkEvent;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import cr.chromapie.neikit.MachineSnapshot;
import cr.chromapie.neikit.MachineWindow;
import cr.chromapie.neikit.preparation.PreparationNetwork;
import cr.chromapie.neikit.transfer.TransferPlanner.Stock;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.metatileentity.MetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEBasicMachine;
import gregtech.api.metatileentity.implementations.MTEMultiBlockBase;
import gregtech.api.recipe.RecipeMaps;
import gregtech.api.util.GTModHandler;
import gregtech.common.items.ItemIntegratedCircuit;

public final class TransferNetwork {
    private static final String NAME = "neikit:gt1";
    private static final NetworkChannel CHANNEL = new NetworkChannel(NAME);
    private static volatile NetworkManager remote;
    private static final Map<EntityPlayerMP, List<Processing>> processing = new HashMap<>();

    private TransferNetwork() {}

    public static void initialize() {
        CHANNEL.toServer(new Request());
        CHANNEL.toClient(new Reply());
        FMLCommonHandler.instance().bus().register(new TransferNetwork());
    }

    @SubscribeEvent
    public void registration(FMLNetworkEvent.CustomPacketRegistrationEvent<?> event) {
        if (event.side == Side.CLIENT && event.registrations.contains(NAME)) {
            remote = "REGISTER".equals(event.operation) ? event.manager : null;
        }
    }

    @SubscribeEvent
    @SideOnly(Side.CLIENT)
    public void disconnected(FMLNetworkEvent.ClientDisconnectionFromServerEvent event) {
        if (remote == event.manager) {
            remote = null;
            TransferOverlay.disconnect();
        }
    }

    public static boolean connected(NetworkManager manager) {
        return manager != null && manager == remote;
    }

    static boolean send(int window, int id, ChunkPosition pos, String map, MachineRecipe recipe, int crafts) {
        Request request = new Request();
        request.pos = pos;
        request.map = map;
        request.window = window;
        request.id = id;
        request.recipe = recipe;
        request.crafts = crafts;
        return PreparationNetwork.send(CHANNEL, request);
    }

    static void reply(EntityPlayerMP player, int id, int count) {
        if (id == 0) return;
        Reply reply = new Reply();
        reply.id = id;
        reply.count = count;
        CHANNEL.sendTo(reply, player);
    }

    public static final class Request implements IPacket {
        int window;
        ChunkPosition pos;
        String map;
        int id;
        int crafts;
        MachineRecipe recipe;

        @Override
        public void encode(PacketBuffer buffer) throws IOException {
            buffer.writeByte(window).writeInt(id).writeInt(crafts);
            buffer.writeInt(pos.chunkPosX).writeInt(pos.chunkPosY).writeInt(pos.chunkPosZ);
            buffer.writeStringToBuffer(map == null ? "" : map);
            recipe.write(buffer);
        }

        @Override
        public void decode(PacketBuffer buffer) throws IOException {
            window = buffer.readUnsignedByte();
            id = buffer.readInt();
            crafts = buffer.readInt();
            if (crafts < 0) throw new IOException("Invalid craft count");
            pos = new ChunkPosition(buffer.readInt(), buffer.readInt(), buffer.readInt());
            map = buffer.readStringFromBuffer(256);
            if (map.isEmpty()) map = null;
            recipe = MachineRecipe.read(buffer);
        }

        @Override
        public IPacket executeServer(NetHandlerPlayServer handler) {
            EntityPlayerMP player = handler.playerEntity;
            if (!load(player)) reply(player, id, 0);
            return null;
        }

        private boolean load(EntityPlayerMP player) {
            Container container = player.openContainer;
            if (container == player.inventoryContainer || container.windowId != window || !container.canInteractWith(player)
                    || !container.isPlayerNotUsingContainer(player) || player.inventory.getItemStack() != null
                    || recipe.circuit < -1 || recipe.circuit > ItemIntegratedCircuit.MAX_CIRCUIT_NUMBER) return false;
            TileEntity tile = MachineWindow.tile(container);
            MachineSnapshot snapshot = MachineWindow.controllers(tile, player).get(pos);
            if (snapshot == null || !snapshot.formed || recipe.ordered != snapshot.ordered
                    || !Objects.equals(snapshot.recipeMap, map)) return false;
            MetaTileEntity controller = MachinePorts.machine(player.worldObj, pos);
            List<Processing> running = processing.get(player);
            if (running != null && running.stream().anyMatch(task -> task.ports.controller == controller)) return false;
            if (controller instanceof MTEBasicMachine) {
                MTEBasicMachine basic = (MTEBasicMachine) controller;
                if (basic != ((IGregTechTileEntity) tile).getMetaTileEntity()
                        || basic.getRecipeMap() == null || recipe.fluids.size() > 1) return false;
                if (basic.getCapacity() <= 0) recipe.fluids.clear();
            } else if (!(controller instanceof MTEMultiBlockBase) || !((MTEMultiBlockBase) controller).mMachine) return false;
            if (RecipeMaps.furnaceRecipes.unlocalizedName.equals(map) && !smelting()) return false;
            ChunkPosition opened = new ChunkPosition(tile.xCoord, tile.yCoord, tile.zCoord);
            TransferPlanner.Failure failure = TransferPlanner.Failure.MISSING;
            MachinePorts selected = null;
            Stock before = null;
            Stock after = null;
            int bestAdded = 0;
            for (List<MachineSnapshot.Port> group : snapshot.inputGroups(opened.equals(pos) ? null : opened)) {
                MachinePorts ports = new MachinePorts(player, recipe, controller, group, opened);
                if (!ports.canConfigure()) continue;
                Stock stock = ports.snapshot(true);
                TransferPlanner planner = ports.planner(stock);
                Stock plan = planner.plan(crafts, id != 0);
                if (plan == null) {
                    if (planner.failure != TransferPlanner.Failure.MISSING) failure = planner.failure;
                    continue;
                }
                int added = id == 0 ? plan.crafts - planner.currentCrafts() : Math.min(crafts, plan.crafts);
                if (after == null || added > bestAdded || added == bestAdded && plan.moved < after.moved) {
                    selected = ports;
                    before = stock;
                    after = plan;
                    bestAdded = added;
                }
            }
            if (selected == null) {
                if (failure == TransferPlanner.Failure.NO_ROOM) player.addChatMessage(new ChatComponentTranslation("neikit.machine.no_room"));
                if (failure == TransferPlanner.Failure.OTHER_FLUID) player.addChatMessage(new ChatComponentTranslation("neikit.machine.other_fluid"));
                return false;
            }
            if (!selected.apply(before, after)) return false;
            if (id != 0) processing.computeIfAbsent(player, key -> new ArrayList<>()).add(new Processing(selected, id, after.crafts));
            return true;
        }

        private boolean smelting() {
            return recipe.inputs.size() == 1 && recipe.inputs.get(0).amount == 1 && recipe.special == null
                    && recipe.fluids.isEmpty() && recipe.circuit == -1 && recipe.inputs.get(0).choices.stream()
                            .allMatch(input -> GTModHandler.getSmeltingOutput(input.copy(), false, null) != null);
        }
    }

    @SubscribeEvent
    public void tick(TickEvent.ServerTickEvent event) {
        if (event.phase == TickEvent.Phase.END) {
            processing.entrySet().removeIf(entry -> {
                entry.getValue().removeIf(task -> task.finished(entry.getKey()));
                return entry.getValue().isEmpty();
            });
        }
    }

    private static final class Processing {
        final MachinePorts ports;
        final int id;
        final int crafts;
        int idle;
        int ticks;
        boolean ran;

        Processing(MachinePorts ports, int id, int crafts) {
            this.ports = ports;
            this.id = id;
            this.crafts = crafts;
        }

        boolean finished(EntityPlayerMP player) {
            if (!player.playerNetServerHandler.netManager.isChannelOpen()) return true;
            if (!ports.controller.isValid()) {
                reply(player, id, 0);
                return true;
            }
            if (ports.running()) {
                ran = true;
                idle = 0;
            }
            else idle++;
            if (idle < (ran ? 3 : 20)) {
                if (++ticks % 80 == 0) reply(player, id, -1);
                return false;
            }
            int left = ports.planner(ports.snapshot(false)).currentCrafts();
            reply(player, id, ran ? Math.max(0, crafts - left) : 0);
            return true;
        }
    }

    public static final class Reply implements IPacket {
        int id;
        int count;

        @Override
        public void encode(PacketBuffer buffer) {
            buffer.writeInt(id).writeInt(count);
        }

        @Override
        public void decode(PacketBuffer buffer) {
            id = buffer.readInt();
            count = buffer.readInt();
        }

        @Override
        @SideOnly(Side.CLIENT)
        public IPacket executeClient(NetHandlerPlayClient handler) {
            if (handler.getNetworkManager() == remote) TransferOverlay.processed(id, count);
            return null;
        }
    }
}
