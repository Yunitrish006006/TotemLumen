package dev.totem.lumen.render;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LumiaEmitterMasksTest {
    private final LumiaEmitterMasks masks = new LumiaEmitterMasks();

    @Test void orderedBitsIncludeEveryChannelAndRebuildClearsOldSlots() {
        var sources = Collections.nCopies(32, new RasterDirectLights.Light(7, 7, 7, 0xff0000ff));
        masks.rebuild(sources);
        assertEquals(-1, masks.texel(0, 0));
        assertEquals(0, masks.texel(3, 0));
        assertEquals(0, masks.texel(2 + 12 * 2, 2)); // diagonal outside the sphere
        masks.rebuild(List.of(sources.getFirst()));
        assertEquals(1, masks.texel(0, 0));
        masks.rebuild(List.of());
        assertEquals(0, masks.texel(0, 0));
    }

    @Test void sphereContributionsSurviveInteriorAndExteriorAddressing() {
        var random = new Random(761);
        var lights = new ArrayList<RasterDirectLights.Light>();
        for (int i = 0; i < 32; i++) {
            int x = i % 3 == 0 ? 0 : random.nextInt(96);
            int y = i % 3 == 1 ? 95 : random.nextInt(96);
            int z = i % 3 == 2 ? 95 : random.nextInt(96);
            lights.add(new RasterDirectLights.Light(x, y, z, random.nextInt()));
        }
        masks.rebuild(lights);
        for (int i = 0; i < lights.size(); i++) {
            var light = lights.get(i);
            int rgb = light.abgr();
            double radius = 12.5 / 255 * Math.max((rgb >>> 16) & 255, Math.max(rgb & 255, (rgb >>> 8) & 255));
            for (int j = 0; j < 256; j++) {
                double dx = random.nextGaussian(), dy = random.nextGaussian(), dz = random.nextGaussian();
                double scale = radius * .999999 / Math.sqrt(dx * dx + dy * dy + dz * dz);
                int cx = shaderCell(light.x() + .5 + scale * dx);
                int cy = shaderCell(light.y() + .5 + scale * dy);
                int cz = shaderCell(light.z() + .5 + scale * dz);
                assertNotEquals(0, masks.texel(cx + 12 * cz, cy) & (1 << i));
            }
        }
    }

    private static int shaderCell(double origin) {
        return (int) Math.clamp(origin * .125, 0., 11.);
    }
}
