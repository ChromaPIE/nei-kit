package cr.chromapie.neikit;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;

import net.minecraft.world.ChunkCoordIntPair;
import net.minecraft.world.ChunkPosition;
import net.minecraft.world.World;

import com.gtnewhorizon.structurelib.structure.IStructureElement;
import com.gtnewhorizon.structurelib.structure.IStructureWalker;

import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase;
import gregtech.api.metatileentity.implementations.MTEMultiBlockBase;

public final class GregTechStructure {
    private static final ThreadLocal<Validation> current = new ThreadLocal<>();
    private static final WeakHashMap<MTEMultiBlockBase, Validation> formed = new WeakHashMap<>();
    private static int nextVersion;

    private GregTechStructure() {}

    public static void begin(MTEMultiBlockBase controller) {
        if (controller instanceof MTEEnhancedMultiBlockBase<?>) {
            current.set(new Validation((MTEEnhancedMultiBlockBase<?>) controller));
        }
    }

    public static void piece(MTEEnhancedMultiBlockBase<?> controller, String name, int a, int b, int c) {
        Validation validation = current.get();
        if (validation != null && validation.controller == controller) {
            validation.pieces.add(new Piece(name, a, b, c));
        }
    }

    public static int checkpoint(MTEMultiBlockBase controller) {
        Validation validation = current.get();
        return validation != null && validation.controller == controller ? validation.pieces.size() : -1;
    }

    public static void discardPieces(MTEMultiBlockBase controller, int checkpoint) {
        Validation validation = current.get();
        if (checkpoint >= 0 && validation != null && validation.controller == controller) {
            validation.pieces.subList(checkpoint, validation.pieces.size()).clear();
        }
    }

    public static void end(MTEMultiBlockBase controller, boolean valid) {
        Validation validation = current.get();
        if (validation == null || validation.controller != controller) {
            return;
        }
        current.remove();
        Validation previous = formed.remove(controller);
        if (valid && !validation.pieces.isEmpty()) {
            if (previous != null) {
                validation.previous = previous.shape == null ? previous.previous : previous.shape;
            }
            validation.controller = null;
            formed.put(controller, validation);
        }
    }

    static Structure shape(MTEMultiBlockBase controller, ChunkPosition origin) {
        Validation validation = formed.get(controller);
        if (validation == null) {
            return Structure.EMPTY;
        }
        if (validation.shape == null) {
            List<ChunkPosition> members = collect((MTEEnhancedMultiBlockBase<?>) controller, origin, validation.pieces);
            if (members == null) {
                return Structure.EMPTY;
            }
            Structure previous = validation.previous;
            validation.shape = previous != null && previous.members.equals(members)
                    ? previous : new Structure(++nextVersion, members);
            validation.previous = null;
        }
        World world = controller.getBaseMetaTileEntity().getWorld();
        return validation.shape.chunks.stream().allMatch(chunk -> world.getChunkProvider().chunkExists(chunk.chunkXPos, chunk.chunkZPos))
                ? validation.shape : Structure.EMPTY;
    }

    private static <T extends MTEEnhancedMultiBlockBase<T>> List<ChunkPosition> collect(
            MTEEnhancedMultiBlockBase<T> controller, ChunkPosition origin, List<Piece> pieces) {
        IGregTechTileEntity base = controller.getBaseMetaTileEntity();
        World world = base.getWorld();
        Set<ChunkPosition> blocks = new LinkedHashSet<>();
        blocks.add(origin);
        boolean[] incomplete = { false };
        for (Piece piece : pieces) {
            controller.getStructureDefinition().iterate(piece.name, world, controller.getExtendedFacing(), origin.chunkPosX,
                    origin.chunkPosY, origin.chunkPosZ, piece.a, piece.b, piece.c, new IStructureWalker<T>() {
                        @Override
                        public boolean visit(IStructureElement<T> element, World access, int x, int y, int z,
                                int a, int b, int c) {
                            if (!access.isAirBlock(x, y, z)) {
                                blocks.add(new ChunkPosition(x, y, z));
                            }
                            incomplete[0] = blocks.size() > MachineProbeNetwork.MAX_STRUCTURE;
                            return !incomplete[0];
                        }

                        @Override
                        public boolean blockNotLoaded(IStructureElement<T> element, World access, int x, int y,
                                int z, int a, int b, int c) {
                            incomplete[0] = true;
                            return false;
                        }
                    });
            if (incomplete[0]) {
                // Retry once the piece's chunks are loaded.
                return null;
            }
        }
        return Collections.unmodifiableList(new ArrayList<>(blocks));
    }

    private static final class Validation {
        MTEEnhancedMultiBlockBase<?> controller;
        final List<Piece> pieces = new ArrayList<>();
        Structure shape;
        Structure previous;

        Validation(MTEEnhancedMultiBlockBase<?> controller) {
            this.controller = controller;
        }
    }

    static final class Structure {
        static final Structure EMPTY = new Structure(0, Collections.emptyList());
        final int version;
        final List<ChunkPosition> members;
        final Set<ChunkCoordIntPair> chunks = new LinkedHashSet<>();

        Structure(int version, List<ChunkPosition> members) {
            this.version = version;
            this.members = members;
            for (ChunkPosition pos : members) {
                chunks.add(new ChunkCoordIntPair(pos.chunkPosX >> 4, pos.chunkPosZ >> 4));
            }
        }
    }

    private static final class Piece {
        final String name;
        final int a, b, c;

        Piece(String name, int a, int b, int c) {
            this.name = name;
            this.a = a;
            this.b = b;
            this.c = c;
        }
    }
}
