package dev.totem.lumen.render;

import java.util.Arrays;

/** Picks camera-facing receiver planes for a 32-block daylight cache. All coordinates are volume-local. */
public final class LumiaProbePlanes {
    public static final int SLOTS = 4;
    private static final int SIDE = RasterLightingVolume.SIDE;
    private static final int WIDTH = 32;
    private static final int HEIGHTS = SIDE * 16 + 1;

    private static final int SURFACE_BITS = 11; // 0 = absent, 1..1537 = height in sixteenths + 1
    private static final int SURFACE_MASK = (1 << SURFACE_BITS) - 1;

    /** Zero disables a slot. Other keys encode the signed normal, coordinate + 1, and axis offset (Y=0, X=128, Z=256). */
    public final float[] planes = new float[SLOTS];
    // The atlas axes follow the receiver: X/Z for floors, Y/Z or X/Y for walls.
    public final int[] baseX = new int[SLOTS];
    public final int[] baseZ = new int[SLOTS];

    private final int[] votes = new int[2 * HEIGHTS];
    // Footprints start on multiples of four, so each 2x2 square always samples the same column.
    private final int[] columnSurfaces = new int[(SIDE / 2) * (SIDE / 2)];
    private final LumiaWallPlane wall = new LumiaWallPlane();
    private RasterLightingVolume previous;
    private float lastWaterKey;
    private int lastWaterQuads;
    private int lastX, lastZ, lastEye, lastPitch, lastYaw, lastCameraX, lastCameraZ;

    /** Returns true only when the published descriptors change. Callers can upload the arrays directly. */
    public boolean update(RasterLightingVolume volume, double localX, double localY, double localZ,
                          double lookX, double lookY, double lookZ) {
        return update(volume, localX, localY, localZ, lookX, lookY, lookZ, 0f, 0);
    }

    /** waterKey is zero or the signed plane key of an actual horizontal water face. */
    public boolean update(RasterLightingVolume volume, double localX, double localY, double localZ,
                          double lookX, double lookY, double lookZ, float waterKey, int waterQuads) {
        if (volume == null || !Double.isFinite(localX + localY + localZ + lookX + lookY + lookZ)
                || localX < -WIDTH || localX > SIDE + WIDTH || localZ < -WIDTH || localZ > SIDE + WIDTH) {
            previous = null;
            boolean changed = planes[0] != 0;
            Arrays.fill(planes, 0);
            Arrays.fill(baseX, 0);
            Arrays.fill(baseZ, 0);
            return changed;
        }
        int x = footprintBase(localX + lookX * 12);
        int z = footprintBase(localZ + lookZ * 12);
        int eye = (int) Math.round(Math.clamp(localY, -1, SIDE + 1) * 4);
        int pitch = (int) Math.round(Math.clamp(lookY, -1, 1) * 4);
        int yaw = (int)Math.round(Math.atan2(lookX, lookZ) * 8);
        int cameraX = (int)Math.floor(localX / 2), cameraZ = (int)Math.floor(localZ / 2);
        if (!Float.isFinite(waterKey) || Math.abs(waterKey) < 1 || Math.abs(waterKey) > SIDE + 1) waterKey = 0;
        if (previous == volume && x == lastX && z == lastZ && eye == lastEye && pitch == lastPitch
                && lastYaw == yaw && lastCameraX == cameraX && lastCameraZ == cameraZ && waterKey == lastWaterKey
                && waterQuads == lastWaterQuads) {
            return false;
        }
        if (previous != volume) Arrays.fill(columnSurfaces, 0);
        previous = volume;
        lastWaterKey = waterKey;
        lastWaterQuads = waterQuads;
        lastYaw = yaw;
        lastCameraX = cameraX;
        lastCameraZ = cameraZ;
        lastX = x;
        lastZ = z;
        lastEye = eye;
        lastPitch = pitch;
        Arrays.fill(votes, 0);
        // The rounded eye ranges from -4 to 388. Reserve key zero for an unsampled column.
        int eyeKey = eye + 5;
        // One sample per 2x2 square. Stagger both axes so alternating farm rows are represented.
        for (int dz = 0; dz < WIDTH; dz += 2) for (int dx = 0; dx < WIDTH; dx += 2) {
            int cx = x + dx + ((dz >> 1) & 1);
            int cz = z + dz + ((dx >> 1) & 1);
            int weight = 32 - Math.max(Math.abs(dx - WIDTH / 2), Math.abs(dz - WIDTH / 2));
            int index = (cz >> 1) * (SIDE / 2) + (cx >> 1);
            int surfaces = columnSurfaces[index];
            if ((surfaces >>> (2 * SURFACE_BITS)) != eyeKey) {
                surfaces = (eyeKey << (2 * SURFACE_BITS)) | scanColumn(volume, cx, cz, eye * 4);
                columnSurfaces[index] = surfaces;
            }
            int below = (surfaces & SURFACE_MASK) - 1;
            int above = ((surfaces >>> SURFACE_BITS) & SURFACE_MASK) - 1;
            if (below >= 0 && pitch < 4) votes[below] += weight * (4 - pitch);
            if (above >= 0 && pitch > -4) votes[HEIGHTS + above] += weight * (4 + pitch);
        }
        int wallKey = wall.select(volume, localX, localY, localZ, lookX, lookY, lookZ);
        int verticalBase = footprintBase(localY + 12 * lookY);
        // Each ordinary vote represents four columns, with spatial weights from 16 to 32.
        // Give each water quad the lower bound, so a small puddle cannot evict a busy floor.
        int waterVotes = waterQuads * 4 * (4 - pitch);
        boolean changed = false;
        for (int slot = 0; slot < SLOTS; slot++) {
            int best = 0;
            for (int i = 1; i < votes.length; i++) if (votes[i] > votes[best]) best = i;
            boolean present = votes[best] != 0;
            float plane = present ? (1 + (best % HEIGHTS) / 16f) * (best < HEIGHTS ? 1 : -1) : 0;
            int bx = present ? x : 0, bz = present ? z : 0;
            if (plane == waterKey) waterKey = 0;
            // Prefer an unused slot. When all are occupied, retain the highest-voted
            // floor and the reserved wall slot, and replace the weakest remaining floor.
            int lastHorizontal = SLOTS - (wallKey == 0 ? 1 : 2);
            if (waterKey != 0 && (!present || (slot == lastHorizontal && waterVotes >= votes[best]))) {
                plane = waterKey;
                bx = x;
                bz = z;
                waterKey = 0;
            } else if (wallKey != 0 && (slot == SLOTS - 1 || !present)) {
                plane = wallKey;
                boolean alongX = Math.abs(wallKey) < 256;
                bx = alongX ? verticalBase : x;
                bz = alongX ? z : verticalBase;
                wallKey = 0;
            }
            changed |= plane != planes[slot] || bx != baseX[slot] || bz != baseZ[slot];
            planes[slot] = plane;
            baseX[slot] = bx;
            baseZ[slot] = bz;
            votes[best] = 0;
        }
        return changed;
    }

    public static int footprintBase(double focus) {
        int snapped = 4 * (int) Math.round((focus - WIDTH / 2) / 4);
        return Math.clamp(snapped, 0, SIDE - WIDTH);
    }

    private static int scanColumn(RasterLightingVolume volume, int x, int z, int eye) {
        int above = -1, below = -1;
        int previousTop = -1;
        // Scan up one sampled column. Only its closest exposed ceiling above and floor below
        // the camera can win votes. Heights in sixteenths retain lowered blocks and slabs exactly.
        for (int sy = 0; sy < RasterLightingVolume.SECTIONS; sy++) {
            var section = volume.section(RasterLightingVolume.slot(x >> 4, sy, z >> 4));
            for (int ly = 0; ly < 16; ly++) {
                int y = (sy * 16 + ly) * 16;
                int floor = -1, top = -1;
                if (section != null) {
                    int i = RasterLightingVolume.index(x & 15, ly, z & 15);
                    int alpha = section.voxel(i) >>> 24;
                    if (alpha >= 192 || (alpha >= 1 && alpha <= 64)) {
                        floor = y;
                        top = y + (alpha >= 192 ? 16 : 15);
                    } else if (alpha == RasterLightingVolume.LUMIA_SHAPED_TAG && section.hasShapes()) {
                        int shape = section.shapeTexel(i) & 255;
                        if (shape == 57 || shape == 58) {
                            floor = y + (shape == 58 ? 8 : 0);
                            top = floor + 8;
                        }
                    }
                }
                if (previousTop >= 0 && previousTop <= eye && previousTop != floor) below = previousTop;
                if (above < 0 && floor >= 0 && floor >= eye && floor != previousTop) above = floor;
                previousTop = top;
            }
        }
        if (previousTop >= 0 && previousTop <= eye) below = previousTop;
        return ((above + 1) << SURFACE_BITS) | (below + 1);
    }
}
