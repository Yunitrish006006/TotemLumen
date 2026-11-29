package dev.totem.lumen.render;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LumiaSunClockTest {
    @Test void samplesAtTheChosenCadenceOnDifferentFrameRates() {
        for (int fps : new int[]{23, 47, 120, 144}) {
            for (int hz : new int[]{0, 30, 60}) {
                var clock = new LumiaSunClock();
                int updates = 0;
                for (int frame = 0; frame < fps; frame++) {
                    float angle = clock.sample(frame, hz, frame * 1_000_000_000L / fps, false);
                    if (angle == frame) updates++;
                }
                assertEquals(hz == 0 ? fps : Math.min(fps, hz), updates);
            }
        }
    }

    @Test void sceneAndSettingChangesTakeEffectImmediately() {
        var clock = new LumiaSunClock();
        assertEquals(1f, clock.sample(1, 30, 0, false));
        assertEquals(1f, clock.sample(2, 30, 8_000_000, false));
        assertEquals(3f, clock.sample(3, 30, 15_000_000, true));
        assertEquals(3f, clock.sample(4, 30, 20_000_000, false));
        assertEquals(5f, clock.sample(5, 30, 34_000_000, false));
        assertEquals(6f, clock.sample(6, 60, 35_000_000, false));
        assertEquals(7f, clock.sample(7, 60, 5_000_000_000L, false));
        assertEquals(8f, clock.sample(8, 0, 5_001_000_000L, false));
        assertEquals(9f, clock.sample(9, 30, 5_002_000_000L, false));
        clock.reset();
        assertEquals(10f, clock.sample(10, 30, 5_003_000_000L, false));
    }
}
