package cr.chromapie.neikit;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;

import net.minecraft.world.ChunkPosition;
import net.minecraft.world.World;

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
        return validation.shape;
    }

    private static List<ChunkPosition> collect(MTEEnhancedMultiBlockBase<?> controller, ChunkPosition origin, List<Piece> pieces) {
        IGregTechTileEntity base = controller.getBaseMetaTileEntity();
        World world = base.getWorld();
        Set<ChunkPosition> blocks = new LinkedHashSet<>();
        blocks.add(origin);
        boolean[] incomplete = { false };
        for (Piece piece : pieces) {
            controller.getStructureDefinition().iterate(piece.name, world, controller.getExtendedFacing(), origin.chunkPosX,
                    origin.chunkPosY, origin.chunkPosZ, piece.a, piece.b, piece.c, (element, access, x, y, z, a, b, c) -> {
                        if (!world.blockExists(x, y, z) || blocks.size() >= MachineProbeNetwork.MAX_STRUCTURE) {
                            incomplete[0] = true;
                            return false;
                        }
                        if (!world.isAirBlock(x, y, z)) {
                            blocks.add(new ChunkPosition(x, y, z));
                        }
                        return true;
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

        Structure(int version, List<ChunkPosition> members) {
            this.version = version;
            this.members = members;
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
