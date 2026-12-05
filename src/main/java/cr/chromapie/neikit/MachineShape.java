package cr.chromapie.neikit;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.client.renderer.Tessellator;
import net.minecraft.world.ChunkPosition;

final class MachineShape {
    final List<ChunkPosition> members;
    final double x, y, z;
    private final int minX, minY, minZ, maxX, maxY, maxZ;
    private List<Edge> edges;

    MachineShape(ChunkPosition controller, List<ChunkPosition> members) {
        this.members = members;
        int lowX = controller.chunkPosX, highX = lowX;
        int lowY = controller.chunkPosY, highY = lowY;
        int lowZ = controller.chunkPosZ, highZ = lowZ;
        for (ChunkPosition pos : members) {
            lowX = Math.min(lowX, pos.chunkPosX);
            lowY = Math.min(lowY, pos.chunkPosY);
            lowZ = Math.min(lowZ, pos.chunkPosZ);
            highX = Math.max(highX, pos.chunkPosX);
            highY = Math.max(highY, pos.chunkPosY);
            highZ = Math.max(highZ, pos.chunkPosZ);
        }
        minX = lowX;
        minY = lowY;
        minZ = lowZ;
        maxX = highX + 1;
        maxY = highY + 1;
        maxZ = highZ + 1;
        x = (minX + (double) maxX) / 2;
        y = (minY + (double) maxY) / 2;
        z = (minZ + (double) maxZ) / 2;
    }

    boolean inRange(double playerX, double playerY, double playerZ, double rangeSquared) {
        if (members.isEmpty()) {
            double dx = playerX - x, dy = playerY - y, dz = playerZ - z;
            return dx * dx + dy * dy + dz * dz <= rangeSquared;
        }
        if (distanceSquared(playerX, playerY, playerZ, minX, minY, minZ, maxX, maxY, maxZ) > rangeSquared) {
            return false;
        }
        for (ChunkPosition pos : members) {
            int x = pos.chunkPosX, y = pos.chunkPosY, z = pos.chunkPosZ;
            if (distanceSquared(playerX, playerY, playerZ, x, y, z, x + 1, y + 1, z + 1) <= rangeSquared) {
                return true;
            }
        }
        return false;
    }

    private static double distanceSquared(double x, double y, double z, int minX, int minY, int minZ,
            int maxX, int maxY, int maxZ) {
        double dx = Math.max(0, Math.max(minX - x, x - maxX));
        double dy = Math.max(0, Math.max(minY - y, y - maxY));
        double dz = Math.max(0, Math.max(minZ - z, z - maxZ));
        return dx * dx + dy * dy + dz * dz;
    }

    void drawEdges(Tessellator tessellator, double cameraX, double cameraY, double cameraZ) {
        if (edges == null) {
            edges = boundaryEdges();
        }
        for (Edge edge : edges) {
            double x = edge.pos.chunkPosX - cameraX;
            double y = edge.pos.chunkPosY - cameraY;
            double z = edge.pos.chunkPosZ - cameraZ;
            tessellator.addVertex(x, y, z);
            tessellator.addVertex(x + (edge.axis == 0 ? 1 : 0), y + (edge.axis == 1 ? 1 : 0), z + (edge.axis == 2 ? 1 : 0));
        }
    }

    private List<Edge> boundaryEdges() {
        Map<Edge, Integer> touches = new HashMap<>();
        for (ChunkPosition pos : members) {
            for (int a = 0; a < 2; a++) {
                for (int b = 0; b < 2; b++) {
                    int quadrant = 1 << (2 * a + b);
                    add(touches, pos.chunkPosX, pos.chunkPosY + a, pos.chunkPosZ + b, 0, quadrant);
                    add(touches, pos.chunkPosX + a, pos.chunkPosY, pos.chunkPosZ + b, 1, quadrant);
                    add(touches, pos.chunkPosX + a, pos.chunkPosY + b, pos.chunkPosZ, 2, quadrant);
                }
            }
        }
        List<Edge> boundary = new ArrayList<>();
        touches.forEach((edge, mask) -> {
            // Coplanar faces share an edge, while diagonal blocks touch without sharing a face.
            int count = Integer.bitCount(mask);
            if (count == 1 || count == 3 || mask == 0b1001 || mask == 0b0110) {
                boundary.add(edge);
            }
        });
        return boundary;
    }

    private static void add(Map<Edge, Integer> edges, int x, int y, int z, int axis, int quadrant) {
        edges.merge(new Edge(new ChunkPosition(x, y, z), axis), quadrant, (left, right) -> left | right);
    }

    private static final class Edge {
        final ChunkPosition pos;
        final int axis;

        Edge(ChunkPosition pos, int axis) {
            this.pos = pos;
            this.axis = axis;
        }

        @Override
        public int hashCode() {
            return 31 * pos.hashCode() + axis;
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof Edge)) {
                return false;
            }
            Edge edge = (Edge) other;
            return axis == edge.axis && pos.equals(edge.pos);
        }
    }
}
