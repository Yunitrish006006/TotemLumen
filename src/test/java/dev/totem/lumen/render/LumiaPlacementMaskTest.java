package dev.totem.lumen.render;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class LumiaPlacementMaskTest {
    private final LumiaVoxelAtlas atlas = new LumiaVoxelAtlas();
    private final LumiaPlacementMask mask = new LumiaPlacementMask();

    @Test void packedPhasesMatchTheShaderFootprintAcrossAxesSeamsAndMissingTiles() {
        var sections = new RasterLightingVolume.Section[RasterLightingVolume.SLOTS];
        var random = new Random(125);
        int[] tags = {0, 128, 164, 165, 166, 167, 1, 64, 80, 163, 192, 255};
        for (int s = 0; s < sections.length; s++) {
            int[] voxels = new int[4096];
            for (int i = 0; i < voxels.length; i++) {
                int tag = random.nextInt(8) == 0 ? tags[random.nextInt(tags.length)] : 128;
                voxels[i] = tag << 24;
            }
            sections[s] = new RasterLightingVolume.Section(voxels);
        }
        var volume = new RasterLightingVolume(-48, -64, -48, 1, sections);
        atlas.update(volume, (tile, section) -> {});
        for (int pass = 0; pass < 2; pass++) {
            for (int axis = 0; axis < 3; axis++) for (float height : new float[]{0, 32.5f, 96}) {
                for (int sign : new int[]{-1, 1}) {
                    float key = (1 + axis * 128 + height) * sign;
                    int u0 = sign > 0 ? 64 : 0, v0 = 64 - u0;
                    mask.update(key, u0, v0, volume, atlas);
                    verify(volume, axis, (int)Math.floor(height + sign * .03f), u0, v0, true);
                    verify(volume, axis, (int)Math.floor(height + sign * .03f), u0, v0, false);
                    assertFalse(mask.update(key, u0, v0, volume, atlas));
                }
            }
            while (!atlas.isComplete(volume)) atlas.update(volume, (tile, section) -> {});
        }
    }

    @Test void observesTileReplacementResidencyAndUnaffectedSnapshots() {
        var sections = new RasterLightingVolume.Section[RasterLightingVolume.SLOTS];
        int[] voxels = new int[4096];
        Arrays.fill(voxels, 0xff000000);
        Arrays.fill(sections, new RasterLightingVolume.Section(voxels));
        var first = new RasterLightingVolume(0, 0, 0, 1, sections);
        float key = 17;
        atlas.update(first, (tile, section) -> {});
        assertTrue(mask.update(key, 0, 0, first, atlas));
        assertEquals(15 + 16, mask.texel(0, 0) & 255);
        while (!atlas.isComplete(first)) atlas.update(first, (tile, section) -> {});
        assertTrue(mask.update(key, 0, 0, first, atlas));
        assertEquals(0, mask.texel(0, 0));
        sections[RasterLightingVolume.slot(0, 1, 0)] = new RasterLightingVolume.Section(new int[4096]);
        var next = new RasterLightingVolume(0, 0, 0, 2, sections);
        atlas.update(next, (tile, section) -> {});
        assertTrue(mask.update(key, 0, 0, next, atlas));
        assertEquals(31, mask.texel(0, 0) & 255);
        sections[sections.length - 1] = null;
        var unrelated = new RasterLightingVolume(0, 0, 0, 3, sections);
        atlas.update(unrelated, (tile, section) -> {});
        assertFalse(mask.update(key, 0, 0, unrelated, atlas));
    }

    private void verify(RasterLightingVolume volume, int axis, int fixed, int u0, int v0, boolean direct) {
        double spacing = direct ? .25 : 4;
        int last = direct ? 128 : 8;
        for (int j = 0; j <= last; j++) for (int i = 0; i <= last; i++) {
            double u = u0 + i * spacing, v = v0 + j * spacing;
            boolean clear = true;
            for (int y = (int)Math.floor(v - .0001); y <= Math.floor(v + spacing); y++) {
                for (int x = (int)Math.floor(u - .0001); x <= Math.floor(u + spacing); x++) {
                    int cx = axis == 1 ? fixed : x, cy = axis == 0 ? fixed : (axis == 1 ? x : y);
                    int cz = axis == 2 ? fixed : y;
                    int side = RasterLightingVolume.SIDE;
                    if (cx < 0 || cy < 0 || cz < 0 || cx >= side || cy >= side || cz >= side) continue;
                    int slot = RasterLightingVolume.slot(cx >> 4, cy >> 4, cz >> 4);
                    if (atlas.entry(slot) == 0) continue;
                    int tag = volume.section(slot).voxel(RasterLightingVolume.index(cx & 15, cy & 15, cz & 15)) >>> 24;
                    clear &= tag == 0 || tag == 128 || (tag >= 164 && tag <= 167);
                }
            }
            int pixel = mask.texel((int)(u - u0), (int)(v - v0));
            int bit = direct ? ((j & 3) * 8 + (i & 3)) : 4;
            assertEquals(clear, ((pixel >>> bit) & 1) != 0);
        }
    }
}
