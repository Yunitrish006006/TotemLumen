package dev.totem.lumen.gameplay.light;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class PackedRgbLightTest {
    @Test
    void packsChromaAndIntensityIntoSixteenBits() {
        int packed = PackedRgbLight.packRgba(15, 6, 2, 15);
        assertEquals(15, PackedRgbLight.red(packed));
        assertEquals(6, PackedRgbLight.green(packed));
        assertEquals(2, PackedRgbLight.blue(packed));
        assertEquals(15, PackedRgbLight.maxChannel(packed));
        assertEquals(15, PackedRgbLight.alpha(packed));
        int dimmed = PackedRgbLight.packRgba(15, 6, 2, 7);
        assertEquals(7, PackedRgbLight.alpha(dimmed));
        assertEquals(7, PackedRgbLight.red(dimmed));
        assertEquals(3, PackedRgbLight.green(dimmed));
        assertEquals(1, PackedRgbLight.blue(dimmed));
    }

    @Test
    void packsNoLightWhenIntensityOrAllChannelsAreNonPositive() {
        assertEquals(0, PackedRgbLight.packRgba(15, 0, 5, 0));
        assertEquals(0, PackedRgbLight.packRgba(15, 0, 5, -1));
        assertEquals(0, PackedRgbLight.packRgba(0, -1, 0, 15));
    }

    @Test
    void clampsAndAttenuatesWithoutRemovingWeakerChannelsFirst() {
        int packed = PackedRgbLight.packRgba(20, -4, 5, 20);
        assertEquals(PackedRgbLight.packRgba(15, 0, 5, 15), packed);
        assertEquals(PackedRgbLight.packRgba(15, 0, 5, 12), PackedRgbLight.attenuate(packed, 3));
        assertEquals(PackedRgbLight.packRgba(15, 0, 5, 14), PackedRgbLight.attenuate(packed, 0));
    }

    @Test
    void warmTorchKeepsChromaWhenIntensityFalls() {
        int packed = PackedRgbLight.fromNormalized(new EmissionColor(1.0f, 0.64f, 0.34f), 14);
        assertEquals(14, PackedRgbLight.alpha(packed));
        assertEquals(14, PackedRgbLight.red(packed));
        assertEquals(9, PackedRgbLight.green(packed));
        assertEquals(5, PackedRgbLight.blue(packed));
        int originalRed = PackedRgbLight.hueRed(packed);
        int originalGreen = PackedRgbLight.hueGreen(packed);
        int originalBlue = PackedRgbLight.hueBlue(packed);
        while (PackedRgbLight.maxChannel(packed) > 1) {
            packed = PackedRgbLight.attenuate(packed, 1);
        }
        assertEquals(originalRed, PackedRgbLight.hueRed(packed));
        assertEquals(originalGreen, PackedRgbLight.hueGreen(packed));
        assertEquals(originalBlue, PackedRgbLight.hueBlue(packed));
        assertEquals(1, PackedRgbLight.red(packed));
        assertEquals(1, PackedRgbLight.green(packed));
        assertEquals(0, PackedRgbLight.attenuate(packed, 1));
    }

    @Test
    void combinesSourcesByComponentMaximum() {
        int warm = PackedRgbLight.packRgba(15, 5, 1, 12);
        int cool = PackedRgbLight.packRgba(3, 11, 15, 11);
        int combined = PackedRgbLight.componentMax(warm, cool);
        assertEquals(PackedRgbLight.packRgba(15, 10, 14, 12), combined);
        assertEquals(combined, PackedRgbLight.componentMax(combined, warm));
        assertEquals(combined, PackedRgbLight.componentMax(combined, cool));
    }

    @Test
    void comparesExactProductsAndRoundsOnlyWhenPackingTheMixedCell() {
        char first = PackedRgbLight.packRgba(13, 0, 2, 11);
        char second = PackedRgbLight.packRgba(8, 8, 0, 3);
        char expected = PackedRgbLight.packRgba(13, 2, 2, 11);
        assertEquals(expected, PackedRgbLight.componentMax(first, second));
        assertEquals(expected, PackedRgbLight.componentMax(second, first));
    }

    @Test
    void propagationRetainsStoredIntensityUntilLightsMeet() {
        char red = PackedRgbLight.packRgba(5, 0, 0, 12);
        char propagated = PackedRgbLight.attenuate(red, 1);
        assertEquals(PackedRgbLight.packRgba(5, 0, 0, 11), propagated);
        assertEquals(propagated, PackedRgbLight.componentMax(0, propagated));

        char blue = PackedRgbLight.packRgba(0, 0, 15, 7);
        char combined = PackedRgbLight.componentMax(propagated, blue);
        assertEquals(11, PackedRgbLight.alpha(combined));
        assertEquals(4, PackedRgbLight.red(combined));
        assertEquals(0, PackedRgbLight.green(combined));
        assertEquals(7, PackedRgbLight.blue(combined));
        assertEquals(combined, PackedRgbLight.componentMax(blue, propagated));
    }

    @Test
    void strongestIntensityCanComeFromTheDimmerColor() {
        char highIntensity = PackedRgbLight.packRgba(5, 0, 0, 12);
        char brightRed = PackedRgbLight.packRgba(15, 0, 0, 8);
        char combined = PackedRgbLight.componentMax(highIntensity, brightRed);
        assertEquals(12, PackedRgbLight.alpha(combined));
        assertEquals(8, PackedRgbLight.red(combined));
        assertEquals(combined, PackedRgbLight.componentMax(brightRed, highIntensity));
    }

    @Test
    void spectralSensitivityCanIgnorePartOfRedLight() {
        GameplayLightSensitivity nether = new GameplayLightSensitivity(
                0.35f, 1.0f, 1.0f,
                0.10f, 1.0f, 1.0f
        );
        int red = PackedRgbLight.packRgba(15, 1, 0, 12);
        assertEquals(4.2f, PackedRgbLight.effectiveBrightness(red, nether), 0.0001f);
        assertEquals(1.2f, nether.environmentBrightness(red), 0.0001f);
    }

    @Test
    void sectionTracksWhetherItCanBePruned() {
        ServerLightSection section = new ServerLightSection();
        assertTrue(section.isEmpty());
        assertTrue(section.set(1, 2, 3, PackedRgbLight.packRgba(10, 13, 15, 6)));
        assertFalse(section.isEmpty());
        assertEquals(PackedRgbLight.packRgba(10, 13, 15, 6), section.get(1, 2, 3));
        assertTrue(section.set(1, 2, 3, 0));
        assertTrue(section.isEmpty());
    }

    @Test
    void restoredSectionOwnsItsCellsAndCountsRemainingLight() {
        char[] snapshot = new char[ServerLightSection.VOXEL_COUNT];
        snapshot[ServerLightSection.index(1, 2, 3)] = 4;
        snapshot[ServerLightSection.index(4, 5, 6)] = 8;
        var section = new ServerLightSection(snapshot);
        snapshot[ServerLightSection.index(1, 2, 3)] = 0;
        assertEquals(4, section.get(1, 2, 3));
        section.set(1, 2, 3, 0);
        assertFalse(section.isEmpty());
        section.set(4, 5, 6, 0);
        assertTrue(section.isEmpty());
    }
}
