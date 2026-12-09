package dev.totem.lumen.profile.rgb;

import dev.totem.lumen.integration.*;

import dev.totem.lumen.gameplay.light.PackedRgbLight;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

/** Checks the reported noon-versus-torch regression without starting a client. */
public final class RgbDaylightBalanceVerifier {
    private RgbDaylightBalanceVerifier() {
    }

    public static void main(String[] args) {
        RgbBlockTransmissionVerifier.verify();
        verifyTerrainSampling();
        verifyClosedPanelSides();
        verifySmoothedSkyVertices();
        verifyVanillaDaylight();
        verifyTorchLift();
        verifyAmbientFloor();
        float peak = RgbSurfaceLightMath.illumination(0.2f, 1, 0, 0, 1);
        float nearPeak = RgbSurfaceLightMath.illumination(0.2f, 14f / 15, 0, 0, 1);
        if (!(peak < 1 && peak > nearPeak && nearPeak > 0.75f))
            throw new AssertionError("Bright artificial lights lost highlight detail");
        int torch = PackedRgbLight.packRgba(15, 10, 5, 14);
        float[] channels = {
                PackedRgbLight.red(torch) / 15.0f,
                PackedRgbLight.green(torch) / 15.0f,
                PackedRgbLight.blue(torch) / 15.0f
        };
        for (float channel : channels) {
            float noonSky = RgbSurfaceLightMath.illumination(0.04f, 0.0f, 1.0f, 1.0f, 2.0f);
            float noonWithTorch = RgbSurfaceLightMath.illumination(0.04f, channel, 1.0f, 1.0f, 2.0f);
            if (noonSky != noonWithTorch) {
                throw new AssertionError("A torch brightened a level-15 noon surface");
            }
            float nightTorch = RgbSurfaceLightMath.illumination(0.04f, channel, 0.0f, 0.0f, 2.0f);
            if (nightTorch <= 0.04f) {
                throw new AssertionError("Night torch light was lost");
            }
            float moonlitTorch = RgbSurfaceLightMath.illumination(0.04f, channel, 0.2f, 0.0f, 2.0f);
            float expectedMoonlit = Math.max(0.24f, nightTorch);
            if (Math.abs(moonlitTorch - expectedMoonlit) > 0.0001f) {
                throw new AssertionError("Moonlight reduced the nighttime block-light gain");
            }
            float partialSky = RgbSurfaceLightMath.illumination(0.04f, channel, 0.5f, 0.5f, 2.0f);
            float expected = Math.max(0.54f, RgbSurfaceLightMath.illumination(0.04f, channel, 0.0f, 0.0f, 1.0f));
            if (Math.abs(partialSky - expected) > 0.0001f) {
                throw new AssertionError("Partial daylight did not taper the block-light boost");
            }
            float rainyNoonSky = RgbSurfaceLightMath.illumination(0.04f, 0.0f, 0.8f, 0.8f, 2.0f);
            float rainyNoonWithTorch = RgbSurfaceLightMath.illumination(0.04f, channel, 0.8f, 0.8f, 2.0f);
            if (rainyNoonSky != rainyNoonWithTorch) {
                throw new AssertionError("A torch brightened a sky-lit rainy noon surface");
            }
        }
    }

    private static void verifyAmbientFloor() {
        var white = new org.joml.Vector3f(1);
        var daylight = new DaylightMap(1, 1, white, white, 1);
        var tinted = new VanillaRgbLighting.SkyPalette(1, 1, 1, 1, 0.3f, 0xf50, 1, 1.16f, daylight);
        float[] expected = {0.3f, 0.1f, 0};
        for (int channel = 0; channel < 3; channel++) {
            if (Math.abs(tinted.illumination(channel, 0, 0, 1) - expected[channel]) > 0.00001f)
                throw new AssertionError("Ambient tint must retain each dimension color channel");
        }
        for (float floor : new float[]{0, 0.04f, 0.08f, 0.12f, 1}) {
            var palette = new VanillaRgbLighting.SkyPalette(1, 1, 1, 1, floor, 0xfff, 1, 1.16f, daylight);
            if (palette.illumination(0, 0, 0, 1) != floor)
                throw new AssertionError("Unlit surface ignored the dimension's ambient floor");
            if (floor == 0 && palette.illumination(0, 0, 0.1f, 1) <= 0)
                throw new AssertionError("Zero ambient suppressed a torch");
        }
    }

    private static void verifyTerrainSampling() {
        String dimension = "minecraft:overworld";
        var pos = new net.minecraft.core.BlockPos(0, 64, 0);
        var east = net.minecraft.core.Direction.EAST;
        ClientGameplayLightField.setActiveDimension(dimension);
        try {
            // Only the cell outside the east face contains light.
            ClientGameplayLightField.setLocalPacked(dimension, 1, 64, 0, PackedRgbLight.packRgba(15, 0, 0, 15));
            ClientGameplayLightField.finishLocalBatch(true);
            var light = ClientGameplayLightField.localSampler();
            float[] sample = new float[3];
            VanillaRgbLighting.sampleFace(light, pos, east, 0, sample);
            if (sample[0] != 1 || sample[1] != 0 || sample[2] != 0)
                throw new AssertionError("Flat sampling lost the adjacent red light");
            VanillaRgbLighting.sampleRgbAt(1, 64, 0, light, sample);
            if (sample[0] != 0.125f || sample[1] != 0 || sample[2] != 0)
                throw new AssertionError("A vertex at the corner must blend eight cells");
        } finally {
            ClientGameplayLightField.clear();
        }
    }

    private static void verifyClosedPanelSides() {
        String dimension = "minecraft:overworld";
        float[] sample = new float[3];
        for (Direction panel : Direction.values()) {
            // Check both sides of section boundaries, and the upper/lower door seam.
            for (BlockPos pos : new BlockPos[]{new BlockPos(-16, 79, -16), new BlockPos(16, 80, 16)}) {
                ClientGameplayLightField.setActiveDimension(dimension);
                try {
                    var outside = pos.relative(panel);
                    var inside = pos.relative(panel.getOpposite());
                    ClientGameplayLightField.setLocalPacked(dimension, outside.getX(), outside.getY(),
                            outside.getZ(), PackedRgbLight.packRgba(15, 0, 0, 15));
                    ClientGameplayLightField.finishLocalBatch(true);
                    var light = ClientGameplayLightField.localSampler();
                    double x = pos.getX() + .5 + .3125 * panel.getStepX();
                    double y = pos.getY() + .5 + .3125 * panel.getStepY();
                    double z = pos.getZ() + .5 + .3125 * panel.getStepZ();
                    var inner = VanillaRgbLighting.PanelSide.forFace(panel, panel.getOpposite(), pos, true);
                    var outer = VanillaRgbLighting.PanelSide.forFace(panel, panel, pos, true);
                    VanillaRgbLighting.sampleTerrainVertex(x, y, z, inner, light, sample);
                    if (sample[0] != 0) throw new AssertionError("Outside light crossed inner panel face " + panel);
                    VanillaRgbLighting.sampleTerrainVertex(x, y, z, outer, light, sample);
                    if (sample[0] != 1) throw new AssertionError("Outside face lost incident light " + panel);
                    var frame = VanillaRgbLighting.PanelSide.forFace(panel,
                            panel.getAxis() == Direction.Axis.Y ? Direction.EAST : Direction.UP, pos, false);
                    VanillaRgbLighting.sampleTerrainVertex(x, y, z, frame, light, sample);
                    if (sample[0] != 0) throw new AssertionError("Outside light crossed panel onto frame " + panel);

                    ClientGameplayLightField.setLocalPacked(dimension, inside.getX(), inside.getY(),
                            inside.getZ(), PackedRgbLight.packRgba(0, 15, 0, 15));
                    ClientGameplayLightField.finishLocalBatch(true);
                    VanillaRgbLighting.sampleTerrainVertex(x, y, z, inner, light, sample);
                    if (sample[0] != 0 || sample[1] != 1)
                        throw new AssertionError("Opaque panel lost room-side illumination " + panel);
                    VanillaRgbLighting.sampleTerrainVertex(x, y, z, outer, light, sample);
                    if (sample[0] != 1 || sample[1] != 0)
                        throw new AssertionError("Room light crossed exterior panel face " + panel);
                } finally {
                    ClientGameplayLightField.clear();
                }
            }
        }
    }

    private static void verifyTorchLift() {
        float red = 14f / 15, green = 9f / 15, blue = 5f / 15;
        float lifted = RgbSurfaceLightMath.torchGreen(red, green, blue);
        if (Math.abs(lifted - green * 1.08f) > 0.00001f
                || RgbSurfaceLightMath.torchGreen(red, green, 1f) < lifted)
            throw new AssertionError("Warm torch lift must survive overlapping light");
        if (RgbSurfaceLightMath.torchGreen(0, 0, 0) != 0
                || RgbSurfaceLightMath.torchGreen(1, 1, 1) != 1
                || RgbSurfaceLightMath.torchGreen(0.28f, 0.78f, 1) != 0.78f
                || RgbSurfaceLightMath.torchGreen(1, 0.18f, 0.06f) != 0.18f)
            throw new AssertionError("Unexpected shift outside the torch palette");
    }

    private static void verifyVanillaDaylight() {
        var white = new org.joml.Vector3f(1);
        var dark = new org.joml.Vector3f(0);
        var map = new DaylightMap(1, 1, white, dark, 0);
        // Vanilla lightmap.fsh: sky level 10/15 becomes (2/3)/(4-2) = 1/3.
        if (Math.abs(map.at(0, 10) - 1f / 3) > 0.0001f || map.at(2, 15) != 1f
                || map.at(0, 9.5f) != (map.at(0, 9) + map.at(0, 10)) * 0.5f)
            throw new AssertionError("Smoothed skylight differs from the vanilla lightmap");
        var rain = new DaylightMap(1, 0.6f, white, dark, 0);
        var bright = new DaylightMap(1, 0.6f, white, dark, 1);
        if (rain.at(1, 15) >= map.at(1, 15) || bright.at(1, 10) <= rain.at(1, 10)
                || rain.refreshKey == bright.refreshKey)
            throw new AssertionError("Skylight ignored weather or the brightness setting");
        for (long tick : new long[]{1000, 6000, 11000})
            if (DaylightMap.dayWeight(tick) != 1)
                throw new AssertionError("Daytime plateau was darkened at tick " + tick);
        if (DaylightMap.dayWeight(18000) != 0 || DaylightMap.dayWeight(12000) <= 0
                || DaylightMap.dayWeight(12000) >= 1)
            throw new AssertionError("Skylight must fade into the existing night palette");
    }

    private static void verifySmoothedSkyVertices() {
        int shaded = LightCoordsUtil.smoothPack(0, 0);
        int halfSky = LightCoordsUtil.smoothPack(0, 120);
        int fullSky = LightCoordsUtil.pack(0, 15);
        float shadedLevel = RgbSkyLightMath.vertexSkyLevel(shaded, 15, false);
        float halfLevel = RgbSkyLightMath.vertexSkyLevel(halfSky, 15, false);
        float fullLevel = RgbSkyLightMath.vertexSkyLevel(fullSky, 0, false);
        if (shadedLevel != 0.0f || halfLevel != 7.5f || fullLevel != 15.0f) {
            throw new AssertionError("RGB sky must retain Minecraft's per-vertex smooth light values");
        }
        if (RgbSkyLightMath.vertexSkyLevel(LightCoordsUtil.FULL_BRIGHT, 0, true) != 0.0f) {
            throw new AssertionError("An emissive quad must not create sky light in a cave");
        }
        float shadedBrightness = RgbSurfaceLightMath.illumination(0.04f, 0.0f, shadedLevel / 15.0f, 1.0f, 2.0f);
        float halfBrightness = RgbSurfaceLightMath.illumination(0.04f, 0.0f, halfLevel / 15.0f, 1.0f, 2.0f);
        float fullBrightness = RgbSurfaceLightMath.illumination(0.04f, 0.0f, fullLevel / 15.0f, 1.0f, 2.0f);
        if (!(shadedBrightness < halfBrightness && halfBrightness < fullBrightness)) {
            throw new AssertionError("Sky-lit terrain vertices lost their smooth brightness gradient");
        }
    }
}
