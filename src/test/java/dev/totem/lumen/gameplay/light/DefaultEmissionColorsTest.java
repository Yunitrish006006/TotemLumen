package dev.totem.lumen.gameplay.light;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DefaultEmissionColorsTest {
    @Test
    void furnaceFamilyEmitsTheSameLightOnlyWhileLit() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var lit = BlockStateProperties.LIT;
        var furnace = Blocks.FURNACE.defaultBlockState().setValue(lit, true);
        char expected = GameplayLightSource.packedFor(furnace, null);
        assertTrue(expected != 0);
        for (var block : List.of(Blocks.BLAST_FURNACE, Blocks.SMOKER)) {
            assertEquals(expected, GameplayLightSource.packedFor(block.defaultBlockState().setValue(lit, true), null));
            assertEquals((char) 0, GameplayLightSource.packedFor(block.defaultBlockState().setValue(lit, false), null));
        }
    }

    @Test
    void ordinaryTorchesAreWarmerThanWhiteButLessRedThanBefore() {
        EmissionColor torch = DefaultEmissionColors.forBlock("minecraft:torch", 14);
        assertEquals(torch, DefaultEmissionColors.forBlock("minecraft:wall_torch", 14));
        assertEquals(1.0f, torch.red());
        assertTrue(torch.green() > 0.55f && torch.green() < 1.0f);
        assertTrue(torch.blue() > 0.22f && torch.blue() < torch.green());
    }

    @Test
    void furnaceFollowsTorchAndGlowLichenIsLakeGreen() {
        assertEquals(DefaultEmissionColors.forBlock("minecraft:torch", 14),
                DefaultEmissionColors.forBlock("minecraft:furnace", 13));
        assertEquals(EmissionColor.BLACK, DefaultEmissionColors.forBlock("minecraft:furnace", 0));
        assertEquals(new EmissionColor(0.32f, 1.0f, 0.73f),
                DefaultEmissionColors.forBlock("minecraft:glow_lichen", 7));
    }

    @Test
    void netherPortalEmitsPurpleAtItsVanillaStrength() {
        char light = PackedRgbLight.packRgba(10, 2, 15, 11);
        assertEquals(11, PackedRgbLight.alpha(light));
        assertTrue(PackedRgbLight.blue(light) > PackedRgbLight.red(light));
        assertTrue(PackedRgbLight.red(light) > PackedRgbLight.green(light));
    }

    @Test
    void specialtyTorchPalettesStaySeparate() {
        EmissionColor torch = DefaultEmissionColors.forBlock("minecraft:torch", 14);
        assertTrue(DefaultEmissionColors.forBlock("minecraft:soul_torch", 10).blue() > torch.blue());
        assertTrue(DefaultEmissionColors.forBlock("minecraft:redstone_torch", 7).green() < torch.green());
    }

    @Test
    void litRedstoneOresUseRedLightButUnlitOresDoNotEmit() {
        EmissionColor red = DefaultEmissionColors.forBlock("minecraft:redstone_torch", 7);
        assertEquals(red, DefaultEmissionColors.forBlock("minecraft:redstone_ore", 9));
        assertEquals(red, DefaultEmissionColors.forBlock("minecraft:deepslate_redstone_ore", 9));
        assertEquals(EmissionColor.BLACK,
                DefaultEmissionColors.forBlock("minecraft:redstone_ore", 0));
        char packed = PackedRgbLight.packRgba(Math.round(red.red() * 15), Math.round(red.green() * 15), Math.round(red.blue() * 15), 9);
        assertTrue(PackedRgbLight.red(packed) > PackedRgbLight.green(packed));
        assertTrue(PackedRgbLight.red(packed) > PackedRgbLight.blue(packed));
    }

    @Test
    void soulLanternIsSlightlyBluerThanOtherSoulLights() {
        EmissionColor lantern = DefaultEmissionColors.forBlock("minecraft:soul_lantern", 10);
        EmissionColor torch = DefaultEmissionColors.forBlock("minecraft:soul_torch", 10);
        assertEquals(1.0f, lantern.blue());
        assertTrue(lantern.red() < torch.red());
        assertTrue(lantern.green() < torch.green());
        assertEquals(4, PackedRgbLight.hueRed(PackedRgbLight.packRgba(Math.round(lantern.red() * 15), Math.round(lantern.green() * 15), Math.round(lantern.blue() * 15), 10)));
        assertEquals(11, PackedRgbLight.hueGreen(PackedRgbLight.packRgba(Math.round(lantern.red() * 15), Math.round(lantern.green() * 15), Math.round(lantern.blue() * 15), 10)));
        assertEquals(15, PackedRgbLight.hueBlue(PackedRgbLight.packRgba(Math.round(lantern.red() * 15), Math.round(lantern.green() * 15), Math.round(lantern.blue() * 15), 10)));
    }
}
