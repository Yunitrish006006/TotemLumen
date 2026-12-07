package dev.totem.lumen.profile.rgb;

import com.mojang.blaze3d.vertex.QuadInstance;
import dev.totem.lumen.integration.RgbDoorScene;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.MutableQuadView;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadEmitter;
import net.minecraft.client.model.geom.builders.UVPair;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.BlockQuadOutput;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Vector3f;

import java.util.Arrays;
import java.util.concurrent.atomic.LongAdder;

/** Bake sharp door openings into the ordinary RGB terrain mesh, after native culling and shading. */
public final class RgbDoorMesh {
    public static final long UNTESTED = Long.MIN_VALUE;
    private static final int SAMPLES_PER_BLOCK = 16;
    private static final int MAX_SAMPLES = 64;
    private static final LongAdder PROJECTED = new LongAdder();
    private static final LongAdder SAMPLES = new LongAdder();
    private static final LongAdder TILES = new LongAdder();
    private static final LongAdder NANOS = new LongAdder();
    private static final ThreadLocal<Scope> SCOPES = ThreadLocal.withInitial(Scope::new);

    private static final class Scope {
        final Patch scratch = new Patch();
        boolean busy;
        long correction = UNTESTED;
    }

    private interface Output {
        void emit(Patch patch, float left, float bottom, float right, float top);
    }

    @FunctionalInterface
    interface Rectangle {
        void emit(int col, int row, int right, int top, long value);
    }

    public record Stats(long projectedQuads, long samples, long emittedTiles, long elapsedNanos) {}

    public static Stats stats() {
        return new Stats(PROJECTED.sum(), SAMPLES.sum(), TILES.sum(), NANOS.sum());
    }

    /** Position/attributes use the native quad's 012 and 023 triangles. */
    static float interpolate(float[] values, float u, float v) {
        return u >= v ? values[0] + u * (values[1] - values[0]) + v * (values[2] - values[1])
                : values[0] + v * (values[3] - values[0]) + u * (values[2] - values[3]);
    }

    private static final class Patch {
        final float[] x = new float[4], y = new float[4], z = new float[4];
        final float[] u = new float[4], v = new float[4];
        final float[] nx = new float[4], ny = new float[4], nz = new float[4];
        final float[][] rgba = new float[4][4], light = new float[2][4];
        final Vector3f normal = new Vector3f();
        long[] cells = new long[SAMPLES_PER_BLOCK * SAMPLES_PER_BLOCK];
        boolean hasNormals;

        void read(int vertex, float px, float py, float pz, float tu, float tv, int color, int lightmap) {
            x[vertex] = px; y[vertex] = py; z[vertex] = pz;
            u[vertex] = tu; v[vertex] = tv;
            for (int ch = 0; ch < 4; ch++) rgba[ch][vertex] = color >>> (8 * ch) & 255;
            light[0][vertex] = lightmap & 65535;
            light[1][vertex] = lightmap >>> 16;
        }

        void read(BakedQuad original, QuadInstance instance) {
            for (int i = 0; i < 4; i++) {
                var p = original.position(i);
                long uv = original.packedUV(i);
                read(i, p.x(), p.y(), p.z(), UVPair.unpackU(uv), UVPair.unpackV(uv),
                        instance.getColor(i), instance.getLightCoords(i));
            }
            normal.set(x[2] - x[0], y[2] - y[0], z[2] - z[0])
                    .cross(x[3] - x[1], y[3] - y[1], z[3] - z[1]);
            if (normal.lengthSquared() > 0) normal.normalize();
        }

        void read(MutableQuadView original) {
            normal.set(original.faceNormal());
            hasNormals = false;
            for (int i = 0; i < 4; i++) {
                read(i, original.x(i), original.y(i), original.z(i), original.u(i), original.v(i),
                        original.color(i), original.lightmap(i));
                boolean authored = original.hasNormal(i);
                hasNormals |= authored;
                nx[i] = authored ? original.normalX(i) : normal.x;
                ny[i] = authored ? original.normalY(i) : normal.y;
                nz[i] = authored ? original.normalZ(i) : normal.z;
            }
        }

        int color(float s, float t) {
            int result = 0;
            for (int ch = 0; ch < 4; ch++) result |= Math.round(interpolate(rgba[ch], s, t)) << (ch * 8);
            return result;
        }

        int lightmap(float s, float t) {
            return Math.round(interpolate(light[0], s, t)) | Math.round(interpolate(light[1], s, t)) << 16;
        }

        Vector3f point(float s, float t) {
            return new Vector3f(interpolate(x, s, t), interpolate(y, s, t), interpolate(z, s, t));
        }

        long uv(float s, float t) {
            return UVPair.pack(interpolate(u, s, t), interpolate(v, s, t));
        }

        double edgeLength(int a, int b) {
            return Vector3f.distance(x[a], y[a], z[a], x[b], y[b], z[b]);
        }

        boolean emit(RgbDoorScene.Local scene, BlockPos pos, BlockState state, Scope scope, Output output) {
            var offset = state.getOffset(pos);
            double ox = pos.getX() + offset.x + .001 * normal.x;
            double oy = pos.getY() + offset.y + .001 * normal.y;
            double oz = pos.getZ() + offset.z + .001 * normal.z;
            double cx = (x[0] + x[1] + x[2] + x[3]) * .25;
            double cy = (y[0] + y[1] + y[2] + y[3]) * .25;
            double cz = (z[0] + z[1] + z[2] + z[3]) * .25;
            double radius2 = 0;
            for (int i = 0; i < 4; i++) {
                double dx = x[i] - cx, dy = y[i] - cy, dz = z[i] - cz;
                radius2 = Math.max(radius2, dx * dx + dy * dy + dz * dz);
            }
            if (!RgbDoorLighting.mayCross(scene, ox + cx, oy + cy, oz + cz, Math.sqrt(radius2))) return false;

            long start = System.nanoTime();
            int cols = sampleCount(Math.max(edgeLength(0, 1), edgeLength(3, 2)));
            int rows = sampleCount(Math.max(edgeLength(0, 3), edgeLength(1, 2)));
            if (cells.length < cols * rows) cells = new long[cols * rows];
            for (int row = 0; row < rows; row++) for (int col = 0; col < cols; col++) {
                float s = (col + .5f) / cols, t = (row + .5f) / rows;
                cells[row * cols + col] = RgbDoorLighting.correction(scene, ox + interpolate(x, s, t),
                        oy + interpolate(y, s, t), oz + interpolate(z, s, t));
            }

            int tiles = rectangles(cells, cols, rows, (col, row, right, top, value) -> {
                scope.correction = value;
                output.emit(this, (float)col / cols, (float)row / rows, (float)right / cols, (float)top / rows);
            });
            PROJECTED.increment();
            SAMPLES.add((long) cols * rows);
            TILES.add(tiles);
            NANOS.add(System.nanoTime() - start);
            return true;
        }
    }

    // Adjacent samples with the same result share geometry. A uniformly covered quad remains one quad.
    static int rectangles(long[] cells, int cols, int rows, Rectangle output) {
        int tiles = 0;
        for (int row = 0; row < rows; row++) for (int col = 0; col < cols; col++) {
            long value = cells[row * cols + col];
            if (value == UNTESTED) continue;
            int right = col + 1;
            while (right < cols && cells[row * cols + right] == value) right++;
            int top = row + 1;
            while (top < rows && matches(cells, top * cols, col, right, value)) top++;
            for (int j = row; j < top; j++) Arrays.fill(cells, j * cols + col, j * cols + right, UNTESTED);
            output.emit(col, row, right, top, value);
            tiles++;
        }
        return tiles;
    }

    private static boolean matches(long[] cells, int offset, int col, int right, long value) {
        for (int i = col; i < right; i++) if (cells[offset + i] != value) return false;
        return true;
    }

    private static int sampleCount(double length) {
        return Math.clamp((int)Math.ceil(length * SAMPLES_PER_BLOCK), 1, MAX_SAMPLES);
    }

    private RgbDoorMesh() {}

    public static long currentCorrection() {
        return SCOPES.get().correction;
    }

    public static void vanilla(RgbDoorScene.Local scene, BlockPos pos, BlockState state, BlockAndTintGetter world,
                                  BakedQuad original, QuadInstance instance, BlockQuadOutput output,
                                  float dx, float dy, float dz) {
        Scope scope = SCOPES.get();
        boolean wasBusy = scope.busy;
        long previous = scope.correction;
        Patch patch = wasBusy ? new Patch() : scope.scratch;
        scope.busy = true;
        try {
            patch.read(original, instance);
            boolean projected = patch.emit(scene, pos, state, scope, (p, l, b, r, t) -> {
                var tile = l == 0 && b == 0 && r == 1 && t == 1 ? original :
                        new BakedQuad(p.point(l, b), p.point(r, b), p.point(r, t), p.point(l, t),
                                p.uv(l, b), p.uv(r, b), p.uv(r, t), p.uv(l, t),
                                original.direction(), original.materialInfo());
                var shade = new QuadInstance();
                shade.setOverlayCoords(instance.overlayCoords());
                for (int i = 0; i < 4; i++) {
                    float s = i == 1 || i == 2 ? r : l, v = i >= 2 ? t : b;
                    shade.setColor(i, p.color(s, v));
                    shade.setLightCoords(i, p.lightmap(s, v));
                }
                VanillaRgbLighting.applySurfaceTint(shade, world, state, pos, tile, original.direction());
                scope.correction = UNTESTED;
                output.put(dx, dy, dz, tile, shade);
            });
            if (!projected) {
                scope.correction = RgbDoorLighting.NO_CHANGE;
                VanillaRgbLighting.applySurfaceTint(instance, world, state, pos, original, original.direction());
                scope.correction = UNTESTED;
                output.put(dx, dy, dz, original, instance);
            }
        } finally {
            scope.busy = wasBusy;
            scope.correction = previous;
        }
    }

    public static void indigo(RgbDoorScene.Local scene, BlockPos pos, BlockState state, BlockAndTintGetter world,
                                 MutableQuadView original, QuadEmitter output, Vector3f offset) {
        Scope scope = SCOPES.get();
        boolean wasBusy = scope.busy;
        long previous = scope.correction;
        Patch patch = wasBusy ? new Patch() : scope.scratch;
        scope.busy = true;
        try {
            patch.read(original);
            Direction face = original.cullFace() != null ? original.cullFace() : original.nominalFace();
            boolean projected = patch.emit(scene, pos, state, scope, (p, l, b, r, t) -> {
                output.copyFrom(original);
                if (l != 0 || b != 0 || r != 1 || t != 1) {
                    for (int i = 0; i < 4; i++) {
                        float s = i == 1 || i == 2 ? r : l, v = i >= 2 ? t : b;
                        output.pos(i, interpolate(p.x, s, v), interpolate(p.y, s, v), interpolate(p.z, s, v))
                                .uv(i, interpolate(p.u, s, v), interpolate(p.v, s, v))
                                .color(i, p.color(s, v)).lightmap(i, p.lightmap(s, v));
                        if (p.hasNormals) output.normal(i, interpolate(p.nx, s, v), interpolate(p.ny, s, v),
                                interpolate(p.nz, s, v));
                    }
                }
                VanillaRgbLighting.applySurfaceTint(output, world, state, pos, face);
                scope.correction = UNTESTED;
                output.translate(offset.x, offset.y, offset.z).emit();
            });
            if (!projected) {
                scope.correction = RgbDoorLighting.NO_CHANGE;
                output.copyFrom(original);
                VanillaRgbLighting.applySurfaceTint(output, world, state, pos, face);
                scope.correction = UNTESTED;
                output.translate(offset.x, offset.y, offset.z).emit();
            }
        } finally {
            scope.busy = wasBusy;
            scope.correction = previous;
        }
    }
}
