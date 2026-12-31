package cr.chromapie.neikit;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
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
import codechicken.nei.recipe.Recipe.RecipeId;
import cpw.mods.fml.common.Loader;
import cpw.mods.fml.common.registry.GameRegistry;
import cr.chromapie.neikit.MachineSnapshot.Port;

final class MachineTracker {
    private static final int REFRESH_TICKS = 3;
    private static final int SEARCH_PAD = 3;
    private static final int DISTANT_SCAN_INTERVAL = 20;

    final RecipeMachines catalog = new RecipeMachines();
    final MachineProcessing processing = new MachineProcessing();
    private final MachineFavorites favorites = new MachineFavorites();
    private final MachineProbeClient probe;
    private final boolean gregTech = Loader.isModLoaded("gregtech");
    private final PlainMachineIndex plain = new PlainMachineIndex();
    private final Map<Block, List<RecipeMachines.Category>> byBlock = new HashMap<>();
    private final Map<String, List<Plan.Step>> byCategory = new LinkedHashMap<>();
    private final Map<List<RecipeMachines.Category>, List<Plan.Step>> combinedSteps = new HashMap<>();
    private final List<RecipeMachines.Category> matchingCategories = new ArrayList<>();
    private Set<Block> plainBlocks = Collections.emptySet();
    private Set<String> hiddenCategories = Collections.emptySet();
    private Set<String> fluidHandlers = Collections.emptySet();
    MachineFluids fluids = MachineFluids.EMPTY;
    boolean awaitingFluids;
    private List<Marker> markers = Collections.emptyList();
    private List<InputMarker> inputMarkers = Collections.emptyList();
    private List<Marker> candidates = Collections.emptyList();
    private List<Marker> distant = Collections.emptyList();
    private final Map<ChunkPosition, Marker> resolved = new HashMap<>();
    private final Set<Plan.Step> blocked = new HashSet<>();
    private WorldClient world;
    private Plan stockBasis;
    private Plan stockPlan;
    private Map<ChunkPosition, List<List<Port>>> reachableStock = Collections.emptyMap();
    private Plan plan;
    private int radius;
    private int catalogRevision;
    private int ticksUntilScan;
    private int ticksUntilDistantScan;
    private boolean probeAvailable;
    private double scanX, scanY, scanZ;

    MachineTracker(MachineProbeClient probe) {
        this.probe = probe;
    }

    List<Marker> markers(WorldClient current) {
        return current == world ? markers : Collections.emptyList();
    }

    List<InputMarker> inputMarkers(WorldClient current) {
        return current == world ? inputMarkers : Collections.emptyList();
    }

    Set<String> targetedCategories(Minecraft mc, MovingObjectPosition hit) {
        WorldClient target = mc.theWorld;
        if (gregTech && GregTechMachineProbe.isHatch(target.getTileEntity(hit.blockX, hit.blockY, hit.blockZ))) {
            return Collections.emptySet();
        }
        Block block = target.getBlock(hit.blockX, hit.blockY, hit.blockZ);
        return catalog.matchingIds(block, RecipeMachines.pick(block, target, mc.thePlayer, hit));
    }

    boolean editFavorites(WorldClient target, ChunkPosition pos, Set<String> ids, MachineFavorites.Edit edit) {
        favorites.load(NEIClientConfig.world, target.provider.dimensionId);
        if (!favorites.edit(ids, pos, edit)) return false;
        ticksUntilScan = 0;
        ticksUntilDistantScan = 0;
        return true;
    }

    void tick(Minecraft mc, Plan current, Set<String> preparation, Set<String> pull, boolean craftableStock) {
        boolean showProcessing = Settings.processingProgress && (Settings.machineMarkers || Settings.hudEnabled);
        processing.begin(showProcessing && mc.thePlayer != null ? mc.theWorld : null, current);
        if (!Settings.machineMarkers && !showProcessing && !craftableStock) current = Plan.NO_TREE;
        boolean tracking = !processing.retained().isEmpty();
        Set<String> handlers = preparation;
        if (!preparation.containsAll(pull)) {
            handlers = new HashSet<>(preparation);
            handlers.addAll(pull);
        }
        boolean active = (current.state == Plan.State.ACTIVE || !handlers.isEmpty() || tracking)
                && mc.theWorld != null && mc.thePlayer != null;
        boolean updated = probe.begin(mc, active ? mc.theWorld : null);
        awaitingFluids = false;
        if (!probe.available()) handlers = Collections.emptySet();
        if (handlers.isEmpty()) fluids = MachineFluids.EMPTY;
        if (!active || current.state != Plan.State.ACTIVE && handlers.isEmpty() && !tracking) {
            if (world != null) {
                world = null;
                plan = null;
                fluidHandlers = Collections.emptySet();
                byCategory.clear();
                byBlock.clear();
                combinedSteps.clear();
                plainBlocks = Collections.emptySet();
                markers = Collections.emptyList();
                inputMarkers = Collections.emptyList();
                candidates = Collections.emptyList();
                distant = Collections.emptyList();
                blocked.clear();
                resolved.clear();
                plain.watch(null, Collections.emptySet());
            }
            processing.end(Collections.emptySet());
            return;
        }
        int newRevision = catalog.refresh();
        boolean catalogChanged = catalogRevision != newRevision;
        boolean handlersChanged = !handlers.equals(fluidHandlers);
        fluidHandlers = handlers;
        Set<String> hidden = Settings.hiddenCategories;
        boolean indexChanged = hiddenCategories != hidden || catalogChanged || handlersChanged;
        boolean stepsChanged = plan != current || indexChanged;
        if (stepsChanged) {
            Set<String> previousCategories = new HashSet<>(byCategory.keySet());
            byCategory.clear();
            combinedSteps.clear();
            blocked.clear();
            blocked.addAll(current.blocked);
            List<Plan.Step> allSteps = new ArrayList<>(current.steps);
            allSteps.addAll(current.blocked);
            for (Plan.Step step : allSteps) {
                if (step.crafts > 0 && !hidden.contains(step.handlerId) && catalog.get(step.handlerId) != null) {
                    byCategory.computeIfAbsent(step.handlerId, id -> new ArrayList<>()).add(step);
                }
            }
            for (String handler : fluidHandlers) {
                if (catalog.get(handler) != null) byCategory.putIfAbsent(handler, Collections.emptyList());
            }
            indexChanged |= !previousCategories.equals(byCategory.keySet());
        }
        if (indexChanged) {
            indexBlocks();
        }
        boolean favoritesChanged = favorites.load(NEIClientConfig.world, mc.theWorld.provider.dimensionId);
        boolean changed = world != mc.theWorld || favoritesChanged || radius != Settings.machineRadius
                || stepsChanged || indexChanged || probeAvailable != probe.available();
        if (changed) {
            catalogRevision = newRevision;
            hiddenCategories = hidden;
            world = mc.theWorld;
            plan = current;
            radius = Settings.machineRadius;
            probeAvailable = probe.available();
            ticksUntilDistantScan = 0;
            distant = Collections.emptyList();
            resolved.clear();
            plain.watch(world, plainBlocks);
        }
        if (byBlock.isEmpty() && !tracking) {
            markers = Collections.emptyList();
            inputMarkers = Collections.emptyList();
            candidates = Collections.emptyList();
            fluids = MachineFluids.EMPTY;
            processing.end(Collections.emptySet());
            return;
        }

        EntityPlayer player = mc.thePlayer;
        boolean scan = changed || ticksUntilScan-- <= 0 || plain.hasPendingSections() || player.getDistanceSq(scanX, scanY, scanZ) >= 4.0;
        --ticksUntilDistantScan;
        if (scan) {
            ticksUntilScan = REFRESH_TICKS - 1;
            scanX = player.posX;
            scanY = player.posY;
            scanZ = player.posZ;
            candidates = byBlock.isEmpty() ? Collections.emptyList() : nearbyMachines(player);
            if (gregTech && probeAvailable) {
                if (ticksUntilDistantScan <= 0) {
                    distant = distantControllers(player);
                    ticksUntilDistantScan = DISTANT_SCAN_INTERVAL;
                }
                Set<ChunkPosition> queued = new HashSet<>();
                for (Marker candidate : candidates) {
                    queued.add(candidate.pos);
                }
                for (Marker candidate : distant) {
                    ChunkPosition pos = candidate.pos;
                    Chunk chunk = world.getChunkFromBlockCoords(pos.chunkPosX, pos.chunkPosZ);
                    ChunkPosition local = new ChunkPosition(pos.chunkPosX & 15, pos.chunkPosY, pos.chunkPosZ & 15);
                    if (chunk.chunkTileEntityMap.get(local) == candidate.tile && !candidate.tile.isInvalid() && queued.add(pos)) {
                        candidates.add(candidate);
                    }
                }
            }
        }
        List<Marker> watched = tracking ? trackedCandidates() : candidates;
        awaitingFluids = probe.poll(watched, pull);
        if (scan || updated || tracking || processing.hasSamples()) {
            resolveMarkers(watched);
        }
        processing.end(resolved.keySet());
        boolean forPull = !pull.isEmpty() && !awaitingFluids;
        if (!fluidHandlers.isEmpty() && (scan || updated || forPull)) collectFluids(player, forPull);
    }

    Plan withReachableStock(Minecraft mc, Plan base) {
        if (base.state != Plan.State.ACTIVE || mc.theWorld != world || mc.thePlayer == null || mc.playerController == null) {
            stockBasis = null;
            stockPlan = null;
            reachableStock = Collections.emptyMap();
            return base;
        }
        Map<ChunkPosition, List<List<Port>>> nearby = new LinkedHashMap<>();
        for (Marker candidate : candidates) {
            MachineSnapshot snapshot = probe.snapshot(candidate.pos, candidate.tile);
            if (snapshot == null || !snapshot.formed || candidate.allSteps.isEmpty()) continue;
            List<List<Port>> groups = new ArrayList<>();
            boolean controller = reachable(mc, candidate.pos);
            for (List<Port> group : snapshot.inputGroups(null)) {
                if ((controller || group.stream().anyMatch(port -> reachable(mc, port.pos)))
                        && group.stream().anyMatch(port -> !port.networked && (!port.items.isEmpty() || !port.fluids.isEmpty()))) {
                    groups.add(group);
                }
            }
            if (!groups.isEmpty()) nearby.put(candidate.pos, groups);
        }
        if (stockBasis == base && reachableStock.equals(nearby)) return stockPlan;
        stockBasis = base;
        reachableStock = nearby;
        Map<RecipeId, List<CraftableRounds.Machine>> stock = new LinkedHashMap<>();
        Map<Port, List<CraftableRounds.Supply>> shared = new IdentityHashMap<>();
        for (Marker candidate : candidates) {
            List<List<Port>> groups = nearby.get(candidate.pos);
            if (groups == null) continue;
            MachineSnapshot snapshot = probe.snapshot(candidate.pos, candidate.tile);
            for (List<Port> group : groups) {
                CraftableRounds.Machine loaded = CraftableRounds.Machine.group(group, snapshot.ordered, Collections.emptyList(), shared);
                for (Plan.Step step : candidate.allSteps) {
                    RecipeMachines.Category category = catalog.get(step.handlerId);
                    if (category != null && (snapshot.recipeMap == null || GregTechRecipes.matchesMap(category.handler, snapshot.recipeMap))) {
                        stock.computeIfAbsent(step.recipe, key -> new ArrayList<>()).add(loaded);
                    }
                }
            }
        }
        stockPlan = stock.isEmpty() ? base : base.withCraftableRounds(stock);
        return stockPlan;
    }

    private static boolean reachable(Minecraft mc, ChunkPosition pos) {
        EntityPlayer player = mc.thePlayer;
        Vec3 target = Vec3.createVectorHelper(pos.chunkPosX + 0.5, pos.chunkPosY + 0.5, pos.chunkPosZ + 0.5);
        double reach = mc.playerController.getBlockReachDistance();
        if (player.getDistanceSq(target.xCoord, target.yCoord, target.zCoord) > reach * reach) return false;
        Vec3 eye = Vec3.createVectorHelper(player.posX, player.posY + player.getEyeHeight(), player.posZ);
        MovingObjectPosition hit = mc.theWorld.rayTraceBlocks(eye, target);
        return hit == null || hit.blockX == pos.chunkPosX && hit.blockY == pos.chunkPosY && hit.blockZ == pos.chunkPosZ;
    }

    private void collectFluids(EntityPlayer player, boolean forPull) {
        Map<String, List<MachineSnapshot>> byHandler = new HashMap<>();
        for (Marker candidate : candidates) {
            if (candidate.fluidHandlers.isEmpty() || candidate.tile == null || candidate.tile.isInvalid()) continue;
            MachineSnapshot snapshot = probe.snapshot(candidate.pos, candidate.tile, forPull);
            if (snapshot == null || !snapshot.formed || !resolved.get(candidate.pos).shape
                    .inRange(player.posX, player.posY, player.posZ, radius * radius)) continue;
            for (String handler : candidate.fluidHandlers) {
                byHandler.computeIfAbsent(handler, key -> new ArrayList<>()).add(snapshot);
            }
        }
        if (!byHandler.equals(fluids.machines)) {
            fluids = byHandler.isEmpty() ? MachineFluids.EMPTY : new MachineFluids(byHandler);
        }
    }

    private List<Marker> distantControllers(EntityPlayer player) {
        Block machines = GameRegistry.findBlock("gregtech", "gt.blockmachines");
        List<RecipeMachines.Category> categories = byBlock.get(machines);
        List<Marker> found = new ArrayList<>();
        if (categories == null) {
            return found;
        }
        int reach = MachineProbeNetwork.MAX_CONTROLLER_DISTANCE;
        int minX = MathHelper.floor_double(player.posX - reach) >> 4;
        int maxX = MathHelper.floor_double(player.posX + reach) >> 4;
        int minZ = MathHelper.floor_double(player.posZ - reach) >> 4;
        int maxZ = MathHelper.floor_double(player.posZ + reach) >> 4;
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                // The world's ticking list omits client tiles that GregTech has put to sleep.
                Chunk chunk = world.getChunkProvider().provideChunk(x, z);
                for (Object entry : chunk.chunkTileEntityMap.values()) {
                    TileEntity tile = (TileEntity) entry;
                    if (!tile.isInvalid() && !nearby(player, tile.xCoord, tile.yCoord, tile.zCoord)
                            && GregTechMachineProbe.mightReach(tile, player, radius + SEARCH_PAD)) {
                        ChunkPosition pos = new ChunkPosition(tile.xCoord, tile.yCoord, tile.zCoord);
                        addMarker(found, player, machines, pos, tile, categories);
                    }
                }
            }
        }
        return found;
    }

    private List<Marker> trackedCandidates() {
        Map<ChunkPosition, Marker> watched = new LinkedHashMap<>();
        for (Marker candidate : candidates) watched.put(candidate.pos, candidate);
        processing.retained().forEach((pos, tracked) -> {
            Marker candidate = watched.get(pos);
            TileEntity tile = candidate == null ? loadedTile(pos) : candidate.tile;
            if (tile == null || tile.isInvalid()) return;
            List<Plan.Step> steps = candidate == null ? Collections.emptyList() : candidate.allSteps;
            List<Plan.Step> additions = new ArrayList<>();
            for (Plan.Step step : tracked.values()) {
                if (!hiddenCategories.contains(step.handlerId)
                        && steps.stream().noneMatch(existing -> step.recipe.equals(existing.recipe))) additions.add(step);
            }
            if (additions.isEmpty()) return;
            List<Plan.Step> combined = new ArrayList<>(steps);
            combined.addAll(additions);
            Marker retained = new Marker(pos, tile, combined, combined, Collections.emptyList(), null, null,
                    Collections.emptyMap(), steps.size(), Collections.emptySet());
            if (candidate != null) retained.fluidHandlers = candidate.fluidHandlers;
            watched.put(pos, retained);
        });
        return new ArrayList<>(watched.values());
    }

    private TileEntity loadedTile(ChunkPosition pos) {
        int x = pos.chunkPosX;
        int z = pos.chunkPosZ;
        if (!world.getChunkProvider().chunkExists(x >> 4, z >> 4)) return null;
        return world.getTileEntity(x, pos.chunkPosY, z);
    }

    private void resolveMarkers(List<Marker> watched) {
        List<Marker> result = new ArrayList<>(watched.size());
        Map<ChunkPosition, InputMarker> ports = new LinkedHashMap<>();
        Set<ChunkPosition> seen = new HashSet<>();
        for (Marker candidate : watched) {
            MachineSnapshot snapshot = probe.snapshot(candidate.pos, candidate.tile);
            Set<RecipeId> processingRows = processing.observe(candidate.pos, candidate.tile, candidate.allSteps, snapshot);
            Marker previous = resolved.get(candidate.pos);
            if (previous == null || previous.tile != candidate.tile || !previous.allSteps.equals(candidate.allSteps)
                    || previous.snapshot != snapshot || previous.plannedRows != candidate.plannedRows
                    || !previous.processingRows.equals(processingRows)) {
                previous = resolve(candidate, snapshot, previous, processingRows);
                resolved.put(candidate.pos, previous);
            }
            if (!previous.steps.isEmpty()) {
                result.add(previous);
                Marker owner = previous;
                owner.inputs.forEach((pos, kinds) -> ports.computeIfAbsent(pos, InputMarker::new).add(owner, kinds));
            }
            seen.add(candidate.pos);
        }
        resolved.keySet().retainAll(seen);
        markers = result;
        inputMarkers = new ArrayList<>(ports.values());
    }

    private Marker resolve(Marker source, MachineSnapshot snapshot, Marker previous, Set<RecipeId> processingRows) {
        List<Plan.Step> steps = new ArrayList<>();
        List<Plan.Status> statuses = new ArrayList<>();
        Map<ChunkPosition, Integer> inputs = new LinkedHashMap<>();
        for (int i = 0; i < source.allSteps.size(); i++) {
            Plan.Step step = source.allSteps.get(i);
            boolean processing = processingRows.contains(step.recipe);
            if (i >= source.plannedRows && !processing) continue;
            MachineReadiness.Result local = MachineReadiness.evaluate(step, snapshot);
            if (!processing && blocked.contains(step) && !local.status.ready()) {
                continue;
            }
            steps.add(step);
            statuses.add(local.status);
            local.routes.forEach((port, kinds) -> {
                if (!port.equals(source.pos)) {
                    inputs.merge(port, kinds, (left, right) -> left | right);
                }
            });
        }
        List<ChunkPosition> members = snapshot == null ? Collections.emptyList() : snapshot.structure;
        MachineShape shape = previous != null && previous.shape.members.equals(members)
                ? previous.shape : new MachineShape(source.pos, members);
        List<Plan.Step> visible = previous != null && previous.steps.equals(steps) ? previous.steps : steps;
        return new Marker(source.pos, source.tile, source.allSteps, visible, statuses, snapshot, shape, inputs,
                source.plannedRows, processingRows);
    }

    private void indexBlocks() {
        byBlock.clear();
        Set<Block> candidates = new HashSet<>();
        for (String id : byCategory.keySet()) {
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

    private List<Marker> nearbyMachines(EntityPlayer player) {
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
                            addMarker(found, player, block, new ChunkPosition(tile.xCoord, tile.yCoord, tile.zCoord), tile, candidates);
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
                            addMarker(found, player, block, pos, null, candidates);
                        }
                    }
                });
            }
        }
        plain.end();
        return found;
    }

    private void addMarker(List<Marker> found, EntityPlayer player, Block block, ChunkPosition pos, TileEntity tile,
            List<RecipeMachines.Category> candidates) {
        ItemStack stack = RecipeMachines.pick(block, world, player, pos);
        matchingCategories.clear();
        List<String> fluids = Collections.emptyList();
        for (RecipeMachines.Category category : candidates) {
            if (!category.matches(block, stack)) continue;
            if (favorites.allows(category.id, pos) && !byCategory.get(category.id).isEmpty()) {
                matchingCategories.add(category);
            }
            // Preparation and material pulls still use fluid stock in every compatible machine.
            if (fluidHandlers.contains(category.id)) {
                if (fluids.isEmpty()) fluids = new ArrayList<>();
                fluids.add(category.id);
            }
        }
        if (matchingCategories.isEmpty() && fluids.isEmpty()) return;
        Marker marker = new Marker(pos, tile, stepsForMatches());
        marker.fluidHandlers = fluids;
        found.add(marker);
    }

    private List<Plan.Step> stepsForMatches() {
        if (matchingCategories.isEmpty()) return Collections.emptyList();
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
                if (step.crafts > 0 && ids.contains(step.handlerId)) {
                    steps.add(step);
                }
            }
            for (Plan.Step step : plan.blocked) {
                if (step.crafts > 0 && ids.contains(step.handlerId)) {
                    steps.add(step);
                }
            }
            combinedSteps.put(new ArrayList<>(matchingCategories), steps);
        }
        return steps;
    }

    private boolean nearby(EntityPlayer player, int x, int y, int z) {
        int range = radius + SEARCH_PAD;
        return player.getDistanceSq(x + 0.5, y + 0.5, z + 0.5) <= range * range;
    }

    static final class Marker {
        List<String> fluidHandlers = Collections.emptyList();
        final ChunkPosition pos;
        final TileEntity tile;
        final List<Plan.Step> allSteps;
        final List<Plan.Step> steps;
        final List<Plan.Status> statuses;
        final int plannedRows;
        final Set<RecipeId> processingRows;
        final MachineSnapshot snapshot;
        final MachineShape shape;
        final Map<ChunkPosition, Integer> inputs;
        final double x, y, z;

        Marker(ChunkPosition pos, TileEntity tile, List<Plan.Step> steps) {
            this(pos, tile, steps, steps, Collections.emptyList(), null, null, Collections.emptyMap());
        }

        Marker(ChunkPosition pos, TileEntity tile, List<Plan.Step> allSteps, List<Plan.Step> steps, List<Plan.Status> statuses,
                MachineSnapshot snapshot, MachineShape shape, Map<ChunkPosition, Integer> inputs) {
            this(pos, tile, allSteps, steps, statuses, snapshot, shape, inputs, allSteps.size(), Collections.emptySet());
        }

        private Marker(ChunkPosition pos, TileEntity tile, List<Plan.Step> allSteps, List<Plan.Step> steps,
                List<Plan.Status> statuses, MachineSnapshot snapshot, MachineShape shape, Map<ChunkPosition, Integer> inputs,
                int plannedRows, Set<RecipeId> processingRows) {
            this.pos = pos;
            this.tile = tile;
            this.allSteps = allSteps;
            this.steps = steps;
            this.statuses = statuses;
            this.plannedRows = plannedRows;
            this.processingRows = processingRows;
            this.snapshot = snapshot;
            this.shape = shape;
            this.inputs = inputs;
            x = shape == null ? pos.chunkPosX + 0.5 : shape.x;
            y = shape == null ? pos.chunkPosY + 0.5 : shape.y;
            z = shape == null ? pos.chunkPosZ + 0.5 : shape.z;
        }

        boolean ownsInputBlock(ChunkPosition hit) {
            if (inputs.isEmpty()) {
                return false;
            }
            if (pos.equals(hit) || shape.contains(hit) || inputs.containsKey(hit)) {
                return true;
            }
            // Registered hatches can still identify a structure without a complete casing snapshot.
            return snapshot != null && snapshot.ports.stream().anyMatch(port -> port.kinds != 0 && port.pos.equals(hit));
        }
    }

    static final class InputMarker {
        final ChunkPosition pos;
        final List<Marker> owners = new ArrayList<>();
        int supportedKinds;

        InputMarker(ChunkPosition pos) {
            this.pos = pos;
        }

        void add(Marker owner, int routedKinds) {
            owners.add(owner);
            supportedKinds |= routedKinds;
            if (owner.snapshot != null) {
                for (MachineSnapshot.Port port : owner.snapshot.ports) {
                    if (port.pos.equals(pos)) {
                        supportedKinds |= port.kinds;
                    }
                }
            }
        }

        String labelKey(int routedKinds) {
            if (routedKinds == MachineSnapshot.BOTH) {
                return "both";
            }
            boolean item = routedKinds == MachineSnapshot.ITEM;
            if (supportedKinds == MachineSnapshot.BOTH) {
                return item ? "combined_item" : "combined_fluid";
            }
            return item ? "item" : "fluid";
        }
    }
}
