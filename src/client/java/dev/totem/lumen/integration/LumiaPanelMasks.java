package dev.totem.lumen.integration;

import com.mojang.blaze3d.platform.NativeImage;
import dev.totem.lumen.mixin.LumiaSpritePixelsAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.builders.UVPair;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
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
import java.util.function.Consumer;

/** World-oriented 16x16 panel silhouettes from the current baked model and stitched sprite. */
public final class LumiaPanelMasks {
    public static final int WIDTH = 1024, HEIGHT = 32;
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
            Direction.Axis axis = shape >= 225 ? Direction.Axis.Y
                    : shape == 221 || shape == 223 ? Direction.Axis.Z : Direction.Axis.X;
            int[] words = new int[WORDS];
            boolean found = visitPanelQuads(model, axis, quad -> {
                var contents = quad.materialInfo().sprite().contents();
                var image = ((LumiaSpritePixelsAccessor)(Object)contents).lumia$originalImage();
                int frame = contents.isAnimated() ? contents.getUniqueFrames().getInt(0) : 0;
                projectQuad(words, axis, quad, image, frame);
            });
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

    /** Visit both broad faces in world orientation, including all culled and unculled quads. */
    static boolean visitPanelQuads(BlockStateModel model, Direction.Axis axis, Consumer<BakedQuad> visit) {
        var parts = new ArrayList<BlockStateModelPart>();
        model.collectParts(RandomSource.create(0), parts);
        boolean found = false;
        for (var part : parts) {
            found |= visitFace(part.getQuads(null), axis, visit);
            for (var face : DIRECTIONS) found |= visitFace(part.getQuads(face), axis, visit);
        }
        return found;
    }

    private static boolean visitFace(Iterable<BakedQuad> quads, Direction.Axis axis, Consumer<BakedQuad> visit) {
        boolean found = false;
        for (var quad : quads) {
            if (quad.direction().getAxis() == axis) {
                visit.accept(quad);
                found = true;
            }
        }
        return found;
    }

    /** Maps a world-oriented point on a baked triangle to a pixel in its sprite frame. */
    record Triangle(float x, float y, float ax, float ay, float bx, float by, float det,
                    float u, float v, float au, float av, float bu, float bv) {
        int pixel(double worldU, double worldV, int width, int height) {
            double dx = worldU - x, dy = worldV - y;
            double s = (dx * by - bx * dy) / det, t = (ax * dy - dx * ay) / det;
            if (s < -1e-6 || t < -1e-6 || s + t > 1.000001) return -1;
            int px = Math.clamp((int)((u + s * au + t * bu) * width), 0, width - 1);
            int py = Math.clamp((int)((v + s * av + t * bv) * height), 0, height - 1);
            return py * width + px;
        }
    }

    static void projectTriangles(Direction.Axis axis, BakedQuad quad, Consumer<Triangle> visit) {
        var sprite = quad.materialInfo().sprite();
        float[] x = new float[4], y = new float[4], u = new float[4], v = new float[4];
        for (int i = 0; i < 4; i++) {
            var p = quad.position(i);
            x[i] = axis == Direction.Axis.X ? p.z() : p.x();
            y[i] = axis == Direction.Axis.Y ? p.z() : p.y();
            long uv = quad.packedUV(i);
            u[i] = (UVPair.unpackU(uv) - sprite.getU0()) / (sprite.getU1() - sprite.getU0());
            v[i] = (UVPair.unpackV(uv) - sprite.getV0()) / (sprite.getV1() - sprite.getV0());
        }
        for (int a = 1; a <= 2; a++) {
            int b = a + 1;
            float ax = x[a] - x[0], ay = y[a] - y[0], bx = x[b] - x[0], by = y[b] - y[0];
            float det = ax * by - bx * ay;
            if (Math.abs(det) < 1e-7f) continue;
            visit.accept(new Triangle(x[0], y[0], ax, ay, bx, by, det,
                    u[0], v[0], u[a] - u[0], v[a] - v[0], u[b] - u[0], v[b] - v[0]));
        }
    }

    static void projectQuad(int[] words, Direction.Axis axis, BakedQuad quad, NativeImage image, int frame) {
        var contents = quad.materialInfo().sprite().contents();
        int width = contents.width(), height = contents.height();
        int columns = image.getWidth() / width;
        int left = frame % columns * width, top = frame / columns * height;
        projectTriangles(axis, quad, triangle -> {
            for (int row = 0; row < 16; row++) for (int col = 0; col < 16; col++) {
                int pixel = triangle.pixel((col + .5) / 16, (row + .5) / 16, width, height);
                if (pixel >= 0 && (image.getPixel(left + pixel % width, top + pixel / width) >>> 24) >= 128)
                    words[row >> 1] |= 1 << ((row & 1) * 16 + col);
            }
        });
    }

    public long revision() { return revision; }

    public void write(NativeImage image) {
        for (int i = 0; i < masks.size(); i++) {
            int id = i + 1, x = (id % MASKS_PER_ROW) * WORDS, y = id / MASKS_PER_ROW;
            int[] words = masks.get(i).words;
            for (int j = 0; j < WORDS; j++) image.setPixelABGR(x + j, y, words[j]);
        }
    }
}
