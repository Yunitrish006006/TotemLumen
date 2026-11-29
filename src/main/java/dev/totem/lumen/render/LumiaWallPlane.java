package dev.totem.lumen.render;

import java.util.Arrays;

/** Counts the first solid wall faces intersected by a small grid of view rays. Selection only. */
final class LumiaWallPlane {
    private static final int SIDE = RasterLightingVolume.SIDE, STRIDE = SIDE + 1;
    private final int[] counts = new int[4 * STRIDE];

    /** The axis offset separates wall coordinates from horizontal plane coordinates in the shader. */
    int select(RasterLightingVolume volume, double x, double y, double z, double dx, double dy, double dz) {
        double horizontal = Math.hypot(dx, dz);
        if (horizontal < .2) return 0;
        Arrays.fill(counts, 0);
        double rightX = -dz / horizontal, rightZ = dx / horizontal;
        for (int row = -4; row <= 4; row++) for (int col = -8; col <= 8; col++) {
            double u = col * .13, v = row * .13;
            count(volume, x, y, z, dx + u * rightX - v * dy * dx / horizontal,
                    dy + v * horizontal, dz + u * rightZ - v * dy * dz / horizontal);
        }
        int best = 0;
        for (int i = 1; i < counts.length; i++) if (counts[i] > counts[best]) best = i;
        if (counts[best] < 3) return 0;
        int group = best / STRIDE;
        int key = (group < 2 ? 128 : 256) + best % STRIDE + 1;
        return (group & 1) == 0 ? key : -key;
    }

    private void count(RasterLightingVolume volume, double x, double y, double z, double dx, double dy, double dz) {
        int cx = (int)Math.floor(x), cy = (int)Math.floor(y), cz = (int)Math.floor(z);
        int sx = dx > 0 ? 1 : -1, sy = dy > 0 ? 1 : -1, sz = dz > 0 ? 1 : -1;
        double stepX = dx == 0 ? Double.POSITIVE_INFINITY : Math.abs(1 / dx);
        double stepY = dy == 0 ? Double.POSITIVE_INFINITY : Math.abs(1 / dy);
        double stepZ = dz == 0 ? Double.POSITIVE_INFINITY : Math.abs(1 / dz);
        double tx = dx == 0 ? stepX : Math.abs((dx > 0 ? cx + 1 : cx) - x) * stepX;
        double ty = dy == 0 ? stepY : Math.abs((dy > 0 ? cy + 1 : cy) - y) * stepY;
        double tz = dz == 0 ? stepZ : Math.abs((dz > 0 ? cz + 1 : cz) - z) * stepZ;
        int face = -1;
        for (int i = 0; i < 64 && cx >= 0 && cy >= 0 && cz >= 0 && cx < SIDE && cy < SIDE && cz < SIDE; i++) {
            var section = volume.section(RasterLightingVolume.slot(cx >> 4, cy >> 4, cz >> 4));
            if (section != null && section.voxel(RasterLightingVolume.index(cx & 15, cy & 15, cz & 15)) >>> 24 >= 192) {
                if (face >= 0) counts[face]++;
                return;
            }
            if (tx <= ty && tx <= tz) {
                face = (sx > 0 ? STRIDE + cx + 1 : cx);
                cx += sx;
                tx += stepX;
            } else if (tz <= ty) {
                face = (sz > 0 ? 3 * STRIDE + cz + 1 : 2 * STRIDE + cz);
                cz += sz;
                tz += stepZ;
            } else {
                face = -1;
                cy += sy;
                ty += stepY;
            }
        }
    }
}
