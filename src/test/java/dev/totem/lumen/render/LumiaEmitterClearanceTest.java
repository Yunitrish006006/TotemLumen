package dev.totem.lumen.render;

import java.util.Arrays;
import java.util.Random;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LumiaEmitterClearanceTest {
    @Test void includesOnlyClearCellsOfTheOwningSection() {
        int[] voxels = new int[4096];
        Arrays.fill(voxels, RasterLightingVolume.AIR);
        voxels[RasterLightingVolume.index(8, 8, 8)] = 0xffffffff;
        assertEquals(0x3f3f, LumiaEmitterClearance.compute(new RasterLightingVolume.Section(voxels), 8, 8, 8));

        for (int tag : new int[]{0, 1, 80, 129, 163, 255}) {
            voxels[RasterLightingVolume.index(9, 8, 8)] = tag << 24;
            var section = new RasterLightingVolume.Section(voxels);
            int bounds = LumiaEmitterClearance.compute(section, 8, 8, 8);
            assertEquals(0x3c3f, bounds);
        }
        assertEquals(0, LumiaEmitterClearance.compute(new RasterLightingVolume.Section(voxels), 0, 0, 0) & 255);
    }

    @Test void everyDecodedBoxExcludesOffAxisBlockers() {
        var random = new Random(364);
        int[] voxels = new int[4096];
        for (int trial = 0; trial < 160; trial++) {
            Arrays.fill(voxels, RasterLightingVolume.AIR);
            for (int j = 0; j < trial; j++) voxels[random.nextInt(4096)] = 0xa3000000;
            int cx = random.nextInt(16), cy = random.nextInt(16), cz = random.nextInt(16);
            int bounds = LumiaEmitterClearance.compute(new RasterLightingVolume.Section(voxels), cx, cy, cz);
            for (int y = cy - extent(bounds, 2); y <= cy + extent(bounds, 10); y++) {
                for (int z = cz - extent(bounds, 4); z <= cz + extent(bounds, 12); z++) {
                    for (int x = cx - extent(bounds, 0); x <= cx + extent(bounds, 8); x++) {
                        assertTrue(x >= 0 && x < 16 && y >= 0 && y < 16 && z >= 0 && z < 16);
                        if (x != cx || y != cy || z != cz) {
                            assertEquals(RasterLightingVolume.AIR, voxels[RasterLightingVolume.index(x, y, z)]);
                        }
                    }
                }
            }
        }
    }

    private static int extent(int bounds, int shift) {
        return (1 << ((bounds >>> shift) & 3)) - 1;
    }
}
