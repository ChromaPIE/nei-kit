package cr.chromapie.neikit;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Consumer;

import net.minecraft.block.Block;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.world.ChunkPosition;
import net.minecraft.world.IWorldAccess;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

// Tile entities have a chunk index of their own. This index covers catalysts such as the crafting table.
final class PlainMachineIndex implements IWorldAccess {
    private static final int SECTIONS_PER_SCAN = 4;

    private final Map<ChunkPosition, Section> sections = new HashMap<>();
    private final ConcurrentLinkedQueue<Change> changes = new ConcurrentLinkedQueue<>();
    private WorldClient world;
    private Set<Block> blocks = Collections.emptySet();
    private boolean pending;
    private int generation;
    private int budget;

    void watch(WorldClient current, Set<Block> candidates) {
        if (candidates.isEmpty()) {
            current = null;
        }
        if (world == current && blocks.equals(candidates)) {
            return;
        }
        if (world != null) {
            world.removeWorldAccess(this);
        }
        world = current;
        blocks = candidates;
        changes.clear();
        sections.clear();
        pending = world != null;
        if (world != null) {
            world.addWorldAccess(this);
        }
    }

    boolean hasPendingSections() {
        return pending;
    }

    void begin() {
        if (world == null) {
            return;
        }
        generation++;
        budget = SECTIONS_PER_SCAN;
        pending = false;
        Change change;
        while ((change = changes.poll()) != null) {
            if (change.min.equals(change.max)) {
                ChunkPosition pos = change.min;
                Section section = sections.get(new ChunkPosition(pos.chunkPosX >> 4, pos.chunkPosY >> 4, pos.chunkPosZ >> 4));
                if (section != null && !section.dirty) {
                    section.update(pos);
                }
            } else {
                for (Map.Entry<ChunkPosition, Section> entry : sections.entrySet()) {
                    if (change.touches(entry.getKey())) {
                        entry.getValue().dirty = true;
                    }
                }
            }
        }
    }

    void visit(Chunk chunk, int minY, int maxY, Consumer<ChunkPosition> visit) {
        if (world == null) {
            return;
        }
        ExtendedBlockStorage[] storage = chunk.getBlockStorageArray();
        for (int y = Math.max(0, minY >> 4); y <= Math.min(storage.length - 1, maxY >> 4); y++) {
            ExtendedBlockStorage data = storage[y];
            if (data == null || data.isEmpty()) {
                continue;
            }
            ChunkPosition key = new ChunkPosition(chunk.xPosition, y, chunk.zPosition);
            Section section = sections.get(key);
            if (section == null || section.chunk != chunk || section.data != data) {
                section = new Section(chunk, data);
                sections.put(key, section);
            }
            section.generation = generation;
            if (section.dirty && budget > 0) {
                budget--;
                section.scan();
            }
            pending |= section.dirty;
            section.matches.forEach(visit);
        }
    }

    void end() {
        if (world != null) {
            sections.values().removeIf(section -> section.generation != generation);
        }
    }

    private final class Section {
        final Chunk chunk;
        final ExtendedBlockStorage data;
        final Set<ChunkPosition> matches = new HashSet<>();
        int generation;
        boolean dirty = true;

        Section(Chunk chunk, ExtendedBlockStorage data) {
            this.chunk = chunk;
            this.data = data;
        }

        void scan() {
            matches.clear();
            for (int y = 0; y < 16; y++) {
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        if (matches(x, y, z)) {
                            matches.add(new ChunkPosition((chunk.xPosition << 4) + x, data.getYLocation() + y,
                                    (chunk.zPosition << 4) + z));
                        }
                    }
                }
            }
            dirty = false;
        }

        void update(ChunkPosition pos) {
            if (matches(pos.chunkPosX & 15, pos.chunkPosY & 15, pos.chunkPosZ & 15)) {
                matches.add(pos);
            } else {
                matches.remove(pos);
            }
        }

        boolean matches(int x, int y, int z) {
            Block block = data.getBlockByExtId(x, y, z);
            return blocks.contains(block) && !block.hasTileEntity(data.getExtBlockMetadata(x, y, z));
        }
    }

    private static final class Change {
        final ChunkPosition min;
        final ChunkPosition max;

        Change(ChunkPosition min, ChunkPosition max) {
            this.min = min;
            this.max = max;
        }

        boolean touches(ChunkPosition section) {
            return section.chunkPosX >= (min.chunkPosX >> 4) && section.chunkPosX <= (max.chunkPosX >> 4)
                    && section.chunkPosY >= (min.chunkPosY >> 4) && section.chunkPosY <= (max.chunkPosY >> 4)
                    && section.chunkPosZ >= (min.chunkPosZ >> 4) && section.chunkPosZ <= (max.chunkPosZ >> 4);
        }
    }

    @Override
    public void markBlockForUpdate(int x, int y, int z) {
        ChunkPosition pos = new ChunkPosition(x, y, z);
        changes.add(new Change(pos, pos));
    }

    @Override
    public void markBlockRangeForRenderUpdate(int x, int y, int z, int maxX, int maxY, int maxZ) {
        changes.add(new Change(new ChunkPosition(x, y, z), new ChunkPosition(maxX, maxY, maxZ)));
    }

    @Override
    public void markBlockForRenderUpdate(int x, int y, int z) {}

    @Override
    public void playSound(String sound, double x, double y, double z, float volume, float pitch) {}

    @Override
    public void playSoundToNearExcept(EntityPlayer player, String sound, double x, double y, double z, float volume, float pitch) {}

    @Override
    public void spawnParticle(String particle, double x, double y, double z, double dx, double dy, double dz) {}

    @Override
    public void onEntityCreate(Entity entity) {}

    @Override
    public void onEntityDestroy(Entity entity) {}

    @Override
    public void playRecord(String record, int x, int y, int z) {}

    @Override
    public void broadcastSound(int sound, int x, int y, int z, int data) {}

    @Override
    public void playAuxSFX(EntityPlayer player, int sound, int x, int y, int z, int data) {}

    @Override
    public void destroyBlockPartially(int entityId, int x, int y, int z, int progress) {}

    @Override
    public void onStaticEntitiesChanged() {}
}
