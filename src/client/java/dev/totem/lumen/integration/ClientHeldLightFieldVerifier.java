package dev.totem.lumen.integration;

import dev.totem.lumen.profile.rgb.VanillaRgbLighting;

import dev.totem.lumen.gameplay.light.PackedRgbLight;
import dev.totem.lumen.gameplay.light.RgbLightAttenuation;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;

import java.util.List;

/** Exercise the real terrain sampler with a deterministic enclosed corridor crossing x=0. */
final class ClientHeldLightFieldVerifier {
    static void verify() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        var air = Blocks.AIR.defaultBlockState();
        var wall = Blocks.STONE.defaultBlockState();
        verifyScalarTransmission();
        String dimension = "lumen:held_light_test";
        var previous = ClientHeldLightField.visible;
        ClientGameplayLightField.setActiveDimension(dimension);
        char red = PackedRgbLight.packRgba(15, 0, 0, 14);
        char blue = PackedRgbLight.packRgba(0, 0, 15, 11);
        var redSeed = new ClientHeldLightField.Seed(new BlockPos(-2, 64, 0), red);
        var blueSeed = new ClientHeldLightField.Seed(new BlockPos(-2, 64, 0), blue);
        ClientHeldLightField.StateLookup corridor = (x, y, z) -> y == 64 && z == 0 && x != 2 ? air : wall;
        try {
            var door = Blocks.OAK_DOOR.defaultBlockState()
                    .setValue(DoorBlock.FACING, Direction.EAST);
            for (boolean open : new boolean[]{false, true, false}) {
                var panel = door.setValue(DoorBlock.OPEN, open);
                ClientHeldLightField.StateLookup doorway = (x, y, z) ->
                        x == 0 && y == 64 && z == 0 ? panel : corridor.at(x, y, z);
                for (int sourceX : new int[]{-1, 1}) {
                    var seed = new ClientHeldLightField.Seed(new BlockPos(sourceX, 64, 0), red);
                    var flood = new ClientHeldLightField.Flood(List.of(seed));
                    while (!flood.advance(doorway, 1f, 2, Long.MAX_VALUE)) { /* sliced flood */ }
                    ClientHeldLightField.visible = new ClientHeldLightField.Snapshot(dimension, flood.sections);
                    int result = ClientGameplayLightField.localSampler().packedAtCurrentDimension(-sourceX, 64, 0);
                    if ((result != 0) != open) throw new AssertionError("Held RGB crossed the wrong door face");
                }
            }
            for (var seeds : List.of(List.of(redSeed), List.of(redSeed, redSeed),
                    List.of(redSeed, blueSeed), List.of(blueSeed, redSeed))) {
                var job = new ClientHeldLightField.Flood(seeds);
                while (!job.advance(corridor, 1.0f, 2, Long.MAX_VALUE)) { /* exercise sliced propagation */ }
                ClientHeldLightField.visible = new ClientHeldLightField.Snapshot(dimension, job.sections);
                char placedRed = red;
                char placedBlue = seeds.contains(blueSeed) ? blue : 0;
                for (int x = -2; x <= 4; x++) {
                    int expected = PackedRgbLight.componentMax(placedRed, placedBlue);
                    int actual = ClientGameplayLightField.localSampler().packedAtCurrentDimension(x, 64, 0);
                    if (actual != expected) throw new AssertionError("Held/placed mismatch at x=" + x);
                    if (ClientGameplayLightField.serverPackedAt(dimension, x, 64, 0) != 0)
                        throw new AssertionError("Held light leaked into the authoritative field");
                    placedRed = RgbLightAttenuation.attenuate(placedRed, corridor.at(x + 1, 64, 0));
                    placedBlue = RgbLightAttenuation.attenuate(placedBlue, corridor.at(x + 1, 64, 0));
                }
            }
            var movingField = ClientHeldLightField.visible;
            int heldTint = VanillaRgbLighting.modelTint(-1.5, 64.5, 0.5, 0, 0);
            int blockedTint = VanillaRgbLighting.modelTint(2.5, 64.5, 0.5, 0, 0);
            if (net.minecraft.util.ARGB.red(heldTint) <= net.minecraft.util.ARGB.red(blockedTint)
                    || net.minecraft.util.ARGB.blue(heldTint) <= net.minecraft.util.ARGB.blue(blockedTint)
                    || net.minecraft.util.ARGB.green(heldTint) != net.minecraft.util.ARGB.green(blockedTint))
                throw new AssertionError("Entity RGB sample lost mixed color or wall occlusion");
            ClientHeldLightField.visible = previous;
            ClientGameplayLightField.setLocalPacked(dimension, -2, 64, 0, PackedRgbLight.componentMax(red, blue));
            ClientGameplayLightField.finishLocalBatch(true);
            if (VanillaRgbLighting.modelTint(-1.5, 64.5, 0.5, 0, 0) != heldTint)
                throw new AssertionError("Placed and held model tints differ at the same probe");
            ClientHeldLightField.visible = movingField;
            ClientGameplayLightField.setLocalPacked(dimension, -2, 64, 0, red);
            ClientGameplayLightField.finishLocalBatch(true);
            if (ClientGameplayLightField.localSampler().packedAtCurrentDimension(-2, 64, 0)
                    != PackedRgbLight.componentMax(red, blue))
                throw new AssertionError("Held and placed light must merge before terrain shading");
            ClientHeldLightField.visible = previous;
            if (ClientGameplayLightField.localSampler().packedAtCurrentDimension(-2, 64, 0) != red)
                throw new AssertionError("Unequip must reveal the remaining placed light");
            System.out.println("Held/placed terrain parity PASS: single, duplicate, mixed order, wall, boundary, removal, server isolation");
        } finally {
            ClientHeldLightField.visible = previous;
            ClientGameplayLightField.clear();
        }
    }

    private static void verifyScalarTransmission() {
        var panel = Blocks.OAK_DOOR.defaultBlockState();
        char source = PackedRgbLight.packRgba(15, 4, 0, 15);
        for (Direction direction : Direction.values()) {
            char one = ClientRgbVisualLightSource.enter(source, panel, direction, 1f, 8);
            char two = ClientRgbVisualLightSource.enter(one, panel, direction, 1f, 8);
            if (PackedRgbLight.alpha(one) != 7 || PackedRgbLight.alpha(two) != 3
                    || (two & 0xfff) != (source & 0xfff)
                    || ClientRgbVisualLightSource.enter(source, panel, direction, 1f, 0) != 0
                    || PackedRgbLight.alpha(ClientRgbVisualLightSource.enter(source, panel, direction, 1f, 15)) != 14)
                throw new AssertionError("Uniform material transmission must reduce intensity once per entered block");
        }
    }

    private ClientHeldLightFieldVerifier() {}
}
