package cr.chromapie.neikit;

import java.awt.geom.Area;
import java.awt.geom.Path2D;
import java.awt.geom.PathIterator;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

import net.minecraft.util.AxisAlignedBB;
import net.minecraft.world.ChunkPosition;

final class MachineSilhouette {
    private static final Comparator<Point2D.Double> POINT_ORDER = Comparator
            .comparingDouble((Point2D.Double point) -> point.x).thenComparingDouble(point -> point.y);
    private static final Rectangle2D VIEW = new Rectangle2D.Double(-1.01, -1.01, 2.02, 2.02);
    private final double[][] corners = new double[8][4];
    private final Point2D.Double[] projected = new Point2D.Double[32];
    private final Point2D.Double[] hull = new Point2D.Double[64];
    private final Path2D.Double polygon = new Path2D.Double();
    private final Path2D.Double projection = new Path2D.Double(Path2D.WIND_NON_ZERO);
    private int pointCount;

    MachineSilhouette() {
        Arrays.setAll(projected, index -> new Point2D.Double());
    }

    Path2D.Double outline(MachineShape shape, float[] matrix, double cameraX, double cameraY, double cameraZ) {
        project(shape.bounds, matrix, cameraX, cameraY, cameraZ);
        if (!polygon.getBounds2D().intersects(VIEW)) {
            return new Path2D.Double();
        }
        projection.reset();
        for (Box box : shape.silhouetteBoxes()) {
            project(box, matrix, cameraX, cameraY, cameraZ);
            projection.append(polygon, false);
        }
        // Each hull has the same winding, so a single Area sweep unions their filled regions.
        return outerPaths(new Area(projection));
    }

    Path2D.Double outline(AxisAlignedBB box, float[] matrix, double cameraX, double cameraY, double cameraZ) {
        project(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ, matrix, cameraX, cameraY, cameraZ);
        return polygon.getBounds2D().intersects(VIEW) ? new Path2D.Double(polygon) : new Path2D.Double();
    }

    private void project(Box box, float[] matrix, double cameraX, double cameraY, double cameraZ) {
        project(box.min[0], box.min[1], box.min[2], box.max[0], box.max[1], box.max[2], matrix, cameraX, cameraY, cameraZ);
    }

    private void project(double minX, double minY, double minZ, double maxX, double maxY, double maxZ,
            float[] matrix, double cameraX, double cameraY, double cameraZ) {
        pointCount = 0;
        polygon.reset();
        int behindNear = 0, beyondFar = 0;
        for (int i = 0; i < corners.length; i++) {
            double x = ((i & 1) == 0 ? minX : maxX) - cameraX;
            double y = ((i & 2) == 0 ? minY : maxY) - cameraY;
            double z = ((i & 4) == 0 ? minZ : maxZ) - cameraZ;
            double[] corner = corners[i];
            corner[0] = matrix[0] * x + matrix[4] * y + matrix[8] * z + matrix[12];
            corner[1] = matrix[1] * x + matrix[5] * y + matrix[9] * z + matrix[13];
            corner[2] = matrix[2] * x + matrix[6] * y + matrix[10] * z + matrix[14];
            corner[3] = matrix[3] * x + matrix[7] * y + matrix[11] * z + matrix[15];
            if (corner[2] < -corner[3]) {
                behindNear++;
            }
            if (corner[2] > corner[3]) {
                beyondFar++;
            }
            if (Math.abs(corner[2]) <= corner[3] && corner[3] > 0) {
                addPoint(corner[0], corner[1], corner[3]);
            }
        }
        if (behindNear == corners.length || beyondFar == corners.length) {
            return;
        }
        if (pointCount != corners.length) {
            clipDepth();
        }
        projectHull();
    }

    private void clipDepth() {
        // Intersect the twelve box edges with the depth planes before dividing by W.
        for (int axis = 1; axis <= 4; axis <<= 1) {
            for (int i = 0; i < corners.length; i++) {
                if ((i & axis) == 0) {
                    double[] from = corners[i];
                    double[] to = corners[i | axis];
                    clipEdge(from, to, from[3] + from[2], to[3] + to[2]);
                    clipEdge(from, to, from[3] - from[2], to[3] - to[2]);
                }
            }
        }
    }

    private void clipEdge(double[] from, double[] to, double fromDistance, double toDistance) {
        if ((fromDistance < 0 && toDistance > 0) || (fromDistance > 0 && toDistance < 0)) {
            double t = fromDistance / (fromDistance - toDistance);
            double w = from[3] + t * (to[3] - from[3]);
            if (w > 0) {
                addPoint(from[0] + t * (to[0] - from[0]), from[1] + t * (to[1] - from[1]), w);
            }
        }
    }

    private void addPoint(double x, double y, double w) {
        projected[pointCount++].setLocation(x / w, y / w);
    }

    private void projectHull() {
        if (pointCount < 3) {
            return;
        }
        Arrays.sort(projected, 0, pointCount, POINT_ORDER);
        int size = 0;
        for (int i = 0; i < pointCount; i++) {
            size = addToHull(projected[i], size, 0);
        }
        int lowerEnd = size - 1;
        for (int i = pointCount - 2; i >= 0; i--) {
            size = addToHull(projected[i], size, lowerEnd);
        }
        if (size > 3) {
            polygon.moveTo(hull[0].x, hull[0].y);
            for (int i = 1; i < size - 1; i++) {
                polygon.lineTo(hull[i].x, hull[i].y);
            }
            polygon.closePath();
        }
    }

    private int addToHull(Point2D.Double point, int size, int start) {
        while (size >= start + 2 && turn(hull[size - 2], hull[size - 1], point) <= 0) {
            size--;
        }
        hull[size] = point;
        return size + 1;
    }

    private static double turn(Point2D.Double a, Point2D.Double b, Point2D.Double c) {
        return (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x);
    }

    private static Path2D.Double outerPaths(Area area) {
        List<Contour> contours = new ArrayList<>();
        double[] point = new double[2];
        Path2D.Double path = null;
        for (PathIterator it = area.getPathIterator(null); !it.isDone(); it.next()) {
            switch (it.currentSegment(point)) {
                case PathIterator.SEG_MOVETO:
                    path = new Path2D.Double();
                    path.moveTo(point[0], point[1]);
                    break;
                case PathIterator.SEG_LINETO:
                    path.lineTo(point[0], point[1]);
                    break;
                case PathIterator.SEG_CLOSE:
                    path.closePath();
                    contours.add(new Contour(path));
                    break;
                default:
                    throw new IllegalStateException("Projected machine geometry must contain straight segments");
            }
        }
        contours.sort(Comparator.comparingDouble(Contour::boundsArea).reversed());
        List<Contour> exterior = new ArrayList<>();
        Path2D.Double silhouette = new Path2D.Double();
        for (Contour contour : contours) {
            // Enclosed loops include both cavity boundaries and any disconnected pieces visible inside them.
            if (exterior.stream().noneMatch(outer -> outer.encloses(contour))) {
                exterior.add(contour);
                silhouette.append(contour.path, false);
            }
        }
        return silhouette;
    }

    private static final class Contour {
        final Path2D.Double path;
        final Rectangle2D bounds;
        private Area fill;

        Contour(Path2D.Double path) {
            this.path = path;
            bounds = path.getBounds2D();
        }

        double boundsArea() {
            return bounds.getWidth() * bounds.getHeight();
        }

        boolean encloses(Contour other) {
            if (!bounds.contains(other.bounds)) {
                return false;
            }
            if (fill == null) {
                fill = new Area(path);
            }
            Area remainder = new Area(other.path);
            remainder.subtract(fill);
            return remainder.isEmpty();
        }
    }

    static final class Box {
        final int[] min, max;

        Box(int x, int y, int z, int maxX, int maxY, int maxZ) {
            min = new int[] { x, y, z };
            max = new int[] { maxX, maxY, maxZ };
        }

        static List<Box> merge(List<ChunkPosition> members) {
            List<Box> boxes = new ArrayList<>(members.size());
            for (ChunkPosition member : members) {
                int x = member.chunkPosX, y = member.chunkPosY, z = member.chunkPosZ;
                boxes.add(new Box(x, y, z, x + 1, y + 1, z + 1));
            }
            for (int axis = 0; axis < 3; axis++) {
                int u = (axis + 1) % 3, v = (axis + 2) % 3, direction = axis;
                Comparator<Box> sliceOrder = Comparator.comparingInt((Box box) -> box.min[u])
                        .thenComparingInt(box -> box.max[u]).thenComparingInt(box -> box.min[v])
                        .thenComparingInt(box -> box.max[v]);
                boxes.sort(sliceOrder.thenComparingInt(box -> box.min[direction]));
                int used = 0;
                Box previous = null;
                for (int i = 0; i < boxes.size(); i++) {
                    Box box = boxes.get(i);
                    if (previous != null && previous.max[axis] == box.min[axis] && sliceOrder.compare(previous, box) == 0) {
                        previous.max[axis] = box.max[axis];
                    } else {
                        boxes.set(used++, box);
                        previous = box;
                    }
                }
                boxes.subList(used, boxes.size()).clear();
            }
            return boxes;
        }
    }
}
