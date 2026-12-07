package dev.totem.lumen.gameplay.light;

import net.minecraft.SharedConstants;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;

class RgbLightAttenuationTest {
    @Test
    void movingPanelsInvalidateTheFieldAndBlockOnlyTheOccupiedFace() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var closed = Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, Direction.EAST);
        var open = closed.setValue(DoorBlock.OPEN, true);
        int light = PackedRgbLight.packRgba(15, 8, 2, 14);
        assertEquals(closed.getLightDampening(), open.getLightDampening());
        assertTrue(RgbLightAttenuation.propagationChanged(closed, open));
        assertTrue(RgbLightAttenuation.propagationChanged(open, closed));
        assertFalse(RgbLightAttenuation.propagationChanged(closed, closed.setValue(DoorBlock.POWERED, true)));
        assertEquals(0, RgbLightAttenuation.enter(light, closed, Direction.EAST, 1));
        assertEquals(RgbLightAttenuation.attenuate(light, open),
                RgbLightAttenuation.enter(light, open, Direction.EAST, 1));
        var hatch = Blocks.IRON_TRAPDOOR.defaultBlockState();
        assertTrue(RgbLightAttenuation.propagationChanged(hatch, hatch.setValue(TrapDoorBlock.OPEN, true)));
    }

    @Test
    void clientAndServerUseTheSameRadialDistanceScale() {
        assertEquals(18, RgbLightAttenuation.ROUND_STEPS.size());
        assertEquals(1.20f, RgbLightAttenuation.radialDistance(0, 0, 0, 1, 0, 0), 0.0001f);
        assertEquals(1.20f * (float) Math.sqrt(2.0),
                RgbLightAttenuation.radialDistance(0, 0, 0, 1, 1, 0), 0.0001f);
    }

    @Test
    void radialLossMatchesTheSharedFiveLevelCadence() {
        assertEquals(1, RgbLightAttenuation.roundedAttenuationLoss(14, 0.0f, 1.20f));
        assertEquals(2, RgbLightAttenuation.roundedAttenuationLoss(13, 0.0f, 1.20f));
        assertEquals(2, RgbLightAttenuation.roundedAttenuationLoss(13, 1.20f, 2.40f));
    }

    @Test
    void testPackDoublesLossWithoutChangingSourceHue() {
        int source = PackedRgbLight.packRgba(15, 8, 2, 15);
        int normal = RgbLightAttenuation.attenuateRounded(source, 0.0f, 1.2f);
        int doubled = RgbLightAttenuation.attenuateRounded(source, 0.0f, 1.2f, 2.0f);
        assertEquals(14, PackedRgbLight.alpha(normal));
        assertEquals(13, PackedRgbLight.alpha(doubled));
        assertEquals(PackedRgbLight.hueRed(source), PackedRgbLight.hueRed(doubled));
    }

}
