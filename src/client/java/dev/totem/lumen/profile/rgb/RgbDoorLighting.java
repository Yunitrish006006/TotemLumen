package dev.totem.lumen.profile.rgb;

import dev.totem.lumen.gameplay.light.PackedRgbLight;
import dev.totem.lumen.gameplay.light.RgbLightAttenuation;
import dev.totem.lumen.integration.ClientLightingWorldRules;
import dev.totem.lumen.integration.RgbDoorRay;
import dev.totem.lumen.integration.RgbDoorScene;

/** Direct colored block light crossing a textured mechanism. All coordinates are world-space. */
public final class RgbDoorLighting {
    public static final long NO_CHANGE = -1L;
    private static final float MAX_PRODUCT = 225f;
    private static final byte OUT_OF_RANGE = -1;
    private static final ThreadLocal<byte[]> intersections = ThreadLocal.withInitial(() -> new byte[16]);

    private RgbDoorLighting() {}

    /** Conservative test of a cone from a source to a receiver patch, before subdividing it. */
    public static boolean mayCross(RgbDoorScene.Local scene, double x, double y, double z, double radius) {
        if (scene == null) return false;
        for (var source : scene.sources()) {
            double dx = x - source.x(), dy = y - source.y(), dz = z - source.z();
            double length2 = dx * dx + dy * dy + dz * dz;
            double reach = PackedRgbLight.alpha(source.packed()) + radius + 3;
            if (length2 > reach * reach) continue;
            for (var panel : scene.panels()) {
                if (source.owns(panel)) continue;
                var box = panel.material().envelope();
                double px = panel.x() + (box.minX + box.maxX) * .5 - source.x();
                double py = panel.y() + (box.minY + box.maxY) * .5 - source.y();
                double pz = panel.z() + (box.minZ + box.maxZ) * .5 - source.z();
                double t = length2 == 0 ? 0 : Math.clamp((px * dx + py * dy + pz * dz) / length2, 0, 1);
                px -= t * dx;
                py -= t * dy;
                pz -= t * dz;
                double extent = radius + .5 * Math.sqrt(box.getXsize()*box.getXsize()
                        + box.getYsize()*box.getYsize() + box.getZsize()*box.getZsize());
                if (px * px + py * py + pz * pz <= extent * extent) return true;
            }
        }
        return false;
    }

    /** Low three bytes are light through cutouts. The next three cap the remaining diffuse field. */
    public static long correction(RgbDoorScene.Local scene, double x, double y, double z) {
        if (scene == null) return NO_CHANGE;
        int tx = (int) Math.floor(x), ty = (int) Math.floor(y), tz = (int) Math.floor(z);
        float tuning = ClientLightingWorldRules.tuning().attenuationMultiplier();
        var sources = scene.sources();
        byte[] hits = intersections.get();
        if (hits.length < sources.size()) {
            hits = new byte[sources.size()];
            intersections.set(hits);
        }
        boolean crossed = false, blocked = false;
        for (int i = 0; i < sources.size(); i++) {
            var source = sources.get(i);
            int steps = Math.abs(tx - (int) Math.floor(source.x())) + Math.abs(ty - (int) Math.floor(source.y()))
                    + Math.abs(tz - (int) Math.floor(source.z()));
            // Vertex interpolation can still pull a lit neighbour into the last two cells.
            if (steps > PackedRgbLight.alpha(source.packed()) + 2) {
                hits[i] = OUT_OF_RANGE;
                continue;
            }
            int hit = RgbDoorRay.MISS;
            for (var panel : scene.panels()) {
                if (source.owns(panel)) continue;
                int next = RgbDoorRay.test(panel,
                        source.x(), source.y(), source.z(), x, y, z);
                hit = Math.max(hit, next);
                if (hit == RgbDoorRay.BLOCKED) break;
            }
            hits[i] = (byte) hit;
            crossed |= hit != RgbDoorRay.MISS;
            blocked |= hit == RgbDoorRay.BLOCKED;
        }
        if (!crossed) return NO_CHANGE;

        int clearR = blocked ? 0 : 225, clearG = clearR, clearB = clearR;
        int windowR = 0, windowG = 0, windowB = 0;
        for (int i = 0; i < sources.size(); i++) {
            int hit = hits[i];
            if (hit != RgbDoorRay.OPENING && !(blocked && hit == RgbDoorRay.MISS)) continue;
            var source = sources.get(i);
            int packed = source.packed();
            int alpha = throughCells(scene, source, x, y, z, PackedRgbLight.alpha(packed), tuning);
            int r = PackedRgbLight.hueRed(packed) * alpha, g = PackedRgbLight.hueGreen(packed) * alpha;
            int b = PackedRgbLight.hueBlue(packed) * alpha;
            if (hit == RgbDoorRay.OPENING) {
                windowR = Math.max(windowR, r);
                windowG = Math.max(windowG, g);
                windowB = Math.max(windowB, b);
            } else {
                // Other visible sources continue to supply their own color on the shaded side.
                clearR = Math.max(clearR, r);
                clearG = Math.max(clearG, g);
                clearB = Math.max(clearB, b);
            }
        }
        return windowR | (long) windowG << 8 | (long) windowB << 16
                | (long) clearR << 24 | (long) clearG << 32 | (long) clearB << 40;
    }

    private static int attenuate(int alpha, int dampening, float tuning) {
        return Math.max(0, alpha - Math.round(tuning * RgbLightAttenuation.attenuationLoss(alpha, dampening)));
    }

    private static double firstBoundary(double origin, int cell, double delta) {
        if (delta == 0) return Double.POSITIVE_INFINITY;
        return (cell + (delta > 0 ? 1 : 0) - origin) / delta;
    }

    private static int throughCells(RgbDoorScene.Local scene, RgbDoorScene.Source source,
                                    double x, double y, double z, int alpha, float tuning) {
        int cx = (int) Math.floor(source.x()), cy = (int) Math.floor(source.y()), cz = (int) Math.floor(source.z());
        int tx = (int) Math.floor(x), ty = (int) Math.floor(y), tz = (int) Math.floor(z);
        double dx = x - source.x(), dy = y - source.y(), dz = z - source.z();
        double nx = firstBoundary(source.x(), cx, dx);
        double ny = firstBoundary(source.y(), cy, dy);
        double nz = firstBoundary(source.z(), cz, dz);
        while (alpha > 0 && (cx != tx || cy != ty || cz != tz)) {
            // Axes ending on an integer coordinate must not step past the receiver at t=1.
            if (cx == tx) nx = Double.POSITIVE_INFINITY;
            if (cy == ty) ny = Double.POSITIVE_INFINITY;
            if (cz == tz) nz = Double.POSITIVE_INFINITY;
            if (nx <= ny && nx <= nz) {
                cx += Integer.signum(tx - cx);
                nx += Math.abs(1 / dx);
            } else if (ny <= nz) {
                cy += Integer.signum(ty - cy);
                ny += Math.abs(1 / dy);
            } else {
                cz += Integer.signum(tz - cz);
                nz += Math.abs(1 / dz);
            }
            alpha = attenuate(alpha, scene.dampening(cx, cy, cz), tuning);
        }
        return alpha;
    }

    static float channel(long correction, int index, float field) {
        if (correction == NO_CHANGE) return field;
        int shift = index * 8;
        float window = ((correction >>> shift) & 255) / MAX_PRODUCT;
        float other = ((correction >>> (24 + shift)) & 255) / MAX_PRODUCT;
        return Math.max(window, Math.min(field, other));
    }
}
