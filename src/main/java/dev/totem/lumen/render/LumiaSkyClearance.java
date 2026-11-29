package dev.totem.lumen.render;

import java.util.Arrays;
import java.util.WeakHashMap;

import static dev.totem.lumen.render.RasterLightingVolume.SECTIONS;
import static dev.totem.lumen.render.RasterLightingVolume.SIDE;

/** Conservative local sky-ray clearance when vertical rise is at least half the horizontal Chebyshev distance. */
public final class LumiaSkyClearance {
    // Section payloads are immutable and retain Object identity equality.
    private final WeakHashMap<RasterLightingVolume.Section, byte[]> tops = new WeakHashMap<>();
    private final int[] doubled = new int[SIDE * SIDE];
    private final byte[] clearance = new byte[SIDE * SIDE];
    private int maximumY;

    public void update(RasterLightingVolume volume) {
        Arrays.fill(doubled, 0);
        for (int sy = 0; sy < SECTIONS; sy++) for (int sz = 0; sz < SECTIONS; sz++) for (int sx = 0; sx < SECTIONS; sx++) {
            var section = volume.section(RasterLightingVolume.slot(sx, sy, sz));
            if (section == null) continue;
            byte[] heights = tops.computeIfAbsent(section, LumiaSkyClearance::columnTops);
            for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                int height = heights[z * 16 + x];
                if (height > 0) doubled[(sz * 16 + z) * SIDE + sx * 16 + x] = 2 * (sy * 16 + height);
            }
        }

        // In doubled height units, one step in any of the eight directions costs one.
        sweep(0, SIDE, 1);
        sweep(SIDE - 1, -1, -1);
        int highest = 0;
        for (int z = 0; z < SIDE; z++) for (int x = 0; x < SIDE; x++) {
            // Adjacent cells share an edge or a corner. A ray can enter one immediately,
            // so measure distance from the closest neighbor, then round the height up.
            int bound = 0;
            for (int nz = Math.max(0, z - 1); nz <= Math.min(SIDE - 1, z + 1); nz++) {
                for (int nx = Math.max(0, x - 1); nx <= Math.min(SIDE - 1, x + 1); nx++) {
                    bound = Math.max(bound, doubled[nz * SIDE + nx]);
                }
            }
            int height = (bound + 1) / 2;
            clearance[z * SIDE + x] = (byte) height;
            highest = Math.max(highest, height);
        }
        maximumY = highest;
    }

    private static byte[] columnTops(RasterLightingVolume.Section section) {
        byte[] result = new byte[256];
        for (int column = 0; column < result.length; column++) {
            for (int y = 15; y >= 0; y--) {
                int alpha = section.voxel(y * 256 + column) >>> 24;
                if (alpha == 0 || alpha == 128) continue;
                result[column] = (byte) (y + 1);
                break;
            }
        }
        return result;
    }

    private void sweep(int start, int end, int step) {
        for (int z = start; z != end; z += step) for (int x = start; x != end; x += step) {
            int i = z * SIDE + x;
            int incoming = 0;
            if (x != start) incoming = doubled[i - step];
            if (z != start) {
                int previous = i - step * SIDE;
                incoming = Math.max(incoming, doubled[previous]);
                if (x != start) incoming = Math.max(incoming, doubled[previous - step]);
                if (x + step != end) incoming = Math.max(incoming, doubled[previous + step]);
            }
            doubled[i] = Math.max(doubled[i], incoming - 1);
        }
    }

    /** Both the distance sweep and the neighbor maximum preserve the highest column top. */
    public int maximumY() {
        return maximumY;
    }

    public int minimumY(int x, int z) {
        if (x < 0 || x >= SIDE || z < 0 || z >= SIDE) return 255;
        return Byte.toUnsignedInt(clearance[z * SIDE + x]);
    }
}
