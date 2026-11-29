package dev.totem.lumen.render;

import org.junit.jupiter.api.Test;

import static dev.totem.lumen.render.RasterLightingVolume.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

class LumiaSkyClearanceTest {
    @Test void matchesBruteForceAcrossEdgesSectionsAndReplacement() {
        var sky = new LumiaSkyClearance();
        var sections = new Section[SLOTS];
        int[][] occupied = {{0, 0, 0, 255}, {0, 79, 95, 80}, {15, 25, 64, 163},
                {17, 32, 24, 1}, {63, 74, 12, 129}, {95, 95, 92, 96}, {95, 42, 92, 162}};
        int[][] voxels = new int[SLOTS][];
        for (int[] cell : occupied) {
            int x = cell[0], y = cell[1], z = cell[2];
            int slot = slot(x / 16, y / 16, z / 16);
            if (voxels[slot] == null) voxels[slot] = new int[4096];
            voxels[slot][index(x % 16, y % 16, z % 16)] = cell[3] << 24;
        }
        for (int i = 0; i < SLOTS; i++) if (voxels[i] != null) sections[i] = new Section(voxels[i]);
        sky.update(new RasterLightingVolume(-48, -32, 64, 1, sections));
        assertEquals(96, sky.maximumY());
        verify(sky, occupied);
        int[] empty = new int[4096];
        java.util.Arrays.fill(empty, 0x80abcdef);
        sections[slot(5, 5, 5)] = new Section(empty);
        sky.update(new RasterLightingVolume(-48, -32, 64, 2, sections));
        occupied[5][3] = 128;
        assertEquals(80, sky.maximumY());
        verify(sky, occupied);
        assertEquals(255, sky.minimumY(-1, 0));
        assertEquals(255, sky.minimumY(0, SIDE));
    }

    private static void verify(LumiaSkyClearance sky, int[][] cells) {
        for (int z = 0; z < SIDE; z++) for (int x = 0; x < SIDE; x++) {
            int expected = 0;
            for (var cell : cells) {
                if (cell[3] == 128) continue;
                int distance = Math.max(Math.abs(x - cell[0]), Math.abs(z - cell[2]));
                expected = Math.max(expected, cell[1] + 1 - Math.max(0, distance - 1) / 2);
            }
            assertEquals(expected, sky.minimumY(x, z));
        }
    }
}
