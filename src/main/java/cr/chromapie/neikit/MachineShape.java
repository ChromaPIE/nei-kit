package cr.chromapie.neikit;

import java.util.List;

import net.minecraft.world.ChunkPosition;

final class MachineShape {
    final List<ChunkPosition> members;
    final double x, y, z;
    final MachineSilhouette.Box bounds;
    private List<MachineSilhouette.Box> silhouetteBoxes;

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
        bounds = new MachineSilhouette.Box(lowX, lowY, lowZ, highX + 1, highY + 1, highZ + 1);
        x = (lowX + (double) highX + 1) / 2;
        y = (lowY + (double) highY + 1) / 2;
        z = (lowZ + (double) highZ + 1) / 2;
    }

    boolean contains(ChunkPosition pos) {
        return pos.chunkPosX >= bounds.min[0] && pos.chunkPosX < bounds.max[0]
                && pos.chunkPosY >= bounds.min[1] && pos.chunkPosY < bounds.max[1]
                && pos.chunkPosZ >= bounds.min[2] && pos.chunkPosZ < bounds.max[2]
                && members.contains(pos);
    }

    boolean inRange(double playerX, double playerY, double playerZ, double rangeSquared) {
        if (members.isEmpty()) {
            double dx = playerX - x, dy = playerY - y, dz = playerZ - z;
            return dx * dx + dy * dy + dz * dz <= rangeSquared;
        }
        if (distanceSquared(playerX, playerY, playerZ, bounds.min[0], bounds.min[1], bounds.min[2],
                bounds.max[0], bounds.max[1], bounds.max[2]) > rangeSquared) {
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

    List<MachineSilhouette.Box> silhouetteBoxes() {
        if (silhouetteBoxes == null) {
            silhouetteBoxes = MachineSilhouette.Box.merge(members);
        }
        return silhouetteBoxes;
    }
}
