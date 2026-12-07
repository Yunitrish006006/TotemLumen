package dev.totem.lumen.profile.rgb;

import dev.totem.lumen.gameplay.light.PackedRgbLight;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class CpuGpuChannelPrecisionTest {
    @Test
    void preservesChannelTimesAlphaUntilNormalization() {
        assertEquals(143.0f / 225.0f, PackedRgbLight.normalizedChannel(13, 11), 0.000001f);
        for (int hue = 0; hue <= 15; hue++) {
            for (int alpha = 0; alpha <= 15; alpha++) {
                assertEquals((hue * alpha) / 225.0f,
                        PackedRgbLight.normalizedChannel(hue, alpha), 0.000001f);
            }
        }
    }
}
