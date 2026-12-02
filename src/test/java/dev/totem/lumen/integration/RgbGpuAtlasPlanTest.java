package dev.totem.lumen.integration;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RgbGpuAtlasPlanTest {
    private static ClientGameplayLightField.GpuFieldSection section(int x, int y, int z, int light) {
        char[] values = new char[4096];
        values[4095] = (char) light;
        return new ClientGameplayLightField.GpuFieldSection(x, y, z, values);
    }

    @Test
    void changesOnlyUploadChangedSectionsAndRetainSlots() {
        var a = section(-1, 0, 1, 3);
        var b = section(2, -3, 4, 7);
        var first = RgbGpuAtlasPlan.build(List.of(a, b), Map.of());
        assertEquals(2, first.writes().size());
        assertTrue(first.indexChanged());
        var same = RgbGpuAtlasPlan.build(List.of(b, a), first.entries());
        assertTrue(same.writes().isEmpty());
        assertFalse(same.indexChanged());
        var changed = RgbGpuAtlasPlan.build(List.of(a, section(2, -3, 4, 8)), same.entries());
        assertEquals(1, changed.writes().size());
        assertFalse(changed.indexChanged());
        assertEquals(first.entries().get(new RgbGpuAtlasPlan.Key(2, -3, 4)).slot(), changed.writes().getFirst().slot());
    }

    @Test
    void removingSectionReusesSlotAndRebuildsIndex() {
        var a = section(-1, 0, 1, 3);
        var b = section(2, -3, 4, 7);
        var first = RgbGpuAtlasPlan.build(List.of(a, b), Map.of());
        int oldSlot = first.entries().get(new RgbGpuAtlasPlan.Key(-1, 0, 1)).slot();
        var changed = RgbGpuAtlasPlan.build(List.of(b, section(9, 8, 7, 11)), first.entries());
        assertTrue(changed.indexChanged());
        assertEquals(1, changed.writes().size());
        assertEquals(oldSlot, changed.entries().get(new RgbGpuAtlasPlan.Key(9, 8, 7)).slot());
        assertFalse(changed.entries().containsKey(new RgbGpuAtlasPlan.Key(-1, 0, 1)));
        var empty = RgbGpuAtlasPlan.build(List.of(), changed.entries());
        assertTrue(empty.entries().isEmpty());
        assertTrue(empty.indexChanged());
    }

    @Test
    void enforcesCapacityAndRejectsDuplicates() {
        var sections = new ArrayList<ClientGameplayLightField.GpuFieldSection>();
        for (int i = 0; i < RgbGpuLightAtlas.MAX_SECTIONS; i++) sections.add(section(i, 0, 0, i));
        assertEquals(RgbGpuLightAtlas.MAX_SECTIONS, RgbGpuAtlasPlan.build(sections, Map.of()).entries().size());
        sections.add(section(-1, 0, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> RgbGpuAtlasPlan.build(sections, Map.of()));
        assertThrows(IllegalArgumentException.class, () -> RgbGpuAtlasPlan.build(List.of(section(1, 2, 3, 1), section(1, 2, 3, 2)), Map.of()));
    }

    @Test
    void collisionChainSurvivesRemovalAndRebuild() {
        var first = RgbGpuAtlasPlan.build(List.of(section(0, 0, 0, 1), section(2048, 0, 0, 2)), Map.of());
        int[] words = RgbGpuAtlasPlan.indexWords(first.entries());
        assertNotEquals(0, words[3 * RgbGpuLightAtlas.HASH_SIZE]);
        assertNotEquals(0, words[3 * RgbGpuLightAtlas.HASH_SIZE + 1]);
        var remaining = RgbGpuAtlasPlan.build(List.of(section(2048, 0, 0, 2)), first.entries());
        int[] rebuilt = RgbGpuAtlasPlan.indexWords(remaining.entries());
        assertEquals(2048, rebuilt[0]);
        assertEquals(remaining.entries().get(new RgbGpuAtlasPlan.Key(2048, 0, 0)).slot() + 1,
                rebuilt[3 * RgbGpuLightAtlas.HASH_SIZE]);
        assertEquals(0, rebuilt[3 * RgbGpuLightAtlas.HASH_SIZE + 1]);
    }
}
