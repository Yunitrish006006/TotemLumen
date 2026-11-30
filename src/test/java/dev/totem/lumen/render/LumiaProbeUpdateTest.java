package dev.totem.lumen.render;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LumiaProbeUpdateTest {
    private static final int WIDTH = 260, HEIGHT = 520;

    @Test void shiftsAndPermutationsMatchFullRecomputationAtEveryReadableTexel() {
        var old = new LumiaProbePlanes();
        place(old, 0, 17, 32, 32);
        place(old, 1, -293, 16, 28);
        var snapshot = new LumiaProbeUpdate.Published();
        snapshot.record(old);
        for (int dx : new int[]{-32, -8, 0, 4, 32}) for (int dz : new int[]{-32, 0, 4, 20, 32}) {
            var next = new LumiaProbePlanes();
            place(next, 0, -293, 16, 28); // Reordered wall.
            place(next, 1, 17, 32 + dx, 32 + dz);
            place(next, 3, 23, 0, 0); // New plane.
            verify(old, snapshot, next);
        }
        var next = new LumiaProbePlanes();
        place(next, 0, 17, 32, 32);
        place(next, 1, -293, 64, 64); // Disjoint footprints: full redraw in place.
        assertFalse(verify(old, snapshot, next).swapAtlas);
        place(next, 1, 0, 0, 0); // Disabled slot needs no redraw.
        assertTrue(verify(old, snapshot, next).redraws.isEmpty());
    }

    @Test void fourBlockShiftOnlyRedrawsOneAmbientAndSixteenDirectColumns() {
        var planes = new LumiaProbePlanes();
        place(planes, 0, 17, 32, 32);
        var snapshot = new LumiaProbeUpdate.Published();
        snapshot.record(planes);
        place(planes, 0, 17, 36, 32);
        var update = new LumiaProbeUpdate(snapshot, planes);
        assertTrue(update.swapAtlas);
        assertEquals(129 * 16 + 9, update.redraws.stream().mapToInt(r -> r.width() * r.height()).sum());
    }

    private static LumiaProbeUpdate verify(LumiaProbePlanes old, LumiaProbeUpdate.Published snapshot, LumiaProbePlanes next) {
        int[] source = reference(old), expected = reference(next);
        var update = new LumiaProbeUpdate(snapshot, next);
        int[] actual = update.swapAtlas ? new int[source.length] : source.clone();
        for (var copy : update.copies) {
            var r = copy.destination();
            for (int row = 0; row < r.height(); row++) {
                System.arraycopy(source, (copy.sourceY() + row) * WIDTH + copy.sourceX(),
                        actual, (r.y() + row) * WIDTH + r.x(), r.width());
            }
        }
        for (var r : update.redraws) for (int row = 0; row < r.height(); row++) {
            int offset = (r.y() + row) * WIDTH + r.x();
            System.arraycopy(expected, offset, actual, offset, r.width());
        }
        for (int i = 0; i < actual.length; i++) {
            if (expected[i] != 0) assertEquals(expected[i], actual[i]);
        }
        return update;
    }

    private static int[] reference(LumiaProbePlanes planes) {
        int[] atlas = new int[WIDTH * HEIGHT];
        for (int slot = 0; slot < LumiaProbePlanes.SLOTS; slot++) {
            int key = (int) planes.planes[slot];
            if (key == 0) continue;
            for (int grid = 0; grid < 2; grid++) {
                int side = grid == 0 ? 129 : 9;
                int baseX = grid == 0 ? planes.baseX[slot] * 4 : planes.baseX[slot] / 4;
                int baseZ = grid == 0 ? planes.baseZ[slot] * 4 : planes.baseZ[slot] / 4;
                for (int z = 0; z < side; z++) for (int x = 0; x < side; x++) {
                    int index = (slot * 130 + z) * WIDTH + grid * 130 + x;
                    atlas[index] = (key << 20) | (grid << 19) | ((baseZ + z) << 9) | (baseX + x);
                }
            }
        }
        return atlas;
    }

    private static void place(LumiaProbePlanes planes, int slot, int key, int x, int z) {
        planes.planes[slot] = key;
        planes.baseX[slot] = x;
        planes.baseZ[slot] = z;
    }
}
