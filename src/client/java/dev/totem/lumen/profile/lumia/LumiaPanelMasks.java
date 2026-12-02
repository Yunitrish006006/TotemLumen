package dev.totem.lumen.profile.lumia;

import dev.totem.lumen.integration.*;

import com.mojang.blaze3d.platform.NativeImage;
import dev.totem.lumen.mixin.LumiaSpritePixelsAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.builders.UVPair;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;

/** World-oriented 16x16 panel silhouettes from the current baked model and stitched sprite. */
final class LumiaPanelMasks {
    static final int WIDTH = 1024, HEIGHT = 32;
    private static final int WORDS = 8, MASKS_PER_ROW = WIDTH / WORDS;
    private static final Direction[] DIRECTIONS = Direction.values();
    private final IdentityHashMap<BlockState, Integer> states = new IdentityHashMap<>();
    private final HashMap<Mask, Integer> ids = new HashMap<>();
    private final ArrayList<Mask> masks = new ArrayList<>();
    private WeakReference<Object> modelSet = new WeakReference<>(null);
    private long revision;

    private record Mask(int[] words) {
        @Override public int hashCode() { return Arrays.hashCode(words); }
        @Override public boolean equals(Object other) {
            return other instanceof Mask mask && Arrays.equals(words, mask.words);
        }
    }

    /** Called before publishing a fresh window. No section from the old model set may be retained. */
    boolean observeModels(Object current) {
        if (modelSet.get() == current) return false;
        modelSet = new WeakReference<>(current);
        states.clear();
        ids.clear();
        masks.clear();
        revision++;
        return true;
    }

    int id(BlockState state, int shape) {
        return states.computeIfAbsent(state, key -> {
            var model = Minecraft.getInstance().getModelManager().getBlockStateModelSet().get(key);
            var parts = new ArrayList<BlockStateModelPart>();
            model.collectParts(RandomSource.create(0), parts);
            int[] words = new int[WORDS];
            boolean found = false;
            for (var part : parts) {
                found |= project(part.getQuads(null), shape, words);
                for (var face : DIRECTIONS) found |= project(part.getQuads(face), shape, words);
            }
            if (!found || Arrays.stream(words).allMatch(word -> word == -1)) return 0;
            var mask = new Mask(words);
            var existing = ids.get(mask);
            if (existing != null) return existing;
            int next = masks.size() + 1;
            if (next >= MASKS_PER_ROW * HEIGHT) return 0;
            masks.add(mask);
            ids.put(mask, next);
            revision++;
            return next;
        });
    }

    private static boolean project(Iterable<BakedQuad> quads, int shape, int[] words) {
        Direction.Axis axis = shape >= 225 ? Direction.Axis.Y
                : shape == 221 || shape == 223 ? Direction.Axis.Z : Direction.Axis.X;
        boolean found = false;
        for (var quad : quads) {
            if (quad.direction().getAxis() != axis) continue;
            var contents = quad.materialInfo().sprite().contents();
            var image = ((LumiaSpritePixelsAccessor)(Object)contents).lumia$originalImage();
            // Freeze animated cutouts at one declared frame for the lifetime of the extracted scene.
            int frame = contents.isAnimated() ? contents.getUniqueFrames().getInt(0) : 0;
            projectQuad(words, axis, quad, image, frame);
            found = true;
        }
        return found;
    }

    static void projectQuad(int[] words, Direction.Axis axis, BakedQuad quad, NativeImage image, int frame) {
        var sprite = quad.materialInfo().sprite();
        int width = sprite.contents().width(), height = sprite.contents().height();
        int columns = image.getWidth() / width;
        int left = frame % columns * width, top = frame / columns * height;
        float[] x = new float[4], y = new float[4], u = new float[4], v = new float[4];
        for (int i = 0; i < 4; i++) {
            var p = quad.position(i);
            x[i] = axis == Direction.Axis.X ? p.z() : p.x();
            y[i] = axis == Direction.Axis.Y ? p.z() : p.y();
            long uv = quad.packedUV(i);
            u[i] = (UVPair.unpackU(uv) - sprite.getU0()) / (sprite.getU1() - sprite.getU0());
            v[i] = (UVPair.unpackV(uv) - sprite.getV0()) / (sprite.getV1() - sprite.getV0());
        }
        // Both windings use the same world axes. Splitting each face also supports clipped quads.
        for (int a = 1; a <= 2; a++) {
            int b = a + 1;
            float ax = x[a] - x[0], ay = y[a] - y[0], bx = x[b] - x[0], by = y[b] - y[0];
            float det = ax * by - bx * ay;
            if (Math.abs(det) < 1e-7f) continue;
            for (int row = 0; row < 16; row++) for (int col = 0; col < 16; col++) {
                float dx = (col + .5f) / 16 - x[0], dy = (row + .5f) / 16 - y[0];
                float s = (dx * by - bx * dy) / det, t = (ax * dy - dx * ay) / det;
                if (s < -1e-6f || t < -1e-6f || s + t > 1.000001f) continue;
                int px = Math.clamp((int)((u[0] + s * (u[a] - u[0]) + t * (u[b] - u[0])) * width), 0, width - 1);
                int py = Math.clamp((int)((v[0] + s * (v[a] - v[0]) + t * (v[b] - v[0])) * height), 0, height - 1);
                if ((image.getPixel(left + px, top + py) >>> 24) >= 128)
                    words[row >> 1] |= 1 << ((row & 1) * 16 + col);
            }
        }
    }

    long revision() { return revision; }

    void write(NativeImage image) {
        for (int i = 0; i < masks.size(); i++) {
            int id = i + 1, x = (id % MASKS_PER_ROW) * WORDS, y = id / MASKS_PER_ROW;
            int[] words = masks.get(i).words;
            for (int j = 0; j < WORDS; j++) image.setPixelABGR(x + j, y, words[j]);
        }
    }
}
