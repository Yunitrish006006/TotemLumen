package dev.totem.lumen.render;

import java.util.Arrays;
import java.util.List;

/** Volume-local eight-block cells. RGBA holds the 32 palette membership bits, low byte first. */
public final class LumiaEmitterMasks {
    private static final int CELL = 8;
    private static final int GRID = RasterLightingVolume.SIDE / CELL;
    public static final int WIDTH = GRID * GRID, HEIGHT = GRID;
    private final int[] masks = new int[WIDTH * HEIGHT];

    public int texel(int column, int row) {
        return masks[column + WIDTH * row];
    }

    public void rebuild(List<RasterDirectLights.Light> lights) {
        Arrays.fill(masks, 0);
        for (int slot = 0; slot < lights.size(); slot++) {
            var light = lights.get(slot);
            int color = light.abgr();
            int peak = Math.max(color & 255, Math.max((color >>> 8) & 255, (color >>> 16) & 255));
            // Pad the shader radius for UNORM decoding and float rounding at the sphere boundary.
            double radius = 12.5 * peak / 255.0 + .001;
            double x = light.x() + .5, y = light.y() + .5, z = light.z() + .5;
            for (int cy = cell(y - radius); cy <= cell(y + radius); cy++) {
                double dy = gap(y, cy);
                for (int cz = cell(z - radius); cz <= cell(z + radius); cz++) {
                    double dz = gap(z, cz);
                    for (int cx = cell(x - radius); cx <= cell(x + radius); cx++) {
                        double dx = gap(x, cx);
                        if (dx * dx + dy * dy + dz * dz <= radius * radius) {
                            masks[cx + GRID * cz + WIDTH * cy] |= 1 << slot;
                        }
                    }
                }
            }
        }
    }

    private static int cell(double point) {
        return Math.clamp((int) Math.floor(point / CELL), 0, GRID - 1);
    }

    private static double gap(double point, int cell) {
        return Math.max(0, Math.max(cell * CELL - point, point - (cell + 1) * CELL));
    }
}
