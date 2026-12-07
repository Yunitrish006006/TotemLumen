package dev.totem.lumen.profile.rgb;

import dev.totem.lumen.gameplay.light.PackedRgbLight;
import dev.totem.lumen.integration.RgbDoorMasks;
import dev.totem.lumen.integration.RgbDoorScene;
import dev.totem.lumen.integration.RgbMaterialGeometry;
import dev.totem.lumen.world.DoorPanel;
import net.minecraft.core.Direction;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

/** Partitions a receiving quad at the finite perspective silhouettes of textured block models. */
final class RgbDoorProjection {
    private static final double EPS = 1e-9;
    private static final int MAX_POLYGONS = 192;
    private static final int MAX_EDGE_TESTS = 24_576;
    private static final Point P0 = new Point(0, 0), P1 = new Point(1, 0), P2 = new Point(1, 1), P3 = new Point(0, 1);
    private static final Polygon QUAD = new Polygon(List.of(P0, P1, P2, P3));

    record Point(double u, double v) {
        Point mix(Point end, double t) { return new Point(u + (end.u-u)*t, v + (end.v-v)*t); }
    }

    record Polygon(List<Point> vertices) {}

    private static double side(Point a, Point b, Point p) {
        return (b.u-a.u)*(p.v-a.v) - (b.v-a.v)*(p.u-a.u);
    }

    private RgbDoorProjection() {}

    /** Null requests the pre-existing bounded raster fallback. Coordinates are relative to the patch origin. */
    static List<Polygon> partition(RgbDoorScene.Local scene, double ox, double oy, double oz,
                                   float[] x, float[] y, float[] z) {
        Vector3d[] p = new Vector3d[4];
        for (int i = 0; i < 4; i++) p[i] = new Vector3d(x[i], y[i], z[i]);
        Triangle first = new Triangle(p[0], p[1], p[2], false);
        Triangle second = new Triangle(p[0], p[2], p[3], true);
        if (!first.valid() || !second.valid()) return null;
        for (var source : scene.sources()) {
            var s = new Vector3d(source.x()-ox, source.y()-oy, source.z()-oz);
            double reach = PackedRgbLight.alpha(source.packed()) + 3;
            if (p[0].distance(s) > reach + Math.max(p[0].distance(p[2]), Math.max(p[0].distance(p[1]), p[0].distance(p[3])))) continue;
            for (var panel : scene.panels()) {
                if (source.owns(panel)) continue;
                var material = panel.material();
                var origin = new Vector3d(panel.x()-ox, panel.y()-oy, panel.z()-oz);
                var box = material.envelope();
                var center = new Vector3d((box.minX+box.maxX)*.5, (box.minY+box.maxY)*.5, (box.minZ+box.maxZ)*.5).add(origin);
                var half = new Vector3d(box.getXsize(), box.getYsize(), box.getZsize()).mul(.5);
                double radius = half.length();
                boolean a = first.reaches(s, center, radius), b = second.reaches(s, center, radius);
                if (!a && !b) continue;
                // A source crossing empty parts of the block still replaces the diffuse sample.
                // Clip that change at the translated cell even when its model is much smaller.
                if ((a && !first.projectEnvelope(s, center, half)) || (b && !second.projectEnvelope(s, center, half))) return null;
                var face = DoorPanel.face(panel.state());
                var slab = face == null ? null : material.slabMask(face);
                if (slab != null) {
                    var edges = slab.outline();
                    if (edges == null) return null;
                    double low = face.getAxisDirection() == Direction.AxisDirection.POSITIVE ? 13./16 : 0;
                    if ((a && !first.project(s, origin, face.getAxis(), low, edges))
                            || (b && !second.project(s, origin, face.getAxis(), low, edges))) return null;
                    continue;
                }
                var edges = material.outline();
                if (edges == null) return null;
                if ((a && !first.project(s, origin, center, half, edges))
                        || (b && !second.project(s, origin, center, half, edges))) return null;
            }
        }
        if (!first.hasContour && !second.hasContour) return List.of(QUAD);
        var result = new ArrayList<>(first.cells);
        result.addAll(second.cells);
        return result;
    }

    private static Vector3d local(Direction.Axis axis, double u, double v, double normal, Vector3d origin) {
        return switch (axis) {
            case X -> new Vector3d(normal, v, u).add(origin);
            case Y -> new Vector3d(u, normal, v).add(origin);
            case Z -> new Vector3d(u, v, normal).add(origin);
        };
    }

    static final class Triangle {
        final Vector3d p, a, b, normal, center, min, max;
        final Vector3d baryA, baryB;
        final double radius;
        final boolean second;
        final Polygon triangle;
        List<Polygon> cells;
        int edgeTests;
        boolean hasContour;

        Triangle(Vector3d p, Vector3d q, Vector3d r, boolean second) {
            this.p = p;
            this.a = new Vector3d(q).sub(p);
            this.b = new Vector3d(r).sub(p);
            this.min = new Vector3d(p).min(q).min(r);
            this.max = new Vector3d(p).max(q).max(r);
            this.normal = new Vector3d(a).cross(b);
            double area2 = normal.lengthSquared();
            this.baryA = new Vector3d(b).cross(normal).div(area2);
            this.baryB = new Vector3d(normal).cross(a).div(area2);
            this.center = new Vector3d(p).add(q).add(r).div(3);
            this.radius = Math.max(center.distance(p), Math.max(center.distance(q), center.distance(r)));
            this.second = second;
            this.triangle = new Polygon(second ? List.of(P0, P2, P3) : List.of(P0, P1, P2));
            this.cells = List.of(triangle);
        }

        boolean valid() { return normal.lengthSquared() > 1e-14; }

        boolean reaches(Vector3d source, Vector3d panel, double panelRadius) {
            double dx = center.x-source.x, dy = center.y-source.y, dz = center.z-source.z;
            double px = panel.x-source.x, py = panel.y-source.y, pz = panel.z-source.z;
            double l2 = dx*dx + dy*dy + dz*dz;
            double t = l2 < EPS ? 0 : Math.clamp((px*dx + py*dy + pz*dz)/l2, 0, 1);
            double extent = panelRadius + radius;
            return Vector3d.lengthSquared(px-t*dx, py-t*dy, pz-t*dz) <= extent*extent;
        }

        // Zero skips an object outside the light segment. A contact crossing the receiver
        // needs additional contours and goes to bounded sampling via NaN.
        private double projectionDistance(Vector3d source, Vector3d center, double ex, double ey, double ez) {
            double distance = normal.dot(p.x-source.x, p.y-source.y, p.z-source.z);
            double offset = normal.dot(center.x-source.x, center.y-source.y, center.z-source.z);
            double extent = Math.abs(normal.x)*ex + Math.abs(normal.y)*ey + Math.abs(normal.z)*ez;
            if (Math.abs(distance) <= EPS) return Math.abs(offset) > extent + EPS ? 0 : Double.NaN;
            double centerW = offset/distance, extentW = extent/Math.abs(distance);
            if (centerW + extentW <= 0 || centerW - extentW >= 1) return 0;
            if (centerW + extentW > 1 + EPS && min.x <= center.x + ex && max.x >= center.x - ex
                    && min.y <= center.y + ey && max.y >= center.y - ey
                    && min.z <= center.z + ez && max.z >= center.z - ez) return Double.NaN;
            return distance;
        }

        boolean project(Vector3d source, Vector3d origin, Vector3d center, Vector3d half,
                        List<RgbMaterialGeometry.Edge> edges) {
            double distance = projectionDistance(source, center, half.x, half.y, half.z);
            if (distance == 0) return true;
            if (Double.isNaN(distance)) return false;
            var start = new Vector3d();
            var end = new Vector3d();
            for (var edge : edges) {
                start.set(edge.x0(), edge.y0(), edge.z0()).add(origin);
                end.set(edge.x1(), edge.y1(), edge.z1()).add(origin);
                if (!cut(source, distance, start, end)) return false;
            }
            return true;
        }

        private boolean projectEnvelope(Vector3d source, Vector3d center, Vector3d half) {
            double distance = projectionDistance(source, center, half.x, half.y, half.z);
            if (distance == 0) return true;
            if (Double.isNaN(distance)) return false;
            var start = new Vector3d();
            var end = new Vector3d();
            for (int i = 0; i < 8; i++) {
                start.set(center.x + ((i & 1) == 0 ? -half.x : half.x),
                        center.y + ((i & 2) == 0 ? -half.y : half.y), center.z + ((i & 4) == 0 ? -half.z : half.z));
                if ((i & 1) == 0 && half.x > 0 && !cut(source, distance, start, end.set(start).add(2*half.x,0,0))) return false;
                if ((i & 2) == 0 && half.y > 0 && !cut(source, distance, start, end.set(start).add(0,2*half.y,0))) return false;
                if ((i & 4) == 0 && half.z > 0 && !cut(source, distance, start, end.set(start).add(0,0,2*half.z))) return false;
            }
            return true;
        }

        boolean project(Vector3d source, Vector3d origin, Direction.Axis axis, double low,
                        List<RgbDoorMasks.Edge> edges) {
            var center = local(axis, .5, .5, low + 3./32, origin);
            double distance = projectionDistance(source, center, axis == Direction.Axis.X ? 3./32 : .5,
                    axis == Direction.Axis.Y ? 3./32 : .5, axis == Direction.Axis.Z ? 3./32 : .5);
            if (distance == 0) return true;
            if (Double.isNaN(distance)) return false;
            var endpoints = new HashSet<Point>();
            for (var edge : edges) {
                var a = local(axis, edge.u0(), edge.v0(), low, origin);
                var b = local(axis, edge.u1(), edge.v1(), low, origin);
                var c = local(axis, edge.u0(), edge.v0(), low + 3./16, origin);
                var d = local(axis, edge.u1(), edge.v1(), low + 3./16, origin);
                if (!cut(source, distance, a, b) || !cut(source, distance, c, d)) return false;
                if (endpoints.add(new Point(edge.u0(), edge.v0())) && !cut(source, distance, a, c)) return false;
                if (endpoints.add(new Point(edge.u1(), edge.v1())) && !cut(source, distance, b, d)) return false;
            }
            return true;
        }

        // Homogeneous coordinates allow finite silhouette segments to be clipped even across w=0.
        Vector3d projectPoint(Vector3d source, Vector3d v, double w) {
            double dx = (source.x - p.x)*w + (v.x-source.x);
            double dy = (source.y - p.y)*w + (v.y-source.y);
            double dz = (source.z - p.z)*w + (v.z-source.z);
            double s = baryA.dot(dx, dy, dz), t = baryB.dot(dx, dy, dz);
            return second ? new Vector3d(s, s+t, w) : new Vector3d(s+t, t, w);
        }

        boolean cut(Vector3d source, double distance, Vector3d a, Vector3d b) {
            double wa = normal.dot(a.x-source.x, a.y-source.y, a.z-source.z)/distance;
            double wb = normal.dot(b.x-source.x, b.y-source.y, b.z-source.z)/distance;
            if ((wa <= EPS && wb <= EPS) || (wa > 1 && wb > 1)) return true;
            var h = projectPoint(source, a, wa);
            var k = projectPoint(source, b, wb);
            double lo = 0, hi = 1;
            for (int i = 0; i < 5; i++) {
                double f = plane(h, i), g = plane(k, i);
                if (f < 0 && g < 0) return true;
                if (f < 0) lo = Math.max(lo, f/(f-g));
                if (g < 0) hi = Math.min(hi, f/(f-g));
                if (lo >= hi - 1e-12) return true;
            }
            Point start = divide(h, k, lo), end = divide(h, k, hi);
            if (!overlaps(triangle, start, end)) return true;
            hasContour = true;
            if ((edgeTests += cells.size()) > MAX_EDGE_TESTS) return false;
            ArrayList<Polygon> next = null;
            for (int i = 0; i < cells.size(); i++) {
                Polygon cell = cells.get(i);
                boolean split = overlaps(cell, start, end) && crosses(cell, start, end);
                if (split) {
                    if (next == null) {
                        next = new ArrayList<>(cells.size()+1);
                        next.addAll(cells.subList(0, i));
                    }
                    slice(cell, start, end, next);
                } else if (next != null) next.add(cell);
            }
            if (next != null) cells = next;
            return cells.size() <= MAX_POLYGONS;
        }

        private double plane(Vector3d h, int i) {
            return switch (i) {
                case 0 -> h.z - EPS;
                case 1 -> 1 - h.z;
                case 2 -> second ? h.x : h.y;
                case 3 -> h.z - (second ? h.y : h.x);
                default -> second ? h.y - h.x : h.x - h.y;
            };
        }

        private static Point divide(Vector3d a, Vector3d b, double t) {
            double w = a.z + t*(b.z-a.z);
            return new Point((a.x + t*(b.x-a.x))/w, (a.y + t*(b.y-a.y))/w);
        }
    }

    /** Clip the finite segment to the convex receiver. Supporting-line extensions alone never cause splits. */
    private static boolean overlaps(Polygon cell, Point a, Point b) {
        double lo = 0, hi = 1;
        var v = cell.vertices;
        for (int i = 0; i < v.size(); i++) {
            Point p = v.get(i), q = v.get((i+1)%v.size());
            double f = side(p,q,a), g = side(p,q,b);
            if (f < -EPS && g < -EPS) return false;
            if (f < -EPS) lo = Math.max(lo, f/(f-g));
            if (g < -EPS) hi = Math.min(hi, f/(f-g));
            if (lo >= hi-EPS) return false;
        }
        return true;
    }

    private static boolean crosses(Polygon cell, Point a, Point b) {
        boolean pos = false, neg = false;
        for (var p : cell.vertices) {
            double f = side(a,b,p);
            pos |= f > EPS;
            neg |= f < -EPS;
        }
        return pos && neg;
    }

    private static void slice(Polygon cell, Point a, Point b, List<Polygon> output) {
        var pos = new ArrayList<Point>();
        var neg = new ArrayList<Point>();
        var vertices = cell.vertices;
        Point p = vertices.getLast();
        double f = side(a,b,p);
        for (Point q : vertices) {
            double g = side(a,b,q);
            if ((f > EPS && g < -EPS) || (f < -EPS && g > EPS)) {
                Point cross = p.mix(q, f/(f-g));
                pos.add(cross);
                neg.add(cross);
            }
            if (g >= -EPS) pos.add(q);
            if (g <= EPS) neg.add(q);
            p = q;
            f = g;
        }
        output.add(new Polygon(pos));
        output.add(new Polygon(neg));
    }
}
