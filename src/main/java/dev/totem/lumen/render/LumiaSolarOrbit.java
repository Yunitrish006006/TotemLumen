package dev.totem.lumen.render;

import org.joml.Matrix4f;

/** One revolution sampled by vanilla sky angle, independent of clock speed and world geometry. */
public final class LumiaSolarOrbit {
    private static final int STEPS = 4096;
    private static final double TURN = 2 * Math.PI;
    private static final double[] DISC_X = {.79, -.56, -.23};
    private static final double[] DISC_Y = {.19, .59, -.78};
    private static final LumiaSolarOrbit STANDARD = new LumiaSolarOrbit(.055f);
    private static final LumiaSolarOrbit SOFT = new LumiaSolarOrbit(.095f);

    // Each row holds XY for the three disc samples followed by XY for the center.
    private final float[] orbit = new float[(STEPS + 1) * 8];
    private final float[] rayZ = new float[3];
    private final float radius;

    private LumiaSolarOrbit(float radius) {
        this.radius = radius;
        for (int ray = 0; ray < 3; ray++) {
            double dx = radius * DISC_X[ray], dz = radius * DISC_Y[ray];
            double invLength = 1 / Math.sqrt(1 + dx * dx + dz * dz);
            rayZ[ray] = (float)(dz * invLength);
            for (int step = 0; step < STEPS; step++) {
                double angle = step * TURN / STEPS;
                double x = -Math.sin(angle), y = Math.cos(angle);
                int row = step * 8;
                orbit[row + 2 * ray] = (float)((x + dx * y) * invLength);
                orbit[row + 2 * ray + 1] = (float)((y - dx * x) * invLength);
                orbit[row + 6] = (float)x;
                orbit[row + 7] = (float)y;
            }
        }
        System.arraycopy(orbit, 0, orbit, STEPS * 8, 8);
    }

    /** The last column holds the central XY direction, soft lighting flag and apparent angular radius. */
    public static void sample(float angle, boolean soft, Matrix4f result) {
        var path = soft ? SOFT : STANDARD;
        double turns = angle / TURN;
        double phase = (turns - Math.floor(turns)) * STEPS;
        int step = Math.min((int)phase, STEPS - 1);
        float blend = (float)(phase - step);
        for (int column = 0; column < 4; column++) {
            int index = 8 * step + 2 * column;
            float x = path.orbit[index], y = path.orbit[index + 1];
            result.set(column, 0, x + blend * (path.orbit[index + 8] - x));
            result.set(column, 1, y + blend * (path.orbit[index + 9] - y));
            result.set(column, 2, column == 3 ? (soft ? 1f : 0f) : path.rayZ[column]);
            result.set(column, 3, column == 3 ? path.radius : 0f);
        }
    }
}
