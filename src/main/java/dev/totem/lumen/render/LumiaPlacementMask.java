package dev.totem.lumen.render;

/** Placement certificates for a single aligned probe plane. RGBA stores the four quarter-block rows. */
public final class LumiaPlacementMask {
    public static final int SIZE = 33;
    private static final int FOOTPRINT = SIZE + 5; // Includes the negative seam and the far ambient edge.
    private final long[] clearRows = new long[FOOTPRINT];
    private final int[] pixels = new int[SIZE * SIZE];
    private final RasterLightingVolume.Section[] sections = new RasterLightingVolume.Section[16];
    private float key;
    private int baseU, baseV;

    public int texel(int u, int v) { return pixels[v * SIZE + u]; }

    public boolean update(float planeKey, int u0, int v0, RasterLightingVolume volume, LumiaVoxelAtlas atlas) {
        boolean changed = planeKey != key || u0 != baseU || v0 != baseV;
        key = planeKey;
        baseU = u0;
        baseV = v0;
        if (key == 0) return false;
        int axis = (int)Math.abs(key) / 128; // Y, X, Z in descriptor order
        int fixed = (int)Math.floor(Math.abs(key) - axis * 128 - 1 + Math.copySign(.03f, key));
        int firstU = (baseU - 1) >> 4, firstV = (baseV - 1) >> 4;
        int lastU = (baseU + SIZE + 3) >> 4, lastV = (baseV + SIZE + 3) >> 4;
        for (int sv = firstV; sv <= lastV; sv++) for (int su = firstU; su <= lastU; su++) {
            var section = resident(axis, fixed >> 4, su, sv, volume, atlas);
            int i = (sv - firstV) * 4 + su - firstU;
            changed |= sections[i] != section;
            sections[i] = section;
        }
        if (!changed) return false;
        for (int v = 0; v < FOOTPRINT; v++) {
            long row = 0;
            int cv = baseV - 1 + v;
            for (int u = 0; u < FOOTPRINT; u++) {
                int cu = baseU - 1 + u;
                var section = sections[((cv >> 4) - firstV) * 4 + (cu >> 4) - firstU];
                int tag = section == null ? 0 : section.voxel(index(axis, fixed & 15, cu & 15, cv & 15, 16)) >>> 24;
                // The upload pyramid only replaces tag 128 with an equivalent empty cube (164..167).
                if (tag == 0 || tag == 128 || (tag >= 164 && tag <= 167)) row |= 1L << u;
            }
            clearRows[v] = row;
        }
        for (int v = 0; v < SIZE; v++) {
            long before = clearRows[v], center = clearRows[v + 1], after = clearRows[v + 2];
            boolean ambientRow = (v & 3) == 0;
            long ambient = ambientRow ? before & center & after & clearRows[v + 3] & clearRows[v + 4] & clearRows[v + 5] : 0;
            for (int u = 0; u < SIZE; u++) {
                int middle = quarterRow(center, u);
                int value = quarterRow(before & center, u) | (middle << 8) | (middle << 16) | (quarterRow(center & after, u) << 24);
                if (ambientRow && (u & 3) == 0 && ((ambient >>> u) & 63) == 63) value |= 16;
                pixels[v * SIZE + u] = value;
            }
        }
        return true;
    }

    private static int quarterRow(long clear, int u) {
        // Left/right quarter cells also cover their neighboring unit cell at the integer seam.
        int cells = (int)(clear >>> u);
        if ((cells & 2) == 0) return 0;
        return 6 | (cells & 1) | ((cells & 4) << 1);
    }

    private static RasterLightingVolume.Section resident(int axis, int fixed, int u, int v,
                                                           RasterLightingVolume volume, LumiaVoxelAtlas atlas) {
        int side = RasterLightingVolume.SECTIONS;
        if (fixed < 0 || fixed >= side || u < 0 || u >= side || v < 0 || v >= side) return null;
        int slot = index(axis, fixed, u, v, side);
        return atlas.entry(slot) == 0 ? null : volume.section(slot);
    }

    private static int index(int axis, int fixed, int u, int v, int side) {
        return switch (axis) {
            case 0 -> (fixed * side + v) * side + u; // floor: X/Z
            case 1 -> (u * side + v) * side + fixed; // X wall: Y/Z
            default -> (v * side + fixed) * side + u; // Z wall: X/Y
        };
    }
}
