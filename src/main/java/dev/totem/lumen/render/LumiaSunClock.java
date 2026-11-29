package dev.totem.lumen.render;

/** Samples only the visual sun angle. Geometry invalidations can request the live angle between deadlines. */
public final class LumiaSunClock {
    private int previousHz = -1;
    private long nextSample;
    private float angle;

    public float sample(float liveAngle, int hz, long now, boolean sceneChanged) {
        if (hz == 0) {
            angle = liveAngle;
        } else if (hz != previousHz) {
            angle = liveAngle;
            nextSample = now + 1_000_000_000L / hz;
        } else if (now - nextSample >= 0) {
            angle = liveAngle;
            long period = 1_000_000_000L / hz;
            // Keep the sampling phase even when the next frame arrives between deadlines.
            nextSample = now + period - (now - nextSample) % period;
        } else if (sceneChanged) {
            angle = liveAngle;
        }
        previousHz = hz;
        return angle;
    }

    public void reset() {
        previousHz = -1;
    }
}
