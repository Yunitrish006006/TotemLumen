package dev.totem.lumen.render;

import java.util.WeakHashMap;

/** Air-only box around a palette emitter, confined to its immutable section. */
public final class LumiaEmitterClearance {
    private static final int[] STRIDES = {1, 256, 16};
    private final WeakHashMap<RasterLightingVolume.Section, int[]> bounds = new WeakHashMap<>();

    public int packed(RasterLightingVolume volume, RasterDirectLights.Light light) {
        int x = light.x(), y = light.y(), z = light.z();
        var section = volume.section(RasterLightingVolume.slot(x >> 4, y >> 4, z >> 4));
        // The selector emits at most one (fixed) light per octant in each section.
        int octant = ((x & 8) >> 3) | ((z & 8) >> 2) | ((y & 8) >> 1);
        int[] values = bounds.computeIfAbsent(section, unused -> new int[8]);
        if (values[octant] == 0) values[octant] = 1 + compute(section, x & 15, y & 15, z & 15);
        return values[octant] - 1;
    }

    static int compute(RasterLightingVolume.Section section, int x, int y, int z) {
        int[] center = {x, y, z}, low = center.clone(), high = center.clone();
        int blocked = 0, packed = 0;
        for (int step = 1; step <= 7; step++) {
            for (int face = 0; face < 6; face++) {
                if ((blocked & (1 << face)) != 0) continue;
                int axis = face % 3;
                boolean positive = face >= 3;
                int side = center[axis] + (positive ? step : -step);
                if (side < 0 || side >= 16 || !clearFace(section, axis, side, low, high)) {
                    blocked |= 1 << face;
                    continue;
                }
                (positive ? high : low)[axis] = side;
                // Two bits per axis encode radii 0, 1, 3 or 7.
                if (step == 1 || step == 3 || step == 7) {
                    packed += 1 << (axis * 2 + (positive ? 8 : 0));
                }
            }
        }
        return packed;
    }

    private static boolean clearFace(RasterLightingVolume.Section section, int axis, int side, int[] low, int[] high) {
        int u = (axis + 1) % 3, v = (axis + 2) % 3;
        for (int a = low[u]; a <= high[u]; a++) {
            int start = side * STRIDES[axis] + a * STRIDES[u];
            for (int b = low[v]; b <= high[v]; b++) {
                if ((section.voxel(start + b * STRIDES[v]) >>> 24) != 128) return false;
            }
        }
        return true;
    }
}
