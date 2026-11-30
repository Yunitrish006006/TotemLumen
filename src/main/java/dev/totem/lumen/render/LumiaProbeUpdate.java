package dev.totem.lumen.render;

import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.List;

/** Plans transfers and redraws of the inclusive 129x129 direct and 9x9 ambient grids. */
public final class LumiaProbeUpdate {
    public static final int LAYER_HEIGHT = 130;
    public static final int SAMPLES_PER_PLANE = 129 * 129 + 9 * 9;

    public record Rect(int x, int y, int width, int height) {}
    public record Copy(int sourceX, int sourceY, Rect destination) {}

    public final List<Copy> copies = new ArrayList<>();
    public final List<Rect> redraws = new ArrayList<>();
    public final boolean swapAtlas;

    /** Descriptors of the last successfully submitted atlas, without plane-selection state. */
    public static final class Published {
        private final float[] keys = new float[LumiaProbePlanes.SLOTS];
        private final int[] x = new int[LumiaProbePlanes.SLOTS], z = new int[LumiaProbePlanes.SLOTS];

        public void record(LumiaProbePlanes planes) {
            System.arraycopy(planes.planes, 0, keys, 0, keys.length);
            System.arraycopy(planes.baseX, 0, x, 0, x.length);
            System.arraycopy(planes.baseZ, 0, z, 0, z.length);
        }
    }

    public LumiaProbeUpdate(Published previous, LumiaProbePlanes current) {
        for (int next = 0; next < LumiaProbePlanes.SLOTS; next++) {
            float key = current.planes[next];
            if (key == 0) continue;
            int old = 0;
            while (old < LumiaProbePlanes.SLOTS && previous.keys[old] != key) old++;
            grid(previous, old, current, next, true);
            grid(previous, old, current, next, false);
        }
        // Transfer the retained rectangles to a second image only if anything actually moves.
        // Otherwise every retained rectangle already occupies its destination in the original.
        swapAtlas = copies.stream().anyMatch(c -> c.sourceX != c.destination.x || c.sourceY != c.destination.y);
        if (!swapAtlas) copies.clear();
    }

    /** In-place refresh when resident sections change under fixed planes and lighting. */
    public LumiaProbeUpdate(RasterLightingVolume before, RasterLightingVolume after, LumiaProbePlanes planes, Matrix4f orbit) {
        swapAtlas = false;
        int[] low = {96, 96, 96}, high = {0, 0, 0};
        for (int slot = 0; slot < RasterLightingVolume.SLOTS; slot++) {
            if (before.section(slot) == after.section(slot)) continue;
            int side = RasterLightingVolume.SECTIONS;
            int[] start = {16 * (slot % side), 16 * (slot / (side * side)), 16 * (slot / side % side)};
            for (int axis = 0; axis < 3; axis++) {
                low[axis] = Math.min(low[axis], start[axis]);
                high[axis] = Math.max(high[axis], start[axis] + 16);
            }
        }
        if (low[0] >= high[0]) return;
        // Sweep the edited box backwards along each 32-block direct visibility ray.
        // One extra block covers lattice placement checks, surface offset and DDA seam ties.
        for (int axis = 0; axis < 3; axis++) {
            float positive = 0, negative = 0;
            for (int ray = 0; ray < 3; ray++) {
                positive = Math.max(positive, orbit.get(ray, axis));
                negative = Math.min(negative, orbit.get(ray, axis));
            }
            low[axis] -= 1 + (int)Math.ceil(32 * positive);
            high[axis] += 1 + (int)Math.ceil(-32 * negative);
        }
        for (int layer = 0; layer < planes.planes.length; layer++) {
            float key = Math.abs(planes.planes[layer]);
            if (key == 0) continue;
            int row = layer * LAYER_HEIGHT;
            // Ambient probes also see sideways and bounce; keep all 81 current.
            redraws.add(new Rect(LAYER_HEIGHT, row, 9, 9));
            int code = (int)(key / 128);
            int normal = code == 0 ? 1 : code == 1 ? 0 : 2;
            float plane = key - code * 128 - 1;
            if (plane < low[normal] || plane > high[normal]) continue;
            int u = normal == 0 ? 1 : 0, v = normal == 2 ? 1 : 2;
            int x = Math.max(0, 4 * (low[u] - planes.baseX[layer]));
            int y = Math.max(0, 4 * (low[v] - planes.baseZ[layer]));
            int endX = Math.min(129, 4 * (high[u] - planes.baseX[layer]) + 1);
            int endY = Math.min(129, 4 * (high[v] - planes.baseZ[layer]) + 1);
            if (endX > x && endY > y) redraws.add(new Rect(x, row + y, endX - x, endY - y));
        }
    }

    private void grid(Published previous, int old, LumiaProbePlanes current, int next, boolean direct) {
        int size = direct ? 129 : 9;
        int x = direct ? 0 : LAYER_HEIGHT, y = next * LAYER_HEIGHT;
        if (old == LumiaProbePlanes.SLOTS) {
            redraws.add(new Rect(x, y, size, size));
            return;
        }
        // Bases are multiples of four blocks. Both grids share exactly representable lattice points.
        int dx = current.baseX[next] - previous.x[old], dy = current.baseZ[next] - previous.z[old];
        dx = direct ? dx * 4 : dx / 4;
        dy = direct ? dy * 4 : dy / 4;
        int left = Math.max(0, -dx), top = Math.max(0, -dy);
        int right = Math.min(size, size - dx), bottom = Math.min(size, size - dy);
        if (left >= right || top >= bottom) {
            redraws.add(new Rect(x, y, size, size));
            return;
        }
        copies.add(new Copy(x + left + dx, old * LAYER_HEIGHT + top + dy,
                new Rect(x + left, y + top, right - left, bottom - top)));
        // The retained rectangle meets an outer edge on each axis. These strips never overlap.
        if (top > 0) redraws.add(new Rect(x, y, size, top));
        if (bottom < size) redraws.add(new Rect(x, y + bottom, size, size - bottom));
        if (left > 0) redraws.add(new Rect(x, y + top, left, bottom - top));
        if (right < size) redraws.add(new Rect(x + right, y + top, size - right, bottom - top));
    }
}
