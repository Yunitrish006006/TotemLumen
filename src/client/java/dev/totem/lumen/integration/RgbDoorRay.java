package dev.totem.lumen.integration;

import dev.totem.lumen.world.DoorPanel;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;

/** Classifies a world-space light segment against a translated material snapshot. */
public final class RgbDoorRay {
    public static final int MISS = 0;
    public static final int OPENING = 1;
    public static final int BLOCKED = 2;

    private static final double THICKNESS = 3.0 / 16.0;

    private static double entry(double origin, double delta, double low, double high) {
        if (delta == 0) return origin >= low && origin < high ? Double.NEGATIVE_INFINITY : Double.POSITIVE_INFINITY;
        return ((delta > 0 ? low : high) - origin) / delta;
    }

    private static double exit(double origin, double delta, double low, double high) {
        if (delta == 0) return Double.POSITIVE_INFINITY;
        return ((delta > 0 ? high : low) - origin) / delta;
    }

    // Barycentric coordinates must remain nonnegative throughout a clipped triangle span.
    private static double triangleEntry(double coordinate, double delta) {
        if (delta == 0 && coordinate < -1e-9) return Double.POSITIVE_INFINITY;
        return delta > 0 ? -coordinate / delta : Double.NEGATIVE_INFINITY;
    }

    private static double triangleExit(double coordinate, double delta) {
        return delta < 0 ? -coordinate / delta : Double.POSITIVE_INFINITY;
    }

    private static int firstPixel(double coordinate, double delta, int size) {
        int pixel = delta < 0 ? (int) Math.ceil(coordinate) - 1 : (int) Math.floor(coordinate);
        return Math.clamp(pixel, 0, size - 1);
    }

    private static double nextEdge(double origin, double delta, int pixel, int size) {
        if (delta == 0 || (delta > 0 ? pixel == size - 1 : pixel == 0)) return Double.POSITIVE_INFINITY;
        return (pixel + (delta > 0 ? 1 : 0) - origin) / delta;
    }

    private RgbDoorRay() {}

    public static int test(RgbDoorScene.Panel panel,
                           double fromX, double fromY, double fromZ, double toX, double toY, double toZ) {
        double x = fromX - panel.x(), y = fromY - panel.y(), z = fromZ - panel.z();
        double ex = toX - panel.x(), ey = toY - panel.y(), ez = toZ - panel.z();
        if (x == ex && y == ey && z == ez) return MISS;
        var material = panel.material();
        if (!RgbMaterialGeometry.intersectsBounds(material.envelope(), x, y, z, ex, ey, ez)) return MISS;
        // A shaft can occupy a narrow strip while vanilla block light still treats its whole
        // cell as occluding. Empty space around the model must restore the same direct source.
        if (!RgbMaterialGeometry.intersectsBounds(material.bounds(), x, y, z, ex, ey, ez)) return OPENING;
        var face = DoorPanel.face(panel.state());
        var slab = face == null ? null : material.slabMask(face);
        if (slab != null) return Math.max(OPENING, test(face, x, y, z, ex, ey, ez, slab));
        return material.blocksWithinBounds(x, y, z, ex, ey, ez) ? BLOCKED : OPENING;
    }

    static int test(BlockState state, int cellX, int cellY, int cellZ,
                    double fromX, double fromY, double fromZ, double toX, double toY, double toZ, RgbDoorMasks.Panel panel) {
        return test(DoorPanel.face(state), fromX-cellX, fromY-cellY, fromZ-cellZ,
                toX-cellX, toY-cellY, toZ-cellZ, panel);
    }

    private static int test(Direction face, double x, double y, double z,
                            double ex, double ey, double ez, RgbDoorMasks.Panel panel) {
        if (face == null) return MISS;
        double dx = ex-x, dy = ey-y, dz = ez-z;
        if (dx == 0 && dy == 0 && dz == 0) return MISS;

        Direction.Axis axis = face.getAxis();
        double normal = axis.choose(x, y, z);
        double dn = axis.choose(dx, dy, dz);
        double u = axis == Direction.Axis.X ? z : x;
        double du = axis == Direction.Axis.X ? dz : dx;
        double v = axis == Direction.Axis.Y ? z : y;
        double dv = axis == Direction.Axis.Y ? dz : dy;
        double low = face.getAxisDirection() == Direction.AxisDirection.POSITIVE ? 1.0 - THICKNESS : 0.0;
        double high = low + THICKNESS;
        if (dn == 0 && (normal <= low || normal >= high)) return MISS;

        double start = Math.max(0, Math.max(entry(normal, dn, low, high),
                Math.max(entry(u, du, 0, 1), entry(v, dv, 0, 1))));
        double end = Math.min(1, Math.min(exit(normal, dn, low, high),
                Math.min(exit(u, du, 0, 1), exit(v, dv, 0, 1))));
        if (start >= end) return MISS;

        if (panel == null) return BLOCKED;
        for (var projected : panel.faces()) {
            if (hitsTexture(projected, u, v, du, dv, start, end)) return BLOCKED;
        }
        return OPENING;
    }

    private static boolean hitsTexture(RgbDoorMasks.Face face, double u, double v, double du, double dv,
                                       double start, double end) {
        var tri = face.triangle();
        var frame = face.frame();
        if (frame.opaque().isEmpty()) return false;
        // A clipped or rotated UV triangle can cover only part of the world-space panel.
        double x = u - tri.x(), y = v - tri.y();
        double s = (x * tri.by() - y * tri.bx()) / tri.det();
        double t = (y * tri.ax() - x * tri.ay()) / tri.det();
        double ds = (du * tri.by() - dv * tri.bx()) / tri.det();
        double dt = (dv * tri.ax() - du * tri.ay()) / tri.det();
        start = Math.max(start, Math.max(triangleEntry(s, ds),
                Math.max(triangleEntry(t, dt), triangleEntry(1 - s - t, -ds - dt))));
        end = Math.min(end, Math.min(triangleExit(s, ds),
                Math.min(triangleExit(t, dt), triangleExit(1 - s - t, -ds - dt))));
        if (start >= end) return false;

        int width = frame.width(), height = frame.height();
        double px = (tri.u() + s * tri.au() + t * tri.bu()) * width;
        double py = (tri.v() + s * tri.av() + t * tri.bv()) * height;
        double vx = (ds * tri.au() + dt * tri.bu()) * width;
        double vy = (ds * tri.av() + dt * tri.bv()) * height;
        int col = firstPixel(Math.fma(vx, start, px), vx, width);
        int row = firstPixel(Math.fma(vy, start, py), vy, height);
        // Walk every intersected texel, including thin bars in high-resolution resource packs.
        while (start < end) {
            double edgeX = nextEdge(px, vx, col, width), edgeY = nextEdge(py, vy, row, height);
            double next = Math.min(end, Math.min(edgeX, edgeY));
            if (next > start && frame.opaque().get(row * width + col)) return true;
            if (next >= end) break;
            if (edgeX <= edgeY) col += vx > 0 ? 1 : -1;
            if (edgeY <= edgeX) row += vy > 0 ? 1 : -1;
            start = Math.max(start, next);
        }
        return false;
    }
}
