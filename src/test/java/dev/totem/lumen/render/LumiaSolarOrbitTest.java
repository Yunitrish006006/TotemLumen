package dev.totem.lumen.render;

import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LumiaSolarOrbitTest {
    @Test void followsVanillaAngleAcrossMidnightAndPreservesBothDiscWidths() {
        var sample = new Matrix4f();
        double[] discX = {.79, -.56, -.23}, discY = {.19, .59, -.78};
        for (boolean soft : new boolean[]{false, true}) {
            double radius = soft ? .095 : .055;
            for (int i = -5000; i <= 5000; ++i) {
                float angle = (float)(i * Math.PI / 2000);
                LumiaSolarOrbit.sample(angle, soft, sample);
                double x = -Math.sin(angle), y = Math.cos(angle);
                assertEquals(x, sample.m30(), 5e-7);
                assertEquals(y, sample.m31(), 5e-7);
                assertEquals(soft ? 1 : 0, sample.m32());
                assertEquals(radius, sample.m33(), 1e-7);
                for (int ray = 0; ray < 3; ray++) {
                    double dx = radius * discX[ray], dz = radius * discY[ray];
                    double length = Math.sqrt(1 + dx * dx + dz * dz);
                    assertEquals((x + dx * y) / length, sample.get(ray, 0), 5e-7);
                    assertEquals((y - dx * x) / length, sample.get(ray, 1), 5e-7);
                    assertEquals(dz / length, sample.get(ray, 2), 5e-7);
                }
            }
        }
    }
}
