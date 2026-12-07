package dev.totem.lumen.integration;

import com.mojang.blaze3d.platform.NativeImage;
import dev.totem.lumen.mixin.LumiaSpritePixelsAccessor;
import dev.totem.lumen.world.DoorPanel;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.BlockStateModelSet;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.List;
import java.util.LinkedHashSet;

/** Native-resolution alpha masks for RGB. Only the extracting client thread reads the stitched sprites. */
public final class RgbDoorMasks {
    private static WeakReference<BlockStateModelSet> lastModels = new WeakReference<>(null);
    private static volatile Map<BlockState, Panel> panels = Map.of();

    record Frame(int width, int height, BitSet opaque, List<Edge> uvEdges) {
        Frame(int width, int height, BitSet opaque) {
            this(width, height, opaque, nativeEdges(width, height, opaque));
        }

        static Frame copy(NativeImage image, int width, int height, int frame) {
            int columns = image.getWidth() / width;
            int left = frame % columns * width, top = frame / columns * height;
            BitSet pixels = new BitSet();
            for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) {
                if ((image.getPixel(left + x, top + y) >>> 24) >= 128) pixels.set(y * width + x);
            }
            return new Frame(width, height, pixels);
        }

        static Frame copy(SpriteContents sprite) {
            var image = ((LumiaSpritePixelsAccessor)(Object)sprite).lumia$originalImage();
            int frame = sprite.isAnimated() ? sprite.getUniqueFrames().getInt(0) : 0;
            return copy(image, sprite.width(), sprite.height(), frame);
        }
    }

    record Face(LumiaPanelMasks.Triangle triangle, Frame frame) {}

    /** Coordinates along the broad panel face in block-local units. */
    public record Edge(double u0, double v0, double u1, double v1) {}
    private static final int MAX_EDGES = 256;
    private static final List<Edge> RECTANGLE = List.of(new Edge(0, 0, 1, 0), new Edge(1, 0, 1, 1),
            new Edge(0, 1, 1, 1), new Edge(0, 0, 0, 1));

    static final class Panel {
        private final Direction.Axis axis;
        private final Face[] faces;
        private final List<Edge> outline;
        Panel(Direction.Axis axis, Face[] faces) {
            this.axis = axis;
            this.faces = faces;
            this.outline = buildOutline(faces);
        }
        Face[] faces() { return faces; }
        Direction.Axis axis() { return axis; }

        boolean blocks(double x, double y, double z) {
            double u = axis == Direction.Axis.X ? z : x;
            double v = axis == Direction.Axis.Y ? z : y;
            for (Face face : faces) {
                Frame frame = face.frame;
                int pixel = face.triangle.pixel(u, v, frame.width, frame.height);
                if (pixel >= 0 && frame.opaque.get(pixel)) return true;
            }
            return false;
        }

        static Panel copy(BlockStateModel model, Direction.Axis axis, Map<SpriteContents, Frame> sprites) {
            var faces = new ArrayList<Face>();
            LumiaPanelMasks.visitPanelQuads(model, axis, quad -> {
                Frame frame = sprites.computeIfAbsent(quad.materialInfo().sprite().contents(), Frame::copy);
                LumiaPanelMasks.projectTriangles(axis, quad, triangle -> faces.add(new Face(triangle, frame)));
            });
            return faces.isEmpty() ? null : new Panel(axis, faces.toArray(Face[]::new));
        }
    }

    /** A null outline means the renderer should use its bounded sampling fallback. */
    public static List<Edge> outline(BlockState state) {
        Panel panel = panel(state);
        return panel == null ? RECTANGLE : panel.outline;
    }

    private static List<Edge> buildOutline(Face[] faces) {
        // Two fully opaque complementary triangles cover the whole panel, regardless of any other faces.
        int missingCorners = 0;
        for (var face : faces) {
            var f = face.frame;
            if (f.opaque.nextClearBit(0) < (long) f.width * f.height) continue;
            var t = face.triangle;
            int corners = corner(t.x(), t.y()) | corner(t.x() + t.ax(), t.y() + t.ay())
                    | corner(t.x() + t.bx(), t.y() + t.by());
            if (Integer.bitCount(corners) == 3) missingCorners |= 15 ^ corners;
        }
        if ((missingCorners & 9) == 9 || (missingCorners & 6) == 6) return RECTANGLE;

        var world = new LinkedHashSet<>(RECTANGLE);
        for (Face face : faces) {
            Frame f = face.frame;
            if (f.opaque.isEmpty()) continue;
            var t = face.triangle;
            add(world, t.x(), t.y(), t.x() + t.ax(), t.y() + t.ay());
            add(world, t.x(), t.y(), t.x() + t.bx(), t.y() + t.by());
            add(world, t.x() + t.ax(), t.y() + t.ay(), t.x() + t.bx(), t.y() + t.by());
            if (f.uvEdges == null || world.size() > MAX_EDGES) return null;
            if (f.uvEdges.isEmpty()) continue;
            if (Math.abs(t.au() * t.bv() - t.av() * t.bu()) < 1e-10) return null;
            // The ray tracer clamps out-of-frame UVs; unusual charts keep its bounded sampling path.
            if (!inFrame(t.u()) || !inFrame(t.v()) || !inFrame(t.u() + t.au())
                    || !inFrame(t.v() + t.av()) || !inFrame(t.u() + t.bu()) || !inFrame(t.v() + t.bv())) return null;
            for (var edge : f.uvEdges) uvEdge(world, t, edge.u0, edge.v0, edge.u1, edge.v1);
            if (world.size() > MAX_EDGES) return null;
        }
        return List.copyOf(world);
    }

    private static int corner(double u, double v) {
        int x = (int)Math.round(u), y = (int)Math.round(v);
        return x >= 0 && x <= 1 && y >= 0 && y <= 1 && Math.abs(x - u) < 1e-8 && Math.abs(y - v) < 1e-8
                ? 1 << (x + 2 * y) : 0;
    }

    /** Extract straight runs of alpha transitions once per unique stitched sprite, shared by door states. */
    private static List<Edge> nativeEdges(int w, int h, BitSet opaque) {
        if (opaque.isEmpty() || opaque.nextClearBit(0) >= (long) w * h) return List.of();
        if ((long) w * h > 1024L * 1024) return null;
        var edges = new ArrayList<Edge>();
        for (int y = 1; y < h; y++) {
            int start = -1;
            for (int x = 0; x <= w; x++) {
                boolean edge = x < w && opaque.get(y*w + x) != opaque.get((y-1)*w + x);
                if (edge && start < 0) start = x;
                if (!edge && start >= 0) {
                    edges.add(new Edge((double)start/w, (double)y/h, (double)x/w, (double)y/h));
                    start = -1;
                }
            }
            if (edges.size() > MAX_EDGES) return null;
        }
        for (int x = 1; x < w; x++) {
            int start = -1;
            for (int y = 0; y <= h; y++) {
                boolean edge = y < h && opaque.get(y*w + x) != opaque.get(y*w + x-1);
                if (edge && start < 0) start = y;
                if (!edge && start >= 0) {
                    edges.add(new Edge((double)x/w, (double)start/h, (double)x/w, (double)y/h));
                    start = -1;
                }
            }
            if (edges.size() > MAX_EDGES) return null;
        }
        return List.copyOf(edges);
    }

    private static boolean inFrame(double coordinate) { return coordinate >= -1e-6 && coordinate <= 1.000001; }

    private static void add(java.util.Set<Edge> edges, double x, double y, double u, double v) {
        if (Math.abs(x-u) + Math.abs(y-v) < 1e-9) return;
        edges.add(x < u || (x == u && y < v) ? new Edge(x, y, u, v) : new Edge(u, v, x, y));
    }

    private static void uvEdge(java.util.Set<Edge> edges, LumiaPanelMasks.Triangle tri,
                               double u, double v, double endU, double endV) {
        double det = (double)tri.au()*tri.bv() - (double)tri.av()*tri.bu();
        double s = ((u-tri.u())*tri.bv() - (v-tri.v())*tri.bu())/det;
        double t = (tri.au()*(v-tri.v()) - tri.av()*(u-tri.u()))/det;
        double ds = ((endU-u)*tri.bv() - (endV-v)*tri.bu())/det;
        double dt = (tri.au()*(endV-v) - tri.av()*(endU-u))/det;
        double lo = Math.max(0, Math.max(entry(s, ds), Math.max(entry(t, dt), entry(1-s-t, -ds-dt))));
        double hi = Math.min(1, Math.min(exit(s, ds), Math.min(exit(t, dt), exit(1-s-t, -ds-dt))));
        if (lo >= hi) return;
        double x = tri.x() + s*tri.ax() + t*tri.bx(), y = tri.y() + s*tri.ay() + t*tri.by();
        double dx = ds*tri.ax() + dt*tri.bx(), dy = ds*tri.ay() + dt*tri.by();
        add(edges, x + lo*dx, y + lo*dy, x + hi*dx, y + hi*dy);
    }

    private static double entry(double a, double d) {
        if (Math.abs(d) < 1e-12) return a < -1e-8 ? Double.POSITIVE_INFINITY : Double.NEGATIVE_INFINITY;
        return d > 0 ? -a/d : Double.NEGATIVE_INFINITY;
    }

    private static double exit(double a, double d) { return d < -1e-12 ? -a/d : Double.POSITIVE_INFINITY; }

    private RgbDoorMasks() {}

    /** Publish before RGB extraction. A new model set changes the visual lighting even in an unchanged world. */
    public static boolean refresh() {
        var models = Minecraft.getInstance().getModelManager().getBlockStateModelSet();
        if (models == null || models == lastModels.get()) return false;
        var next = new IdentityHashMap<BlockState, Panel>();
        var sprites = new IdentityHashMap<SpriteContents, Frame>();
        var axes = new EnumMap<Direction.Axis, Map<BlockStateModel, Panel>>(Direction.Axis.class);
        for (var block : BuiltInRegistries.BLOCK) {
            if (!(block instanceof DoorBlock || block instanceof TrapDoorBlock)) continue;
            for (var state : block.getStateDefinition().getPossibleStates()) {
                var axis = DoorPanel.face(state).getAxis();
                var byModel = axes.computeIfAbsent(axis, unused -> new IdentityHashMap<>());
                var model = models.get(state);
                if (model == null) continue;
                var panel = byModel.computeIfAbsent(model, key -> Panel.copy(key, axis, sprites));
                if (panel != null) next.put(state, panel);
            }
        }
        panels = next;
        lastModels = new WeakReference<>(models);
        return true;
    }

    static Panel panel(BlockState state) {
        return panels.get(state);
    }

    /** The caller supplies the hit in block-local coordinates. Unknown panel geometry blocks light. */
    public static boolean blocks(BlockState state, double x, double y, double z) {
        Panel panel = panel(state);
        return panel == null || panel.blocks(x, y, z);
    }
}
