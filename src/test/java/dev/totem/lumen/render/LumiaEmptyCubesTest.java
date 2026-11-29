package dev.totem.lumen.render;

import java.util.Arrays;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LumiaEmptyCubesTest {
    @Test void uploadKeepsRgbAndCpuEmittersAcrossTileReuse() {
        var cubes = new LumiaEmptyCubes();
        int[] voxels = new int[4096];
        Arrays.fill(voxels, RasterLightingVolume.AIR);
        voxels[0] |= 0x359fcc;
        var section = new RasterLightingVolume.Section(voxels, true);
        cubes.prepare(section);
        assertEquals(0xa7359fcc, cubes.atlasTexel(0, section.voxel(0)));
        assertEquals(0x80359fcc, section.voxel(0));
        assertEquals(0, section.emitter(0));

        // A single non-air cell invalidates only its ancestors.
        for (int tag : new int[] {0, 1, 64, 80, 96, 129, 163, 255}) {
            int blocked = RasterLightingVolume.index(9, 6, 13);
            voxels[blocked] = (tag << 24) | 0xabc123;
            section = new RasterLightingVolume.Section(voxels);
            cubes.prepare(section);
            for (int i = 0; i < 4096; i++) {
                int voxel = section.voxel(i);
                int different = i ^ blocked;
                int expected = (different & 0x888) != 0 ? 166 : (different & 0x444) != 0 ? 165
                        : (different & 0x222) != 0 ? 164 : voxel >>> 24;
                assertEquals((expected << 24) | (voxel & 0xffffff), cubes.atlasTexel(i, voxel));
            }
        }
    }
}
