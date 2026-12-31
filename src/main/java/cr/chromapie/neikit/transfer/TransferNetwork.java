package cr.chromapie.neikit.transfer;

import static cr.chromapie.neikit.NeiKit.DEBUG_AUTO_TRANSFER;

import java.io.IOException;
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

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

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
import cr.chromapie.neikit.NeiKit;
import cr.chromapie.neikit.preparation.PreparationNetwork;
import cr.chromapie.neikit.transfer.MachineRecipe.Ingredient;
import cr.chromapie.neikit.transfer.TransferPlanner.Stock;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.metatileentity.MetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEBasicMachine;
import gregtech.api.metatileentity.implementations.MTEMultiBlockBase;
import gregtech.api.recipe.RecipeMaps;
import gregtech.api.util.GTModHandler;
import gregtech.common.items.ItemIntegratedCircuit;

public final class TransferNetwork {
    static final Logger LOG = LogManager.getLogger(NeiKit.MOD_ID);
    private static final String NAME = "neikit:gt1";
    private static final String PROGRESS_NAME = "neikit:gt2";
    private static final NetworkChannel CHANNEL = new NetworkChannel(NAME);
    private static final NetworkChannel PROGRESS_CHANNEL = new NetworkChannel(PROGRESS_NAME);
    private static volatile NetworkManager remote;
    private static volatile NetworkManager progressRemote;
    private static final Map<NetHandlerPlayServer, Integer> lastRequests = new HashMap<>();
    private static final Map<MetaTileEntity, Processing> processing = new HashMap<>();

    private TransferNetwork() {}

    public static void initialize() {
        CHANNEL.toServer(new Request());
        CHANNEL.toClient(new Reply());
        PROGRESS_CHANNEL.toServer(new TrackedRequest());
        PROGRESS_CHANNEL.toClient(new Update());
        FMLCommonHandler.instance().bus().register(new TransferNetwork());
    }

    @SubscribeEvent
    public void registration(FMLNetworkEvent.CustomPacketRegistrationEvent<?> event) {
        if (event.side != Side.CLIENT) return;
        NetworkManager manager = "REGISTER".equals(event.operation) ? event.manager : null;
        if (event.registrations.contains(NAME)) remote = manager;
        if (event.registrations.contains(PROGRESS_NAME)) progressRemote = manager;
    }

    @SubscribeEvent
    @SideOnly(Side.CLIENT)
    public void disconnected(FMLNetworkEvent.ClientDisconnectionFromServerEvent event) {
        if (remote == event.manager) remote = null;
        if (progressRemote == event.manager) progressRemote = null;
        TransferOverlay.disconnect();
    }

    public static boolean connected(NetworkManager manager) {
        return manager != null && manager == remote;
    }

    static boolean progressAvailable() {
        return progressRemote != null && progressRemote == remote;
    }

    static boolean send(int window, int id, int dimension, ChunkPosition pos, String map, MachineRecipe recipe,
            int crafts, MachineWork.Expected expected) {
        boolean tracked = expected != null;
        Request request = tracked ? new TrackedRequest(dimension, expected) : new Request();
        request.pos = pos;
        request.map = map;
        request.window = window;
        request.id = id;
        request.recipe = recipe;
        request.crafts = crafts;
        return PreparationNetwork.send(tracked ? PROGRESS_CHANNEL : CHANNEL, request);
    }

    static void reply(EntityPlayerMP player, int id, int count) {
        if (id == 0) return;
        Reply reply = new Reply();
        reply.id = id;
        reply.count = count;
        CHANNEL.sendTo(reply, player);
    }

    public static class Request implements IPacket {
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
            if (id != 0) {
                // Request IDs increase for the lifetime of the connection.
                if (id <= lastRequests.getOrDefault(handler, 0)) {
                    if (DEBUG_AUTO_TRANSFER) LOG.debug("Ignored repeated machine batch {}", id);
                    return null;
                }
                lastRequests.put(handler, id);
            }
            if (!load(handler)) respond(handler.playerEntity, null, true);
            return null;
        }

        void respond(EntityPlayerMP player, MachineWork work, boolean finished) {
            int completed = work == null ? 0 : work.completed;
            reply(player, id, finished ? completed : -1);
        }

        private boolean reject(String reason) {
            if (DEBUG_AUTO_TRANSFER && id != 0) LOG.debug("Machine batch {} rejected ({})", id, reason);
            return false;
        }

        private boolean load(NetHandlerPlayServer handler) {
            EntityPlayerMP player = handler.playerEntity;
            if (id != 0 && crafts == 0) return reject("empty batch");
            TrackedRequest tracked = this instanceof TrackedRequest ? (TrackedRequest) this : null;
            if (tracked != null && player.worldObj.provider.dimensionId != tracked.dimension) return reject("dimension changed");
            Container container = player.openContainer;
            if (container == player.inventoryContainer || container.windowId != window || !container.canInteractWith(player)
                    || !container.isPlayerNotUsingContainer(player) || player.inventory.getItemStack() != null
                    || recipe.circuit < -1 || recipe.circuit > ItemIntegratedCircuit.MAX_CIRCUIT_NUMBER) {
                return reject("window, cursor or circuit validation");
            }
            TileEntity tile = MachineWindow.tile(container);
            MachineSnapshot snapshot = MachineWindow.controllers(tile, player).get(pos);
            if (snapshot == null || !snapshot.formed || recipe.ordered != snapshot.ordered
                    || !Objects.equals(snapshot.recipeMap, map)) return reject("machine or recipe map changed");
            MetaTileEntity controller = MachinePorts.machine(player.worldObj, pos);
            Processing running = processing.get(controller);
            if (running != null && (id != 0 || running.handler == handler)) return reject("machine already tracking a batch");
            if (controller instanceof MTEBasicMachine) {
                MTEBasicMachine basic = (MTEBasicMachine) controller;
                if (basic != ((IGregTechTileEntity) tile).getMetaTileEntity()
                        || basic.getRecipeMap() == null || recipe.fluids.size() > 1) return reject("unsupported basic machine inputs");
                if (basic.getCapacity() <= 0) recipe.fluids.clear();
                Ingredient special = recipe.special;
                if (special != null && !special.reusable() && MachineRecipe.reusableSpecial(basic)) {
                    recipe.special = new Ingredient(special.choices, 0, special.lane);
                }
            } else if (!(controller instanceof MTEMultiBlockBase) || !((MTEMultiBlockBase) controller).mMachine) {
                return reject("multiblock unavailable");
            }
            if (RecipeMaps.furnaceRecipes.unlocalizedName.equals(map) && !smelting()) return reject("invalid smelting input");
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
            if (selected == null || id != 0 && bestAdded <= 0) {
                if (failure == TransferPlanner.Failure.NO_ROOM) player.addChatMessage(new ChatComponentTranslation("neikit.machine.no_room"));
                if (failure == TransferPlanner.Failure.OTHER_FLUID) player.addChatMessage(new ChatComponentTranslation("neikit.machine.other_fluid"));
                return reject(failure.name());
            }
            if (!selected.apply(before, after)) return reject("machine stock changed before commit");
            if (id != 0) {
                if (DEBUG_AUTO_TRANSFER) LOG.debug("Loaded machine batch {} with {}/{} requested rounds", id, bestAdded, crafts);
                MachineWork work = new MachineWork(selected, recipe, tracked == null ? null : tracked.expected,
                        map, bestAdded, after);
                processing.put(controller, new Processing(handler, this, work));
                if (tracked != null) respond(player, work, false);
            }
            return true;
        }

        private boolean smelting() {
            return recipe.inputs.size() == 1 && recipe.inputs.get(0).amount == 1 && recipe.special == null
                    && recipe.fluids.isEmpty() && recipe.circuit == -1 && recipe.inputs.get(0).choices.stream()
                            .allMatch(input -> GTModHandler.getSmeltingOutput(input.copy(), false, null) != null);
        }
    }

    public static final class TrackedRequest extends Request {
        private int dimension;
        private MachineWork.Expected expected;

        public TrackedRequest() {}

        private TrackedRequest(int dimension, MachineWork.Expected expected) {
            this.dimension = dimension;
            this.expected = expected;
        }

        @Override
        public void encode(PacketBuffer buffer) throws IOException {
            super.encode(buffer);
            buffer.writeInt(dimension);
            expected.write(buffer);
        }

        @Override
        public void decode(PacketBuffer buffer) throws IOException {
            super.decode(buffer);
            if (id <= 0 || crafts <= 0) throw new IOException("Invalid tracked transfer");
            dimension = buffer.readInt();
            expected = MachineWork.Expected.read(buffer);
        }

        @Override
        void respond(EntityPlayerMP player, MachineWork work, boolean finished) {
            PROGRESS_CHANNEL.sendTo(new Update(this, work, finished), player);
        }
    }

    @SubscribeEvent
    public void tick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        lastRequests.keySet().removeIf(handler -> !handler.netManager.isChannelOpen());
        processing.values().removeIf(Processing::tick);
    }

    private static final class Processing {
        final NetHandlerPlayServer handler;
        final Request request;
        final MachineWork work;
        int ticks;

        Processing(NetHandlerPlayServer handler, Request request, MachineWork work) {
            this.handler = handler;
            this.request = request;
            this.work = work;
        }

        boolean tick() {
            if (!handler.netManager.isChannelOpen()) return true;
            int completed = work.completed;
            int active = work.active();
            boolean running = work.running;
            boolean finished = work.tick();
            int period = request instanceof TrackedRequest ? 4 : 80;
            if (finished || completed != work.completed || active != work.active() || running != work.running || ++ticks >= period) {
                if (DEBUG_AUTO_TRANSFER && finished) LOG.debug("Machine batch {} finished {}/{} loaded rounds", request.id, work.completed, work.submitted);
                request.respond(handler.playerEntity, work, finished);
                ticks = 0;
            }
            return finished;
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

    public static final class Update implements IPacket {
        private int id;
        private int dimension;
        private ChunkPosition pos;
        private int submitted;
        private int completed;
        private int active;
        private int elapsed;
        private int duration;
        private boolean running;
        private boolean finished;

        public Update() {}

        private Update(TrackedRequest request, MachineWork work, boolean finished) {
            id = request.id;
            dimension = request.dimension;
            pos = request.pos;
            this.finished = finished;
            if (work == null) return;
            submitted = work.submitted;
            completed = work.completed;
            if (!finished) {
                active = work.active();
                duration = work.duration;
                elapsed = Math.max(0, Math.min(duration, work.progress));
                running = work.running;
            }
        }

        @Override
        public void encode(PacketBuffer buffer) {
            buffer.writeInt(id).writeInt(dimension);
            buffer.writeInt(pos.chunkPosX).writeInt(pos.chunkPosY).writeInt(pos.chunkPosZ);
            buffer.writeVarIntToBuffer(submitted);
            buffer.writeVarIntToBuffer(completed);
            buffer.writeVarIntToBuffer(active);
            buffer.writeVarIntToBuffer(elapsed);
            buffer.writeVarIntToBuffer(duration);
            buffer.writeBoolean(running).writeBoolean(finished);
        }

        @Override
        public void decode(PacketBuffer buffer) throws IOException {
            id = buffer.readInt();
            dimension = buffer.readInt();
            pos = new ChunkPosition(buffer.readInt(), buffer.readInt(), buffer.readInt());
            submitted = buffer.readVarIntFromBuffer();
            completed = buffer.readVarIntFromBuffer();
            active = buffer.readVarIntFromBuffer();
            elapsed = buffer.readVarIntFromBuffer();
            duration = buffer.readVarIntFromBuffer();
            running = buffer.readBoolean();
            finished = buffer.readBoolean();
            if (id <= 0 || submitted < 0 || completed < 0 || completed > submitted || active < 0
                    || active > submitted - completed || elapsed < 0 || duration < elapsed) {
                throw new IOException("Invalid machine progress");
            }
        }

        @Override
        @SideOnly(Side.CLIENT)
        public IPacket executeClient(NetHandlerPlayClient handler) {
            if (handler.getNetworkManager() == progressRemote) {
                TransferOverlay.processed(id, dimension, pos, submitted, completed, active, elapsed, duration, running, finished);
            }
            return null;
        }
    }
}
