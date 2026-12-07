package dev.totem.lumen.profile.rgb;

import com.mojang.blaze3d.vertex.QuadInstance;
import dev.totem.lumen.integration.RgbDoorScene;
import dev.totem.lumen.gameplay.light.PackedRgbLight;
import dev.totem.lumen.render.RendererSettings;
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
import java.util.List;
import java.util.concurrent.atomic.LongAdder;

/** Bake sharp door openings into the ordinary RGB terrain mesh, after native culling and shading. */
public final class RgbDoorMesh {
    public static final long UNTESTED = Long.MIN_VALUE;
    private static final int COARSE_SAMPLES_PER_BLOCK = 4;
    private static final int FALLBACK_SAMPLES_PER_BLOCK = 16;
    private static final long[] NO_CHANGE = {
            RgbDoorLighting.NO_CHANGE, RgbDoorLighting.NO_CHANGE, RgbDoorLighting.NO_CHANGE, RgbDoorLighting.NO_CHANGE
    };
    private static final LongAdder COARSE = new LongAdder();
    private static final LongAdder VERTEX = new LongAdder();
    private static final LongAdder FALLBACK = new LongAdder();
    private static final int MAX_SAMPLES = 64;
    private static final LongAdder PROJECTED = new LongAdder();
    private static final LongAdder SAMPLES = new LongAdder();
    private static final LongAdder TILES = new LongAdder();
    private static final LongAdder NANOS = new LongAdder();
    private static final ThreadLocal<Scope> SCOPES = ThreadLocal.withInitial(Scope::new);

    private static final class Scope {
        final Patch scratch = new Patch();
        boolean busy;
        long[] corrections;
    }

    private interface Output {
        void emit(Patch patch);
    }

    @FunctionalInterface
    interface Rectangle {
        void emit(int col, int row, int right, int top, long value);
    }

    public record Stats(long projectedQuads, long samples, long emittedTiles, long elapsedNanos,
                        long coarseQuads, long vertexQuads, long fallbackQuads) {}

    public static Stats stats() {
        return new Stats(PROJECTED.sum(), SAMPLES.sum(), TILES.sum(), NANOS.sum(), COARSE.sum(), VERTEX.sum(), FALLBACK.sum());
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
        long[] cells = new long[FALLBACK_SAMPLES_PER_BLOCK * FALLBACK_SAMPLES_PER_BLOCK];
        // Clip coordinates in the original quad's unit square, independent of its texture UVs.
        float[] polyS = new float[8], polyT = new float[8];
        long[] polyLight = new long[8];
        final float[] cornerS = new float[4], cornerT = new float[4];
        final long[] cornerLight = new long[4];
        int samples, tiles;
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

        boolean emit(RgbDoorScene.Local scene, BlockPos pos, BlockState state, Output output) {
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
            samples = 0;
            tiles = 0;
            if (RendererSettings.rgbMaterialDetail() == RendererSettings.RgbMaterialDetail.COARSE) {
                emitGrid(scene, ox, oy, oz, COARSE_SAMPLES_PER_BLOCK, output);
                COARSE.increment();
            } else {
                var regions = needsBlockerSamples(scene, ox, oy, oz) ? null
                        : RgbDoorProjection.partition(scene, ox, oy, oz, x, y, z);
                if (regions == null) {
                    emitGrid(scene, ox, oy, oz, FALLBACK_SAMPLES_PER_BLOCK, output);
                    FALLBACK.increment();
                } else {
                    for (var region : regions) emitProjected(scene, ox, oy, oz, region.vertices(), output);
                    VERTEX.increment();
                }
            }
            PROJECTED.increment();
            SAMPLES.add(samples);
            TILES.add(tiles);
            NANOS.add(System.nanoTime() - start);
            return true;
        }

        private boolean needsBlockerSamples(RgbDoorScene.Local scene, double ox, double oy, double oz) {
            double x0 = ox + Math.min(Math.min(x[0], x[1]), Math.min(x[2], x[3]));
            double x1 = ox + Math.max(Math.max(x[0], x[1]), Math.max(x[2], x[3]));
            double y0 = oy + Math.min(Math.min(y[0], y[1]), Math.min(y[2], y[3]));
            double y1 = oy + Math.max(Math.max(y[0], y[1]), Math.max(y[2], y[3]));
            double z0 = oz + Math.min(Math.min(z[0], z[1]), Math.min(z[2], z[3]));
            double z1 = oz + Math.max(Math.max(z[0], z[1]), Math.max(z[2], z[3]));
            int budget = 8192;
            for (var source : scene.sources()) {
                double sx = source.x(), sy = source.y(), sz = source.z();
                double gap = Math.max(0, Math.max(x0 - sx, sx - x1)) + Math.max(0, Math.max(y0 - sy, sy - y1))
                        + Math.max(0, Math.max(z0 - sz, sz - z1));
                // The cell-based correction permits a two-cell fringe, plus coordinate rounding.
                if (gap > PackedRgbLight.alpha(source.packed()) + 5) continue;
                int xMin = (int)Math.floor(Math.min(x0, sx)), xMax = lastCell(x0, x1, sx);
                int yMin = (int)Math.floor(Math.min(y0, sy)), yMax = lastCell(y0, y1, sy);
                int zMin = (int)Math.floor(Math.min(z0, sz)), zMax = lastCell(z0, z1, sz);
                double cells = (xMax - (double)xMin + 1) * (yMax - (double)yMin + 1) * (zMax - (double)zMin + 1);
                if (cells > budget) return true;
                budget -= (int) cells;
                int sourceX = (int)Math.floor(sx), sourceY = (int)Math.floor(sy), sourceZ = (int)Math.floor(sz);
                for (int by = yMin; by <= yMax; by++) for (int bz = zMin; bz <= zMax; bz++) {
                    for (int bx = xMin; bx <= xMax; bx++) {
                        if (bx == sourceX && by == sourceY && bz == sourceZ) continue;
                        if (scene.dampening(bx, by, bz) > 1 && coneTouchesCell(sx, sy, sz, x0, y0, z0, x1, y1, z1, bx, by, bz)) return true;
                    }
                }
            }
            return false;
        }

        private long sample(RgbDoorScene.Local scene, double ox, double oy, double oz, float s, float t) {
            samples++;
            return RgbDoorLighting.correction(scene, ox + interpolate(x, s, t),
                    oy + interpolate(y, s, t), oz + interpolate(z, s, t));
        }

        private void emitProjected(RgbDoorScene.Local scene, double ox, double oy, double oz,
                                   List<RgbDoorProjection.Point> points, Output output) {
            int n = points.size();
            if (n > polyS.length) {
                polyS = new float[n];
                polyT = new float[n];
                polyLight = new long[n];
            }
            double centerS = 0, centerT = 0;
            for (int i = 0; i < n; i++) {
                var pt = points.get(i);
                polyS[i] = (float) pt.u();
                polyT[i] = (float) pt.v();
                centerS += pt.u();
                centerT += pt.v();
            }
            centerS /= n;
            centerT /= n;
            for (int i = 0; i < n; i++) {
                // Neighbouring polygons share their geometric edge. Classify each vertex on its
                // own side of the texture cutout so interpolation never bridges the hard edge.
                var pt = points.get(i);
                float s = (float) (pt.u() + (centerS - pt.u()) * .001);
                float t = (float) (pt.v() + (centerT - pt.v()) * .001);
                polyLight[i] = sample(scene, ox, oy, oz, s, t);
            }
            emitFan(n, output);
        }

        private void emitGrid(RgbDoorScene.Local scene, double ox, double oy, double oz,
                              int density, Output output) {
            int cols = sampleCount(Math.max(edgeLength(0, 1), edgeLength(3, 2)), density);
            int rows = sampleCount(Math.max(edgeLength(0, 3), edgeLength(1, 2)), density);
            if (cells.length < cols * rows) cells = new long[cols * rows];
            for (int row = 0; row < rows; row++) for (int col = 0; col < cols; col++) {
                cells[row * cols + col] = sample(scene, ox, oy, oz, (col + .5f) / cols, (row + .5f) / rows);
            }
            rectangles(cells, cols, rows, (col, row, right, top, value) -> {
                float l = (float) col / cols, b = (float) row / rows;
                float r = (float) right / cols, t = (float) top / rows;
                Arrays.fill(polyLight, 0, 6, value);
                if (l < t && r > b && (l != b || r != t)) {
                    // A rectangle crossing the native 0–2 diagonal must retain both original
                    // triangles' attribute gradients (even when its light correction is flat).
                    emitFan(clipRectangle(l, b, r, t, true, polyS, polyT), output);
                    emitFan(clipRectangle(l, b, r, t, false, polyS, polyT), output);
                } else {
                    polyS[0] = l; polyT[0] = b;
                    polyS[1] = r; polyT[1] = b;
                    polyS[2] = r; polyT[2] = t;
                    polyS[3] = l; polyT[3] = t;
                    emitFan(4, output);
                }
            });
        }

        // Pair adjacent triangles of a convex fan into quads. A final lone triangle gets a
        // duplicate last vertex, producing one visible triangle in the native quad pipeline.
        private void emitFan(int count, Output output) {
            for (int second = 1; second + 1 < count; second += 2) {
                copyCorner(0, 0);
                copyCorner(1, second);
                copyCorner(2, second + 1);
                copyCorner(3, Math.min(second + 2, count - 1));
                output.emit(this);
                tiles++;
            }
        }

        private void copyCorner(int dst, int src) {
            cornerS[dst] = polyS[src];
            cornerT[dst] = polyT[src];
            cornerLight[dst] = polyLight[src];
        }

        boolean originalCorners() {
            return cornerS[0] == 0 && cornerT[0] == 0 && cornerS[1] == 1 && cornerT[1] == 0
                    && cornerS[2] == 1 && cornerT[2] == 1 && cornerS[3] == 0 && cornerT[3] == 1;
        }

        Vector3f cornerPoint(int i) { return point(cornerS[i], cornerT[i]); }
        long cornerUv(int i) { return uv(cornerS[i], cornerT[i]); }
    }

    private static int lastCell(double low, double high, double source) {
        double last = Math.max(high, source);
        return (int)Math.floor(last > Math.min(low, source) ? Math.nextDown(last) : last);
    }

    // At each distance t from the source, every receiver ray lies inside the linearly scaled
    // receiver AABB. Intersect the six t limits with the voxel's open interior; a wall that
    // only touches an edge of the footprint does not mask a nearby window.
    static boolean coneTouchesCell(double sx, double sy, double sz, double x0, double y0, double z0,
                                   double x1, double y1, double z1, int x, int y, int z) {
        double enter = Math.max(0, Math.max(axisEntry(sx, x0, x1, x), Math.max(axisEntry(sy, y0, y1, y), axisEntry(sz, z0, z1, z))));
        double exit = Math.min(1, Math.min(axisExit(sx, x0, x1, x), Math.min(axisExit(sy, y0, y1, y), axisExit(sz, z0, z1, z))));
        return enter < exit;
    }

    private static double axisEntry(double source, double low, double high, int cell) {
        if (source < cell) return high > source ? (cell - source) / (high - source) : Double.POSITIVE_INFINITY;
        if (source >= cell + 1.) return low < source ? (cell + 1. - source) / (low - source) : Double.POSITIVE_INFINITY;
        return 0;
    }

    private static double axisExit(double source, double low, double high, int cell) {
        if (low > source) return (cell + 1. - source) / (low - source);
        if (high < source) return (cell - source) / (high - source);
        return 1;
    }

    static int clipRectangle(float l, float b, float r, float t, boolean lower, float[] s, float[] v) {
        float px = l, py = t;
        int n = 0;
        for (int i = 0; i < 4; i++) {
            float x = i == 1 || i == 2 ? r : l;
            float y = i >= 2 ? t : b;
            float before = px - py, after = x - y;
            if ((before < 0 && after > 0) || (before > 0 && after < 0)) {
                // All intersections lie on s=t, at the fixed coordinate of this axis-aligned edge.
                float diagonal = px == x ? x : y;
                s[n] = v[n] = diagonal;
                n++;
            }
            if (lower ? after >= 0 : after <= 0) {
                s[n] = x;
                v[n++] = y;
            }
            px = x;
            py = y;
        }
        return n;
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

    private static int sampleCount(double length, int density) {
        return Math.clamp((int)Math.ceil(length * density), 1, MAX_SAMPLES);
    }

    private RgbDoorMesh() {}

    public static long currentCorrection() {
        long[] values = currentVertexCorrections();
        return values == null ? UNTESTED : values[0];
    }

    static long[] currentVertexCorrections() {
        return SCOPES.get().corrections;
    }

    public static void vanilla(RgbDoorScene.Local scene, BlockPos pos, BlockState state, BlockAndTintGetter world,
                                  BakedQuad original, QuadInstance instance, BlockQuadOutput output,
                                  float dx, float dy, float dz) {
        Scope scope = SCOPES.get();
        boolean wasBusy = scope.busy;
        long[] previous = scope.corrections;
        Patch patch = wasBusy ? new Patch() : scope.scratch;
        scope.busy = true;
        try {
            patch.read(original, instance);
            boolean projected = patch.emit(scene, pos, state, p -> {
                var tile = p.originalCorners() ? original :
                        new BakedQuad(p.cornerPoint(0), p.cornerPoint(1), p.cornerPoint(2), p.cornerPoint(3),
                                p.cornerUv(0), p.cornerUv(1), p.cornerUv(2), p.cornerUv(3),
                                original.direction(), original.materialInfo());
                var shade = new QuadInstance();
                shade.setOverlayCoords(instance.overlayCoords());
                for (int i = 0; i < 4; i++) {
                    float s = p.cornerS[i], v = p.cornerT[i];
                    shade.setColor(i, p.color(s, v));
                    shade.setLightCoords(i, p.lightmap(s, v));
                }
                scope.corrections = p.cornerLight;
                VanillaRgbLighting.applySurfaceTint(shade, world, state, pos, tile, original.direction());
                scope.corrections = null;
                output.put(dx, dy, dz, tile, shade);
            });
            if (!projected) {
                scope.corrections = NO_CHANGE;
                VanillaRgbLighting.applySurfaceTint(instance, world, state, pos, original, original.direction());
                scope.corrections = null;
                output.put(dx, dy, dz, original, instance);
            }
        } finally {
            scope.busy = wasBusy;
            scope.corrections = previous;
        }
    }

    public static void indigo(RgbDoorScene.Local scene, BlockPos pos, BlockState state, BlockAndTintGetter world,
                                 MutableQuadView original, QuadEmitter output, Vector3f offset) {
        Scope scope = SCOPES.get();
        boolean wasBusy = scope.busy;
        long[] previous = scope.corrections;
        Patch patch = wasBusy ? new Patch() : scope.scratch;
        scope.busy = true;
        try {
            patch.read(original);
            Direction face = original.cullFace() != null ? original.cullFace() : original.nominalFace();
            boolean projected = patch.emit(scene, pos, state, p -> {
                output.copyFrom(original);
                if (!p.originalCorners()) {
                    for (int i = 0; i < 4; i++) {
                        float s = p.cornerS[i], v = p.cornerT[i];
                        output.pos(i, interpolate(p.x, s, v), interpolate(p.y, s, v), interpolate(p.z, s, v))
                                .uv(i, interpolate(p.u, s, v), interpolate(p.v, s, v))
                                .color(i, p.color(s, v)).lightmap(i, p.lightmap(s, v));
                        if (p.hasNormals) output.normal(i, interpolate(p.nx, s, v), interpolate(p.ny, s, v),
                                interpolate(p.nz, s, v));
                    }
                }
                scope.corrections = p.cornerLight;
                VanillaRgbLighting.applySurfaceTint(output, world, state, pos, face);
                scope.corrections = null;
                output.translate(offset.x, offset.y, offset.z).emit();
            });
            if (!projected) {
                scope.corrections = NO_CHANGE;
                output.copyFrom(original);
                VanillaRgbLighting.applySurfaceTint(output, world, state, pos, face);
                scope.corrections = null;
                output.translate(offset.x, offset.y, offset.z).emit();
            }
        } finally {
            scope.busy = wasBusy;
            scope.corrections = previous;
        }
    }
}
