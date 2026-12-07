package dev.totem.lumen.integration;

import net.fabricmc.fabric.api.client.renderer.v1.Renderer;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadView;
import net.fabricmc.fabric.api.client.renderer.v1.model.FabricBlockStateModel;
import net.fabricmc.fabric.api.client.renderer.v1.sprite.FabricTextureAtlas;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.BlockStateModelSet;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/** Frozen textured surfaces of one model or pose. Only capture methods touch Minecraft's live resources. */
public final class RgbMaterialGeometry {
    private static final double EPS = 1e-9;
    private static final int MAX_OUTLINE = 256;
    private static final int MAX_MODEL_KEYS = 8192;
    private static WeakReference<BlockStateModelSet> lastModels = new WeakReference<>(null);
    private static final Map<ModelKey, RgbMaterialGeometry> models = new HashMap<>();
    private static final Map<SpriteContents, RgbDoorMasks.Frame> frames = new IdentityHashMap<>();

    private static final AABB UNIT = new AABB(0, 0, 0, 1, 1, 1);
    private final AABB bounds;
    private final AABB envelope;
    private final List<Triangle> triangles;
    private final List<AABB> boxes;
    private final List<Edge> outline;
    private final Direction slabFace;
    private final RgbDoorMasks.Panel slabMask;
    private final int hash;

    private static final RgbDoorMasks.Frame OPAQUE = new RgbDoorMasks.Frame(1, 1, BitSet.valueOf(new long[]{1}));

    private record ModelKey(BlockState state, Object geometryKey) {}

    public record Edge(double x0, double y0, double z0, double x1, double y1, double z1) {}

    record Vertex(Vec3 p, double u, double v) {}

    private RgbMaterialGeometry(AABB bounds, List<Triangle> triangles, List<AABB> boxes, List<Edge> outline) {
        this.bounds = bounds;
        this.envelope = UNIT.minmax(bounds);
        this.triangles = triangles;
        this.boxes = boxes;
        this.outline = outline;
        this.slabFace = slabFace(bounds);
        this.slabMask = slabFace == null ? null : slabMask(triangles, bounds, slabFace);
        this.hash = 31 * (31 * bounds.hashCode() + triangles.hashCode()) + boxes.hashCode();
    }

    @Override public int hashCode() { return hash; }

    @Override public boolean equals(Object other) {
        return this == other || (other instanceof RgbMaterialGeometry g && hash == g.hash && bounds.equals(g.bounds)
                && boxes.equals(g.boxes) && triangles.equals(g.triangles) && java.util.Objects.equals(outline, g.outline));
    }

    public AABB bounds() { return bounds; }
    public AABB envelope() { return envelope; }

    /** Only complete, axis-aligned door slabs have the old continuous cutout columns. */
    public RgbDoorMasks.Panel slabMask(Direction face) { return face == slabFace ? slabMask : null; }

    private static Direction slabFace(AABB bounds) {
        for (Direction face : Direction.values()) {
            var axis = face.getAxis();
            boolean high = face.getAxisDirection() == Direction.AxisDirection.POSITIVE;
            double start = high ? 13./16 : 0, end = start + 3./16;
            if (near(bounds.minX, axis == Direction.Axis.X ? start : 0)
                    && near(bounds.minY, axis == Direction.Axis.Y ? start : 0)
                    && near(bounds.minZ, axis == Direction.Axis.Z ? start : 0)
                    && near(bounds.maxX, axis == Direction.Axis.X ? end : 1)
                    && near(bounds.maxY, axis == Direction.Axis.Y ? end : 1)
                    && near(bounds.maxZ, axis == Direction.Axis.Z ? end : 1)) return face;
        }
        return null;
    }

    private static boolean near(double a, double b) { return Math.abs(a-b) <= 1e-6; }

    private static RgbDoorMasks.Panel slabMask(List<Triangle> triangles, AABB bounds, Direction face) {
        var axis = face.getAxis();
        int[] missing = new int[2];
        var faces = new ArrayList<RgbDoorMasks.Face>();
        for (Triangle triangle : triangles) {
            Vec3 p = triangle.p.p, q = p.add(triangle.a), r = p.add(triangle.b);
            boolean boundary = false;
            for (var dir : Direction.values()) {
                var a = dir.getAxis();
                double plane = dir.getAxisDirection() == Direction.AxisDirection.NEGATIVE ? bounds.min(a) : bounds.max(a);
                if (!near(p.get(a), plane) || !near(q.get(a), plane) || !near(r.get(a), plane)) continue;
                boundary = true;
                if (a == axis) {
                    double px = axis == Direction.Axis.X ? p.z : p.x, py = axis == Direction.Axis.Y ? p.z : p.y;
                    double qx = axis == Direction.Axis.X ? q.z : q.x, qy = axis == Direction.Axis.Y ? q.z : q.y;
                    double rx = axis == Direction.Axis.X ? r.z : r.x, ry = axis == Direction.Axis.Y ? r.z : r.y;
                    float ax = (float)(qx-px), ay = (float)(qy-py), bx = (float)(rx-px), by = (float)(ry-py);
                    int corners = cornerBit(px,py) | cornerBit(qx,qy) | cornerBit(rx,ry);
                    if (Integer.bitCount(corners) == 3) missing[dir == face ? 0 : 1] |= 15 ^ corners;
                    var projected = new LumiaPanelMasks.Triangle((float)px, (float)py, ax, ay, bx, by, ax*by-bx*ay,
                            (float)triangle.p.u, (float)triangle.p.v, (float)triangle.au, (float)triangle.av,
                            (float)triangle.bu, (float)triangle.bv);
                    faces.add(new RgbDoorMasks.Face(projected, triangle.frame == null ? OPAQUE : triangle.frame));
                }
                break;
            }
            if (!boundary) return null;
        }
        for (int bits : missing) if ((bits & 9) != 9 && (bits & 6) != 6) return null;
        return new RgbDoorMasks.Panel(axis, faces.toArray(RgbDoorMasks.Face[]::new));
    }

    private static int cornerBit(double x, double y) {
        if ((!near(x,0) && !near(x,1)) || (!near(y,0) && !near(y,1))) return 0;
        return 1 << ((near(x,1) ? 1 : 0) + (near(y,1) ? 2 : 0));
    }

    /** Null means the contour exceeds the projection budget and needs the bounded sampling path. */
    public List<Edge> outline() { return outline; }

    public static boolean refresh() {
        var current = Minecraft.getInstance().getModelManager().getBlockStateModelSet();
        if (lastModels.get() == current) return false;
        models.clear();
        frames.clear();
        lastModels = new WeakReference<>(current);
        return true;
    }

    public static RgbMaterialGeometry capture(BlockState state, BlockPos pos) {
        return capture(state, pos, pos);
    }

    /** Moving block renderers can seed their original variant at a different position from the current neighbors. */
    public static RgbMaterialGeometry capture(BlockState state, BlockPos contextPos, BlockPos seedPos) {
        var minecraft = Minecraft.getInstance();
        var level = minecraft.level;
        if (level == null) return null;
        refresh();
        var model = (FabricBlockStateModel) minecraft.getModelManager().getBlockStateModelSet().get(state);
        if (model == null) return null;
        long seed = state.getSeed(seedPos);
        var random = RandomSource.create(seed);
        Object identity = model.createGeometryKey(level, contextPos, state, random);
        ModelKey key = identity == null ? null : new ModelKey(state, identity);
        if (key != null && models.containsKey(key)) return models.get(key);
        random.setSeed(seed);
        var builder = new Builder();
        var emitter = Renderer.get().quadEmitter(quad -> captureQuad(builder, quad));
        model.emitQuads(emitter, level, contextPos, state, random, direction -> false);
        var result = builder.finish();
        if (key != null) {
            if (models.size() >= MAX_MODEL_KEYS) models.clear();
            models.put(key, result);
        }
        return result;
    }

    private static void captureQuad(Builder builder, QuadView quad) {
        var texture = Minecraft.getInstance().getTextureManager().getTexture(quad.atlas().getTextureLocation());
        TextureAtlasSprite sprite = texture instanceof TextureAtlas atlas
                ? ((FabricTextureAtlas) (Object) atlas).spriteFinder().find(quad) : null;
        Vertex[] vertices = new Vertex[4];
        for (int i = 0; i < 4; i++) {
            double u = sprite == null ? 0 : (quad.u(i) - sprite.getU0()) / (sprite.getU1() - sprite.getU0());
            double v = sprite == null ? 0 : (quad.v(i) - sprite.getV0()) / (sprite.getV1() - sprite.getV0());
            vertices[i] = new Vertex(new Vec3(quad.x(i), quad.y(i), quad.z(i)), u, v);
        }
        builder.quad(vertices, frame(sprite == null ? null : sprite.contents()));
    }

    private static RgbDoorMasks.Frame frame(SpriteContents sprite) {
        return sprite == null ? null : frames.computeIfAbsent(sprite, RgbDoorMasks.Frame::copy);
    }

    /** Posed block-entity quads use object-local positions and sprite-local normalized UVs. */
    public static RgbMaterialGeometry fromQuads(float[] xyz, float[] uv, List<SpriteContents> sprites) {
        if (xyz.length != 12L * sprites.size() || uv.length != 8L * sprites.size())
            throw new IllegalArgumentException("Expected four positions and sprite UVs per material");
        var builder = new Builder();
        for (int q = 0; q < sprites.size(); q++) {
            var vertices = new Vertex[4];
            for (int i = 0; i < 4; i++) {
                int vertex = q * 4 + i;
                vertices[i] = new Vertex(new Vec3(xyz[vertex*3], xyz[vertex*3+1], xyz[vertex*3+2]),
                        uv[vertex*2], uv[vertex*2+1]);
            }
            builder.quad(vertices, frame(sprites.get(q)));
        }
        return builder.finish();
    }

    /** Opaque current-pose outline for special renderers that do not publish textured quads. */
    public static RgbMaterialGeometry boxes(VoxelShape shape) {
        if (shape.isEmpty()) return null;
        var boxes = List.copyOf(shape.toAabbs());
        var edges = new Outline();
        for (var b : boxes) {
            for (int corner = 0; corner < 8; corner++) {
                var p = corner(b, corner);
                for (int axis = 1; axis <= 4; axis *= 2) {
                    if ((corner & axis) == 0) edges.add(p, corner(b, corner | axis));
                }
            }
        }
        return new RgbMaterialGeometry(shape.bounds(), List.of(), boxes, edges.finish());
    }

    private static Vec3 corner(AABB b, int i) {
        return new Vec3((i & 1) == 0 ? b.minX : b.maxX, (i & 2) == 0 ? b.minY : b.maxY,
                (i & 4) == 0 ? b.minZ : b.maxZ);
    }

    public boolean blocks(double sx, double sy, double sz, double ex, double ey, double ez) {
        if (!intersectsBounds(bounds, sx, sy, sz, ex, ey, ez)) return false;
        return blocksWithinBounds(sx, sy, sz, ex, ey, ez);
    }

    boolean blocksWithinBounds(double sx, double sy, double sz, double ex, double ey, double ez) {
        for (var box : boxes) if (intersectsBounds(box, sx, sy, sz, ex, ey, ez)) return true;
        for (var t : triangles) if (t.hits(sx, sy, sz, ex-sx, ey-sy, ez-sz)) return true;
        return false;
    }

    public static boolean intersectsBounds(AABB b, double sx, double sy, double sz, double ex, double ey, double ez) {
        double dx = ex-sx, dy = ey-sy, dz = ez-sz;
        if ((dx == 0 && (sx < b.minX || sx > b.maxX)) || (dy == 0 && (sy < b.minY || sy > b.maxY))
                || (dz == 0 && (sz < b.minZ || sz > b.maxZ))) return false;
        double lo = EPS, hi = 1-EPS;
        if (dx != 0) {
            lo = Math.max(lo, ((dx > 0 ? b.minX : b.maxX)-sx)/dx);
            hi = Math.min(hi, ((dx > 0 ? b.maxX : b.minX)-sx)/dx);
        }
        if (dy != 0) {
            lo = Math.max(lo, ((dy > 0 ? b.minY : b.maxY)-sy)/dy);
            hi = Math.min(hi, ((dy > 0 ? b.maxY : b.minY)-sy)/dy);
        }
        if (dz != 0) {
            lo = Math.max(lo, ((dz > 0 ? b.minZ : b.maxZ)-sz)/dz);
            hi = Math.min(hi, ((dz > 0 ? b.maxZ : b.minZ)-sz)/dz);
        }
        return lo <= hi;
    }

    /** Builder data is discarded at publication. Shared masks retain only their copied texels. */
    static final class Builder {
        private final List<Triangle> triangles = new ArrayList<>();
        private final Outline outline = new Outline();
        private AABB bounds;

        void quad(Vertex[] v, RgbDoorMasks.Frame material) {
            for (var vertex : v) {
                var p = vertex.p;
                bounds = bounds == null ? new AABB(p, p) : bounds.minmax(new AABB(p, p));
            }
            if (material != null && material.opaque().isEmpty()) return;
            for (int i = 0; i < 4; i++) outline.add(v[i].p, v[(i+1)%4].p);
            Triangle first = Triangle.create(v[0], v[1], v[2], material);
            Triangle second = Triangle.create(v[0], v[2], v[3], material);
            if (first != null && second != null && (first.normal.dot(second.normal) <= 0
                    || first.normal.cross(second.normal).lengthSqr() > 1e-14 * first.normal.lengthSqr() * second.normal.lengthSqr())) {
                // A folded or concave quad can cast a silhouette along Minecraft's native diagonal.
                outline.add(v[0].p, v[2].p);
            }
            add(first);
            add(second);
        }

        private void add(Triangle triangle) {
            if (triangle == null) return;
            triangles.add(triangle);
            triangle.addTransitions(outline);
        }

        RgbMaterialGeometry finish() {
            return bounds == null ? null : new RgbMaterialGeometry(bounds, List.copyOf(triangles), List.of(), outline.finish());
        }
    }

    private record Triangle(Vertex p, Vec3 a, Vec3 b, Vec3 normal, Vec3 baryA, Vec3 baryB,
                            double au, double av, double bu, double bv, RgbDoorMasks.Frame frame) {
        static Triangle create(Vertex p, Vertex q, Vertex r, RgbDoorMasks.Frame frame) {
            Vec3 a = q.p.subtract(p.p), b = r.p.subtract(p.p), n = a.cross(b);
            double area = n.lengthSqr();
            if (area < 1e-18) return null;
            return new Triangle(p, a, b, n, b.cross(n).scale(1/area), n.cross(a).scale(1/area),
                    q.u-p.u, q.v-p.v, r.u-p.u, r.v-p.v, frame);
        }

        boolean hits(double sx, double sy, double sz, double dx, double dy, double dz) {
            double denom = normal.x*dx + normal.y*dy + normal.z*dz;
            if (Math.abs(denom) < 1e-14) return false;
            double x = sx-p.p.x, y = sy-p.p.y, z = sz-p.p.z;
            double t = -(normal.x*x + normal.y*y + normal.z*z)/denom;
            if (t <= EPS || t >= 1-EPS) return false;
            x += t*dx; y += t*dy; z += t*dz;
            double s = baryA.x*x + baryA.y*y + baryA.z*z;
            double r = baryB.x*x + baryB.y*y + baryB.z*z;
            if (s < -EPS || r < -EPS || s+r > 1+EPS) return false;
            if (frame == null) return true;
            int col = Math.clamp((int)((p.u + au*s + bu*r) * frame.width()), 0, frame.width()-1);
            int row = Math.clamp((int)((p.v + av*s + bv*r) * frame.height()), 0, frame.height()-1);
            return frame.opaque().get(row * frame.width() + col);
        }

        private Vec3 point(double s, double r) {
            return new Vec3(p.p.x + a.x*s + b.x*r, p.p.y + a.y*s + b.y*r, p.p.z + a.z*s + b.z*r);
        }

        void addTransitions(Outline outline) {
            if (frame == null || outline.full || (frame.uvEdges() != null && frame.uvEdges().isEmpty())) return;
            double det = au*bv-av*bu;
            if (frame.uvEdges() == null || Math.abs(det) < EPS ||
                    !inSprite(p.u,p.v) || !inSprite(p.u+au,p.v+av) || !inSprite(p.u+bu,p.v+bv)) {
                outline.full = true;
                return;
            }
            for (var edge : frame.uvEdges()) {
                double u = edge.u0()-p.u, v = edge.v0()-p.v, du = edge.u1()-edge.u0(), dv = edge.v1()-edge.v0();
                double s = (u*bv-v*bu)/det, r = (au*v-av*u)/det;
                double ds = (du*bv-dv*bu)/det, dr = (au*dv-av*du)/det;
                // Clip each UV contour against all three sides of the barycentric triangle.
                double lo = Math.max(0, Math.max(enter(s,ds), Math.max(enter(r,dr), enter(1-s-r,-ds-dr))));
                double hi = Math.min(1, Math.min(leave(s,ds), Math.min(leave(r,dr), leave(1-s-r,-ds-dr))));
                if (hi > lo + EPS) outline.add(point(s+ds*lo, r+dr*lo), point(s+ds*hi,r+dr*hi));
                if (outline.full) return;
            }
        }

        private static boolean inSprite(double u, double v) {
            return u >= -1e-6 && u <= 1.000001 && v >= -1e-6 && v <= 1.000001;
        }

        private static double enter(double a, double d) {
            if (Math.abs(d) < 1e-12) return a < -EPS ? Double.POSITIVE_INFINITY : Double.NEGATIVE_INFINITY;
            return d > 0 ? -a/d : Double.NEGATIVE_INFINITY;
        }

        private static double leave(double a, double d) { return d < -1e-12 ? -a/d : Double.POSITIVE_INFINITY; }
    }

    private static final class Outline {
        private final LinkedHashSet<Edge> edges = new LinkedHashSet<>();
        private boolean full;

        void add(Vec3 a, Vec3 b) {
            if (full || a.distanceToSqr(b) < 1e-18) return;
            if (a.x > b.x || (a.x == b.x && (a.y > b.y || (a.y == b.y && a.z > b.z)))) {
                Vec3 swap = a; a = b; b = swap;
            }
            edges.add(new Edge(a.x, a.y, a.z, b.x, b.y, b.z));
            full = edges.size() > MAX_OUTLINE;
        }

        List<Edge> finish() { return full ? null : List.copyOf(edges); }
    }
}
