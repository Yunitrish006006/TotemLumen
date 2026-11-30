package dev.totem.lumen.render;

import org.junit.jupiter.api.Test;

import static dev.totem.lumen.render.RasterLightingVolume.*;
import static org.junit.jupiter.api.Assertions.*;

class LumiaProbePlanesTest {
    private static RasterLightingVolume view(boolean porch) {
        var sections = new Section[SLOTS];
        // Two alternating farmland rows and two dirt rows share a section boundary.
        for (int sz = 0; sz < SECTIONS; sz++) for (int sx = 0; sx < SECTIONS; sx++) {
            var ground = new int[4096];
            var canopy = new int[4096];
            for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                ground[index(x, 15, z)] = (z % 4 < 2 ? 18 : 195) << 24;
                if (porch) canopy[index(x, 7, z)] = 0xff000000;
            }
            sections[slot(sx, 0, sz)] = new Section(ground);
            sections[slot(sx, 1, sz)] = new Section(canopy);
        }
        return new RasterLightingVolume(-80, -16, -32, 1, sections);
    }

    @Test void fractionalWaterPlaneTracksMeshChangesWithoutMovingTheCamera() {
        var planes = new LumiaProbePlanes();
        var farm = view(false);
        float water = 17f + .8878889f;
        assertTrue(planes.update(farm, 38, 19, 43, 1, 0, 0, water, 16));
        assertContains(planes, water);
        assertContains(planes, 17f);
        assertFalse(planes.update(farm, 38, 19, 43, 1, 0, 0, water, 16));
        assertTrue(planes.update(farm, 38, 19, 43, 1, 0, 0, 0f, 0));
        for (float plane : planes.planes) assertNotEquals(water, plane);
        assertFalse(planes.update(farm, 38, 19, 43, 1, 0, 0, 17f, 16));
    }

    @Test void tinyPoolUsesOnlySpareCapacityWhenAllFourGroundPlanesArePopular() {
        var sections = new Section[SLOTS];
        for (int sx = 0; sx < SECTIONS; sx++) for (int sz = 0; sz < SECTIONS; sz++) {
            int[] blocks = new int[4096];
            for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++)
                blocks[index(x, 5 + x / 4, z)] = 0xff000000;
            sections[slot(sx, 0, sz)] = new Section(blocks);
        }
        var volume = new RasterLightingVolume(0, 0, 0, 1, sections);
        var planes = new LumiaProbePlanes();
        float water = 9.887889f;
        planes.update(volume, 48, 24, 48, 0, -1, 0);
        float[] land = planes.planes.clone();
        for (float plane : land) assertNotEquals(0f, plane);
        assertFalse(planes.update(volume, 48, 24, 48, 0, -1, 0, water, 1));
        assertArrayEquals(land, planes.planes);
        assertTrue(planes.update(volume, 48, 24, 48, 0, -1, 0, water, 1024));
        assertContains(planes, water);
    }

    @Test void retainsRaisedAndLoweredFarmRowsAndOverheadPorch() {
        var planes = new LumiaProbePlanes();
        var farm = view(false);
        assertTrue(planes.update(farm, 38, 19, 43, 1, 0, 0));
        assertContains(planes, 17f);
        assertContains(planes, 16.9375f);
        assertFalse(planes.update(farm, 38.02, 19.02, 43.02, 1, 0, 0));
        assertTrue(planes.update(view(true), 38.02, 19.02, 43.02, 1, 0, 0));
        assertContains(planes, -24f);
        assertContains(planes, 17f);
        assertContains(planes, 16.9375f);
    }

    @Test void movingBetweenEyeHeightsReusesOnlyMatchingColumnSurfaces() {
        var planes = new LumiaProbePlanes();
        var porch = view(true);
        planes.update(porch, 38, 19, 43, 0, 1, 0);
        assertEquals(-24f, planes.planes[0]);
        planes.update(porch, 42, 25, 43, 0, -1, 0);
        assertEquals(25f, planes.planes[0]);
        planes.update(porch, 38, 19, 43, 0, 1, 0);
        assertEquals(-24f, planes.planes[0]);
        planes.update(null, 38, 19, 43, 0, 1, 0);
        planes.update(view(false), 38, 19, 43, 0, 1, 0);
        assertArrayEquals(new float[4], planes.planes);
    }

    @Test void downwardAndUpwardViewsClampAtTheAtlasEdgesAndClearOnUnload() {
        var planes = new LumiaProbePlanes();
        var porch = view(true);
        assertTrue(planes.update(porch, -1, 19, 97, 0, -1, 0));
        assertContains(planes, 17f);
        assertContains(planes, 16.9375f);
        for (int i = 0; i < LumiaProbePlanes.SLOTS; i++) {
            if (planes.planes[i] == 0) continue;
            assertTrue(planes.planes[i] > 0);
            assertEquals(0, planes.baseX[i]);
            assertEquals(64, planes.baseZ[i]);
        }
        assertTrue(planes.update(porch, 92, 19, 2, 0, 1, 0));
        assertEquals(-24f, planes.planes[0]);
        assertEquals(64, planes.baseX[0]);
        assertEquals(0, planes.baseZ[0]);
        assertEquals(0, planes.planes[1]);
        assertTrue(planes.update(null, 0, 0, 0, 0, 0, 1));
        assertArrayEquals(new float[4], planes.planes);
        assertFalse(planes.update(null, 0, 0, 0, 0, 0, 1));
    }

    @Test void occludedSectionBoundaryAndHalfSlabsUseActualSurfaceHeight() {
        var sections = new Section[SLOTS];
        var solid = new int[4096];
        java.util.Arrays.fill(solid, 0xff000000);
        var slabs = new int[4096];
        var shapes = new short[4096];
        for (int i = 0; i < 256; i++) {
            slabs[i] = LUMIA_SHAPED_TAG << 24;
            shapes[i] = 57;
        }
        sections[slot(0, 0, 0)] = new Section(solid);
        sections[slot(0, 1, 0)] = new Section(slabs, false, shapes);
        var planes = new LumiaProbePlanes();
        planes.update(new RasterLightingVolume(0, 0, 0, 1, sections), 8, 20, 8, 0, -1, 0);
        assertArrayEquals(new float[]{17.5f, 0, 0, 0}, planes.planes);
    }

    @Test void selectsNearSideOfWallAndUsesItsTangentCoordinates() {
        var sections = new Section[SLOTS];
        for (int sy = 0; sy < SECTIONS; sy++) for (int sx = 0; sx < SECTIONS; sx++) {
            int[] wall = new int[4096];
            for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) wall[index(x,y,4)] = 0xff000000;
            sections[slot(sx, sy, 2)] = new Section(wall);
        }
        var volume = new RasterLightingVolume(0,0,0,1,sections);
        var planes = new LumiaProbePlanes();
        planes.update(volume, 42,34,31, 0,0,1);
        assertContains(planes, -(256 + 36 + 1));
        planes.update(volume, 42,34,41, 0,0,-1);
        assertContains(planes, 256 + 37 + 1);
    }

    private static void assertContains(LumiaProbePlanes planes, float key) {
        for (float plane : planes.planes) if (plane == key) return;
        fail("Missing plane " + key + " in " + java.util.Arrays.toString(planes.planes));
    }
}
