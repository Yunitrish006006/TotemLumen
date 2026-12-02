package dev.totem.lumen.profile.lumia;

import dev.totem.lumen.integration.*;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.totem.lumen.render.RendererSettings;
import it.unimi.dsi.fastutil.floats.FloatArrayList;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.texture.UvMapping;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Each deferred material submission retains its actor until vanilla has built this frame's mesh. */
public final class LumiaEntityGeometry {
    public static final int MAX_QUADS = 2048;
    private static final List<EntityRenderState> nearest = new ArrayList<>(LumiaActorAtlas.MAX_ACTORS);
    private static final Actor[] actors = new Actor[LumiaActorAtlas.MAX_ACTORS];
    private static Actor current;

    private LumiaEntityGeometry() {}

    public static void select(List<EntityRenderState> states) {
        nearest.clear();
        Arrays.fill(actors, null);
        current = null;
        if (!RendererSettings.lumiaEnabled() || !RendererSettings.entityRayTracingEnabled()) return;
        for (var state : states) {
            if (!(state instanceof LivingEntityRenderState living) || state.isInvisible || living.isInvisibleToPlayer
                    || living instanceof AvatarRenderState avatar && avatar.isSpectator
                    || state.distanceToCameraSq > 32 * 32) continue;
            int i = 0;
            while (i < nearest.size() && nearest.get(i).distanceToCameraSq <= state.distanceToCameraSq) i++;
            if (i == LumiaActorAtlas.MAX_ACTORS) continue;
            if (nearest.size() == LumiaActorAtlas.MAX_ACTORS) nearest.removeLast();
            nearest.add(i, state);
        }
    }

    public static List<EntityRenderState> selectedStates() {
        return List.copyOf(nearest);
    }

    public static boolean beginActor(EntityRenderState state, double renderX, double renderY, double renderZ) {
        int index = nearest.indexOf(state);
        if (index < 0) return false;
        actors[index] = current = new Actor((float) renderX, (float) renderY, (float) renderZ);
        return true;
    }

    public static boolean capturing() { return current != null; }

    public static void endActor() { current = null; }

    public static UvMapping captureMapping(UvMapping original) {
        return new CaptureMapping(current, original);
    }

    public static void captureItem(PoseStack poseStack, List<BakedQuad> quads) {
        var pose = poseStack.last().pose();
        var point = new Vector3f();
        for (var quad : quads) {
            if (current.incomplete) return;
            for (int vertex = 0; vertex < BakedQuad.VERTEX_COUNT; vertex++) {
                pose.transformPosition(quad.position(vertex), point);
                current.add(point.x, point.y, point.z);
            }
        }
    }

    static Actor snapshot(EntityRenderState state) {
        int index = nearest.indexOf(state);
        if (index < 0) return null;
        var actor = actors[index];
        if (actor == null || actor.incomplete || actor.positions.isEmpty() || actor.positions.size() % 12 != 0) return null;
        return actor;
    }

    static final class Actor {
        float minX = Float.POSITIVE_INFINITY, minY = Float.POSITIVE_INFINITY, minZ = Float.POSITIVE_INFINITY;
        float maxX = Float.NEGATIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY, maxZ = Float.NEGATIVE_INFINITY;
        final float x, y, z;
        final FloatArrayList positions = new FloatArrayList();
        boolean incomplete;

        Actor(float x, float y, float z) {
            this.x = x;
            this.y = y;
            this.z = z;
        }

        int quadCount() { return positions.size() / 12; }

        float get(int coordinate) { return positions.getFloat(coordinate); }

        void add(float vx, float vy, float vz) {
            if (incomplete) return;
            if (positions.size() >= MAX_QUADS * 12 || !Float.isFinite(vx) || !Float.isFinite(vy) || !Float.isFinite(vz)) {
                incomplete = true;
                return;
            }
            // Vanilla model and item vertices already contain the camera-relative dispatcher placement.
            vx -= x;
            vy -= y;
            vz -= z;
            minX = Math.min(minX, vx);
            minY = Math.min(minY, vy);
            minZ = Math.min(minZ, vz);
            maxX = Math.max(maxX, vx);
            maxY = Math.max(maxY, vy);
            maxZ = Math.max(maxZ, vz);
            positions.add(vx);
            positions.add(vy);
            positions.add(vz);
        }
    }

    private record CaptureMapping(Actor actor, UvMapping original) implements UvMapping {
        public float getU(float u) { return original == null ? u : original.getU(u); }
        public float getV(float v) { return original == null ? v : original.getV(v); }

        @Override
        public VertexConsumer wrap(VertexConsumer delegate) {
            return new CapturedVertices(actor, original == null ? delegate : original.wrap(delegate));
        }
    }

    /** Observe the positions generated by vanilla after setupAnim, forwarding every native attribute. */
    private record CapturedVertices(Actor actor, VertexConsumer delegate) implements VertexConsumer {
        @Override
        public void addVertex(float x, float y, float z, int color, float u, float v, int overlay,
                              int light, float nx, float ny, float nz) {
            actor.add(x, y, z);
            delegate.addVertex(x, y, z, color, u, v, overlay, light, nx, ny, nz);
        }
        public VertexConsumer addVertex(float x, float y, float z) {
            actor.add(x, y, z);
            delegate.addVertex(x, y, z);
            return this;
        }
        public VertexConsumer setColor(int r, int g, int b, int a) { delegate.setColor(r, g, b, a); return this; }
        public VertexConsumer setColor(int color) { delegate.setColor(color); return this; }
        public VertexConsumer setUv(float u, float v) { delegate.setUv(u, v); return this; }
        public VertexConsumer setUv1(int u, int v) { delegate.setUv1(u, v); return this; }
        public VertexConsumer setUv2(int u, int v) { delegate.setUv2(u, v); return this; }
        public VertexConsumer setUv3(float u, float v) { delegate.setUv3(u, v); return this; }
        public VertexConsumer setNormal(float x, float y, float z) { delegate.setNormal(x, y, z); return this; }
        public VertexConsumer setLineWidth(float width) { delegate.setLineWidth(width); return this; }
    }
}
