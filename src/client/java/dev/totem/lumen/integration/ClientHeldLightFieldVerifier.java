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
        verifyDoorRays();
        verifyMovingMaterialRays();
        RgbMovingMaterialsVerifier.verify();
        var air = Blocks.AIR.defaultBlockState();
        var wall = Blocks.STONE.defaultBlockState();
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

    private static void verifyMovingMaterialRays() {
        var shaft = RgbMaterialGeometry.boxes(net.minecraft.world.phys.shapes.Shapes.box(.375, .375, 0, .625, .625, 1));
        var moved = new RgbDoorScene.Panel(-.5, 64, 16, Blocks.PISTON_HEAD.defaultBlockState(), shaft);
        var lamp = new RgbDoorScene.Panel(moved.x(), moved.y(), moved.z(), Blocks.GLOWSTONE.defaultBlockState(), shaft);
        var placed = new RgbDoorScene.Source(0, 64.5, 16.5, 15, lamp.state());
        var held = new RgbDoorScene.Source(0, 64.5, 16.5, 15, null);
        if (!placed.owns(lamp) || placed.owns(moved) || held.owns(lamp) || held.owns(moved))
            throw new AssertionError("Source bypassed occlusion of another state or coincident held light");
        // The half-extended rod crosses x=0. A ray beside it but inside the translated cell
        // can restore RGB even when the block-level light field marks that cell dark.
        if (RgbDoorRay.test(moved, .05, 64.5, 15, .05, 64.5, 18) != RgbDoorRay.BLOCKED
                || RgbDoorRay.test(moved, .35, 64.5, 15, .35, 64.5, 18) != RgbDoorRay.OPENING
                || RgbDoorRay.test(moved, .85, 64.5, 15, .85, 64.5, 18) != RgbDoorRay.MISS)
            throw new AssertionError("Moving shaft, clearance, or translated unit cell classified incorrectly");
    }

    private static void verifyDoorRays() {
        var door = Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, Direction.EAST);
        var window = cutout(Direction.Axis.X, (u, v) -> u < .25 || u >= .50 || v < .50 || v >= .75);
        // Translate a west-facing panel across a section boundary. Include rays arriving at
        // the lit surface, rays crossing its thickness, and one grazing the side of the hole.
        int x = -16, y = 64, z = 32;
        int open = RgbDoorRay.test(door, x, y, z, x - 1, y + .625, z + .375, x + 1, y + .625, z + .375, window);
        int solid = RgbDoorRay.test(door, x, y, z, x - 1, y + .375, z + .375, x + 1, y + .375, z + .375, window);
        int surface = RgbDoorRay.test(door, x, y, z, x - 1, y + .375, z + .375, x, y + .375, z + .375, window);
        int clipped = RgbDoorRay.test(door, 0, 0, 0, -.25, .625, .35, .75, .625, .75, window);
        int reverse = RgbDoorRay.test(door, 0, 0, 0, .75, .625, .75, -.25, .625, .35, window);
        if (open != RgbDoorRay.OPENING || solid != RgbDoorRay.BLOCKED || surface != RgbDoorRay.MISS
                || clipped != RgbDoorRay.BLOCKED || reverse != clipped)
            throw new AssertionError("Door cutout ray failed its opening, solid texel, or thickness check");
        var fineBar = cutout(Direction.Axis.X, (u, v) -> (int)(64 * u) == 29);
        if (RgbDoorRay.test(door, 0, 0, 0, -.25, .625, .35, .75, .625, .75, fineBar) != RgbDoorRay.BLOCKED)
            throw new AssertionError("Oblique ray skipped a one-texel bar in a 64px texture");
        var rotated = door.setValue(DoorBlock.OPEN, true);
        if (RgbDoorRay.test(rotated, 0, 0, 0, -1, .4, .5, 1, .4, .5, window) != RgbDoorRay.MISS)
            throw new AssertionError("Open door still blocked its closed plane");
        var hatch = Blocks.IRON_TRAPDOOR.defaultBlockState();
        var hatchWindow = cutout(Direction.Axis.Y, (u, v) -> u < .25 || v > .75);
        if (RgbDoorRay.test(hatch, 0, 0, 0, .5, -1, .5, .5, 1, .5, hatchWindow) != RgbDoorRay.OPENING
                || RgbDoorRay.test(hatch, 0, 0, 0, .1, -1, .5, .1, 1, .5, hatchWindow) != RgbDoorRay.BLOCKED)
            throw new AssertionError("Horizontal trapdoor cutout was sampled on the wrong axes");
    }

    private static RgbDoorMasks.Panel cutout(Direction.Axis axis, java.util.function.BiPredicate<Double, Double> opaque) {
        var pixels = new java.util.BitSet(64 * 64);
        for (int y = 0; y < 64; y++) for (int x = 0; x < 64; x++) {
            if (opaque.test((x + .5) / 64, (y + .5) / 64)) pixels.set(y * 64 + x);
        }
        var frame = new RgbDoorMasks.Frame(64, 64, pixels);
        var a = new LumiaPanelMasks.Triangle(0, 0, 1, 0, 1, 1, 1, 0, 0, 1, 0, 1, 1);
        var b = new LumiaPanelMasks.Triangle(0, 0, 1, 1, 0, 1, 1, 0, 0, 1, 1, 0, 1);
        return new RgbDoorMasks.Panel(axis, new RgbDoorMasks.Face[]{new RgbDoorMasks.Face(a, frame),
                new RgbDoorMasks.Face(b, frame)});
    }

    private ClientHeldLightFieldVerifier() {}
}
