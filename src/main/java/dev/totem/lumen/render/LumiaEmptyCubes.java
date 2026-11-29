package dev.totem.lumen.render;

/** Reusable, upload-only occupancy pyramid for a single 16³ Lumia atlas tile. */
public final class LumiaEmptyCubes {
    private final byte[][] levels = {new byte[4096], new byte[512], new byte[64], new byte[8], new byte[1]};

    public void prepare(RasterLightingVolume.Section section) {
        for (int i = 0; i < 4096; i++) {
            levels[0][i] = (byte) (section.voxel(i) >>> 24 == 128 ? 1 : 0);
        }
        // Each parent is empty exactly when all eight children are empty.
        for (int level = 1; level < levels.length; level++) {
            int side = 16 >> level;
            int row = side * 2;
            int layer = row * row;
            byte[] children = levels[level - 1];
            for (int y = 0; y < side; y++) for (int z = 0; z < side; z++) for (int x = 0; x < side; x++) {
                int i = 2 * (y * layer + z * row + x);
                int empty = children[i] & children[i + 1] & children[i + row] & children[i + row + 1]
                        & children[i + layer] & children[i + layer + 1]
                        & children[i + layer + row] & children[i + layer + row + 1];
                levels[level][(y * side + z) * side + x] = (byte) empty;
            }
        }
        // Propagate the largest containing cube down to the 2³ grid. A zero parent
        // leaves its children free to carry their own smaller cubes.
        for (int level = 4; level > 1; level--) {
            int side = 16 >> level;
            int row = side * 2;
            int layer = row * row;
            byte[] children = levels[level - 1];
            for (int y = 0; y < side; y++) for (int z = 0; z < side; z++) for (int x = 0; x < side; x++) {
                byte size = levels[level][(y * side + z) * side + x];
                if (size == 0) continue;
                if (size == 1) size = (byte) level;
                int i = 2 * (y * layer + z * row + x);
                children[i] = children[i + 1] = children[i + row] = children[i + row + 1] = size;
                children[i + layer] = children[i + layer + 1] = size;
                children[i + layer + row] = children[i + layer + row + 1] = size;
            }
        }
    }

    public int atlasTexel(int index, int voxel) {
        int x = (index & 15) >> 1;
        int z = ((index >> 4) & 15) >> 1;
        int y = index >> 9;
        int level = levels[1][(y * 8 + z) * 8 + x];
        return level == 0 ? voxel : ((163 + level) << 24) | (voxel & 0xffffff);
    }
}
