package dev.totem.lumen.integration;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.core.Direction;

/** Synthetic resource-pack alpha patterns and model opening sizes exercise the scalar measurement. */
public final class RgbBlockTransmissionVerifier {
    public static void verify() {
        var axis = Direction.Axis.Z;
        var coverage = new RgbBlockTransmission.Coverage();
        expect(coverage.level(axis), 15, "deliberately empty model");
        try (var texture = new NativeImage(16, 8, true)) {
            // The second 8x8 sprite frame has opaque pixels on its left half.
            for (int y = 0; y < 8; y++) for (int x = 0; x < 4; x++)
                texture.setPixel(8 + x, y, 0xffffffff);
            paint(coverage, axis, 1, texture, 8, 255);
            paint(coverage, axis, 1, texture, 8, 255);
            expect(coverage.level(axis), 8, "half-open cutout including its back face");
            coverage = new RgbBlockTransmission.Coverage();
            paint(coverage, axis, 1, texture, 0, 255);
            expect(coverage.level(axis), 15, "fully transparent frame");

            for (int alpha : new int[]{0, 64, 128, 192, 255}) {
                for (int y = 0; y < 8; y++) for (int x = 0; x < 8; x++)
                    texture.setPixel(x, y, alpha << 24);
                coverage = new RgbBlockTransmission.Coverage();
                for (var direction : Direction.Axis.values()) paint(coverage, direction, 1, texture, 0, 255);
                int expected = Math.round((255 - alpha) * (15f / 255));
                expect(coverage.level(null), expected, "whole block with alpha " + alpha);
                expect(coverage.level(axis), expected, "closed panel with alpha " + alpha);
            }

            var tinted = new RgbBlockTransmission.Coverage();
            paint(tinted, axis, 1, texture, 0, 128);
            expect(tinted.level(axis), 7, "semi-transparent emitted quad over an opaque sprite");
            var open = new RgbBlockTransmission.Coverage();
            // Once the opaque panel swings aside its edge occupies only one column of the doorway.
            paint(open, axis, .125f, texture, 0, 255);
            expect(open.level(axis), 13, "rotated solid panel leaves a broad opening");
        }
    }

    private static void paint(RgbBlockTransmission.Coverage coverage, Direction.Axis axis, float width,
                              NativeImage texture, int frameLeft, int vertexAlpha) {
        var first = new LumiaPanelMasks.Triangle(0, 0, width, 0, width, 1, width, 0, 0, 1, 0, 1, 1);
        var second = new LumiaPanelMasks.Triangle(0, 0, width, 1, 0, 1, width, 0, 0, 1, 1, 0, 1);
        coverage.sample(axis, first, texture, 8, 8, frameLeft, 0, vertexAlpha);
        coverage.sample(axis, second, texture, 8, 8, frameLeft, 0, vertexAlpha);
    }

    private static void expect(int actual, int expected, String detail) {
        if (actual != expected) throw new AssertionError(detail + ": expected " + expected + ", got " + actual);
    }

    private RgbBlockTransmissionVerifier() {}
}
