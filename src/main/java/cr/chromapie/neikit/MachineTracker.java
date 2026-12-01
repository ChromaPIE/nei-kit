package cr.chromapie.neikit;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.MathHelper;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.Vec3;
import net.minecraft.world.ChunkPosition;
import net.minecraft.world.chunk.Chunk;

import codechicken.nei.NEIClientConfig;

final class MachineTracker {
    private static final int REFRESH_TICKS = 3;
    private static final int SEARCH_PAD = 3;

    final RecipeMachines catalog = new RecipeMachines();
    final MachineAssignments assignments = new MachineAssignments();
    private final PlainMachineIndex plain = new PlainMachineIndex();
    private final Map<Block, List<RecipeMachines.Category>> byBlock = new HashMap<>();
    private final Map<String, List<Plan.Step>> byCategory = new LinkedHashMap<>();
    private final Map<List<RecipeMachines.Category>, List<Plan.Step>> combinedSteps = new HashMap<>();
    private final List<RecipeMachines.Category> matchingCategories = new ArrayList<>();
    private Set<Block> plainBlocks = Collections.emptySet();
    private Set<String> hiddenCategories = Collections.emptySet();
    private List<Marker> markers = Collections.emptyList();
    private WorldClient world;
    private Plan plan;
    private boolean manual;
    private int radius;
    private int catalogRevision;
    private int ticksUntilScan;
    private double scanX, scanY, scanZ;

    List<Marker> markers(WorldClient current) {
        return current == world ? markers : Collections.emptyList();
    }

    void invalidate() {
        ticksUntilScan = 0;
    }

    void tick(Minecraft mc, Plan current) {
        if (!Settings.machineMarkers || current.state != Plan.State.ACTIVE || mc.theWorld == null || mc.thePlayer == null) {
            if (world != null) {
                world = null;
                plan = null;
                byCategory.clear();
                byBlock.clear();
                combinedSteps.clear();
                plainBlocks = Collections.emptySet();
                markers = Collections.emptyList();
                plain.watch(null, Collections.emptySet());
            }
            return;
        }
        int newRevision = catalog.refresh();
        boolean catalogChanged = catalogRevision != newRevision;
        boolean stepsChanged = plan != current || catalogChanged;
        Set<String> hidden = Settings.manualAssign ? Collections.emptySet() : Settings.hiddenCategories;
        boolean indexChanged = hiddenCategories != hidden || catalogChanged;
        if (stepsChanged) {
            Set<String> previousCategories = new HashSet<>(byCategory.keySet());
            byCategory.clear();
            combinedSteps.clear();
            for (Plan.Step step : current.steps) {
                if (catalog.get(step.handlerId) != null) {
                    byCategory.computeIfAbsent(step.handlerId, id -> new ArrayList<>()).add(step);
                }
            }
            indexChanged |= !previousCategories.equals(byCategory.keySet());
        }
        if (indexChanged) {
            indexBlocks(hidden);
        }
        boolean changed = world != mc.theWorld || manual != Settings.manualAssign || radius != Settings.machineRadius
                || stepsChanged || indexChanged;
        if (changed) {
            catalogRevision = newRevision;
            hiddenCategories = hidden;
            world = mc.theWorld;
            plan = current;
            manual = Settings.manualAssign;
            radius = Settings.machineRadius;
            plain.watch(world, manual ? Collections.emptySet() : plainBlocks);
        }
        if (manual ? byCategory.isEmpty() : byBlock.isEmpty()) {
            markers = Collections.emptyList();
            return;
        }

        EntityPlayer player = mc.thePlayer;
        if (!changed && ticksUntilScan-- > 0 && !plain.hasPendingSections() && player.getDistanceSq(scanX, scanY, scanZ) < 4.0) {
            return;
        }
        ticksUntilScan = REFRESH_TICKS - 1;
        scanX = player.posX;
        scanY = player.posY;
        scanZ = player.posZ;
        if (manual) {
            markers = manualMarkers(player);
        } else {
            markers = automaticMarkers(player);
        }
    }

    private void indexBlocks(Set<String> hidden) {
        byBlock.clear();
        Set<Block> candidates = new HashSet<>();
        for (String id : byCategory.keySet()) {
            if (hidden.contains(id)) {
                continue;
            }
            RecipeMachines.Category category = catalog.get(id);
            for (Block block : category.blocks) {
                byBlock.computeIfAbsent(block, key -> new ArrayList<>()).add(category);
                for (int meta = 0; meta < 16; meta++) {
                    if (!block.hasTileEntity(meta)) {
                        candidates.add(block);
                        break;
                    }
                }
            }
        }
        plainBlocks = candidates;
    }

    private List<Marker> manualMarkers(EntityPlayer player) {
        List<Marker> found = new ArrayList<>();
        assignments.read(NEIClientConfig.world, world.provider.dimensionId).forEach((pos, id) -> {
            List<Plan.Step> steps = byCategory.get(id);
            if (steps != null && nearby(player, pos.chunkPosX, pos.chunkPosY, pos.chunkPosZ)) {
                Block block = world.getBlock(pos.chunkPosX, pos.chunkPosY, pos.chunkPosZ);
                RecipeMachines.Category category = catalog.get(id);
                if (category.blocks.contains(block) && category.matches(block, pick(player, block, pos))) {
                    found.add(new Marker(pos, steps));
                }
            }
        });
        return found;
    }

    private List<Marker> automaticMarkers(EntityPlayer player) {
        int range = radius + SEARCH_PAD;
        int minY = MathHelper.floor_double(player.posY - range);
        int maxY = MathHelper.floor_double(player.posY + range);
        List<Marker> found = new ArrayList<>();
        plain.begin();
        int minChunkX = MathHelper.floor_double(player.posX - range) >> 4;
        int maxChunkX = MathHelper.floor_double(player.posX + range) >> 4;
        int minChunkZ = MathHelper.floor_double(player.posZ - range) >> 4;
        int maxChunkZ = MathHelper.floor_double(player.posZ + range) >> 4;
        for (int x = minChunkX; x <= maxChunkX; x++) {
            for (int z = minChunkZ; z <= maxChunkZ; z++) {
                // On WorldClient, provideChunk looks up the loaded chunk or returns an EmptyChunk.
                Chunk chunk = world.getChunkProvider().provideChunk(x, z);
                if (chunk.isEmpty()) {
                    continue;
                }
                for (Object entry : chunk.chunkTileEntityMap.values()) {
                    TileEntity tile = (TileEntity) entry;
                    if (!tile.isInvalid() && nearby(player, tile.xCoord, tile.yCoord, tile.zCoord)) {
                        Block block = chunk.getBlock(tile.xCoord & 15, tile.yCoord, tile.zCoord & 15);
                        List<RecipeMachines.Category> candidates = byBlock.get(block);
                        if (candidates != null) {
                            addMarker(found, player, block, new ChunkPosition(tile.xCoord, tile.yCoord, tile.zCoord), candidates);
                        }
                    }
                }
                plain.visit(chunk, minY, maxY, pos -> {
                    if (nearby(player, pos.chunkPosX, pos.chunkPosY, pos.chunkPosZ)) {
                        int localX = pos.chunkPosX & 15;
                        int localZ = pos.chunkPosZ & 15;
                        Block block = chunk.getBlock(localX, pos.chunkPosY, localZ);
                        List<RecipeMachines.Category> candidates = byBlock.get(block);
                        if (candidates != null && !block.hasTileEntity(chunk.getBlockMetadata(localX, pos.chunkPosY, localZ))) {
                            addMarker(found, player, block, pos, candidates);
                        }
                    }
                });
            }
        }
        plain.end();
        return found;
    }

    private void addMarker(List<Marker> found, EntityPlayer player, Block block, ChunkPosition pos,
            List<RecipeMachines.Category> candidates) {
        ItemStack stack = pick(player, block, pos);
        if (candidates.size() == 1) {
            RecipeMachines.Category category = candidates.get(0);
            if (category.matches(block, stack)) {
                found.add(new Marker(pos, byCategory.get(category.id)));
            }
            return;
        }
        matchingCategories.clear();
        for (RecipeMachines.Category category : candidates) {
            if (category.matches(block, stack)) {
                matchingCategories.add(category);
            }
        }
        if (!matchingCategories.isEmpty()) {
            found.add(new Marker(pos, stepsForMatches()));
        }
    }

    private List<Plan.Step> stepsForMatches() {
        if (matchingCategories.size() == 1) {
            return byCategory.get(matchingCategories.get(0).id);
        }
        List<Plan.Step> steps = combinedSteps.get(matchingCategories);
        if (steps == null) {
            Set<String> ids = new HashSet<>();
            for (RecipeMachines.Category category : matchingCategories) {
                ids.add(category.id);
            }
            steps = new ArrayList<>();
            for (Plan.Step step : plan.steps) {
                if (ids.contains(step.handlerId)) {
                    steps.add(step);
                }
            }
            combinedSteps.put(new ArrayList<>(matchingCategories), steps);
        }
        return steps;
    }

    private ItemStack pick(EntityPlayer player, Block block, ChunkPosition pos) {
        MovingObjectPosition hit = new MovingObjectPosition(pos.chunkPosX, pos.chunkPosY, pos.chunkPosZ, 1,
                Vec3.createVectorHelper(pos.chunkPosX + 0.5, pos.chunkPosY + 1.0, pos.chunkPosZ + 0.5));
        return RecipeMachines.pick(block, world, player, hit);
    }

    private boolean nearby(EntityPlayer player, int x, int y, int z) {
        int range = radius + SEARCH_PAD;
        return player.getDistanceSq(x + 0.5, y + 0.5, z + 0.5) <= range * range;
    }

    static final class Marker {
        final ChunkPosition pos;
        final List<Plan.Step> steps;
        final double x, y, z;

        Marker(ChunkPosition pos, List<Plan.Step> steps) {
            this.pos = pos;
            this.steps = steps;
            x = pos.chunkPosX + 0.5;
            y = pos.chunkPosY + 0.5;
            z = pos.chunkPosZ + 0.5;
        }
    }
}
