package dev.totem.lumen.integration;

import dev.totem.lumen.integration.LumiaPanelMasks;


import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.model.geom.builders.UVPair;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.metadata.animation.FrameSize;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import org.joml.Vector3f;

import java.util.Arrays;

/** Asymmetric stitched fixture exercises all three projection axes, both windings and rotated UVs. */
public final class LumiaPanelMaskVerifier {
    public static void verify() {
        var id = Identifier.fromNamespaceAndPath("fixture", "rotated_panel");
        var image = new NativeImage(32, 16, true);
        try (var contents = new SpriteContents(id, new FrameSize(32, 16), image)) {
            var sprite = new TextureAtlasSprite(id, contents, 128, 128, 32, 16, 0) {};
            var material = new BakedQuad.MaterialInfo(sprite, null, null, null, null, -1, null, 0);
            image.setPixel(7, 9, 0x80ffffff);
            image.setPixel(11, 11, 0x7fffffff);
            float[] xs = {0, 1, 1, 0}, ys = {0, 0, 1, 1};
            for (var face : Direction.values()) {
                boolean reverse = face.getAxisDirection() == Direction.AxisDirection.NEGATIVE;
                var corners = new Vector3f[4];
                long[] uv = new long[4];
                for (int i = 0; i < 4; i++) {
                    int j = reverse ? 3 - i : i;
                    float x = xs[j], y = ys[j];
                    corners[i] = switch (face.getAxis()) {
                        case X -> new Vector3f(.1875f, y, x);
                        case Y -> new Vector3f(x, .1875f, y);
                        case Z -> new Vector3f(x, y, .1875f);
                    };
                    // Rotated on positive faces, rotated and mirrored on negative faces.
                    uv[i] = UVPair.pack(sprite.getU(y), sprite.getV(reverse ? x : 1 - x));
                }
                var quad = new BakedQuad(corners[0], corners[1], corners[2], corners[3],
                        uv[0], uv[1], uv[2], uv[3], face, material);
                int[] words = new int[8], expected = new int[8];
                LumiaPanelMasks.projectQuad(words, face.getAxis(), quad, image, 0);
                expected[1] = 1 << (16 + (reverse ? 9 : 6));
                if (!Arrays.equals(words, expected)) throw new AssertionError("Incorrect panel coverage for " + face);
            }
        }
        var masks = new LumiaPanelMasks();
        Object first = new Object();
        if (!masks.observeModels(first) || masks.observeModels(first) || !masks.observeModels(new Object()))
            throw new AssertionError("Panel silhouette cache must follow baked model reloads");
    }
}
