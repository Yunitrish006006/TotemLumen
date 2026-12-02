package dev.totem.lumen.profile.lumia;

import dev.totem.lumen.integration.*;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import dev.totem.lumen.gpu.PosedQuadBvh;
import dev.totem.lumen.render.RasterLightingVolume;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.entity.state.SheepRenderState;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.List;

/** Current-frame model faces in volume coordinates. Each actor's enclosing box accelerates ray rejection. */
final class LumiaActorAtlas {
    static final int MAX_ACTORS = 4;
    private static final int QUADS_PER_ROW = 128;
    private static final int WIDTH = QUADS_PER_ROW * 4;
    private static final int HEIGHT = Math.ceilDiv(MAX_ACTORS * (4 * LumiaEntityGeometry.MAX_QUADS
            + PosedQuadBvh.nodeTexels(LumiaEntityGeometry.MAX_QUADS)), WIDTH);
    private static final int BYTES_PER_TEXEL = 4 * Float.BYTES;

    private final PosedQuadBvh[] trees = new PosedQuadBvh[MAX_ACTORS];
    private final int[] endQuads = new int[MAX_ACTORS];
    private int actorVariant;
    private GpuTexture texture;
    private GpuTextureView view;
    private ByteBuffer vertices;

    void allocate(GpuDevice gpu) {
        texture = gpu.createTexture("Lumia posed entity quads", GpuTexture.USAGE_TEXTURE_BINDING
                | GpuTexture.USAGE_COPY_DST, GpuFormat.RGBA32_FLOAT, WIDTH, HEIGHT, 1, 1);
        view = gpu.createTextureView(texture);
        vertices = MemoryUtil.memCalloc(WIDTH * HEIGHT * BYTES_PER_TEXEL);
    }

    int actorVariant() { return actorVariant; }

    GpuTextureView view() { return view; }

    // 將實體頂點轉到體素視窗的相對座標，並附上各實體的包圍範圍與頂點索引。陰影射線可先篩掉碰不到的實體。
    GpuBufferSlice upload(GpuDevice gpu, List<EntityRenderState> states, RasterLightingVolume volume, float skyTop) {
        var centers = new Matrix4f().zero();
        var inverseRadii = new Matrix4f().zero();
        vertices.clear();
        int count = 0;
        int quads = 0;
        int maxQuads = 0;
        for (var state : states) {
            var mesh = LumiaEntityGeometry.snapshot(state);
            if (mesh == null || mesh.quadCount() > LumiaEntityGeometry.MAX_QUADS) continue;
            float x = (float) (state.x - volume.x);
            float y = (float) (state.y - volume.y);
            float z = (float) (state.z - volume.z);
            int end = mesh.quadCount() * 12;
            for (int i = 0; i < end; i += 3) {
                vertices.putFloat(x + mesh.get(i)).putFloat(y + mesh.get(i + 1))
                        .putFloat(z + mesh.get(i + 2)).putFloat(0);
            }
            quads += mesh.quadCount();
            maxQuads = Math.max(maxQuads, mesh.quadCount());
            endQuads[count] = quads;
            int tint = state instanceof LivingEntityRenderState living && living.hasRedOverlay ? 0xce5252
                    : state instanceof LivingEntityRenderState living && living.isFullyFrozen ? 0xb7d9e8
                    : state instanceof SheepRenderState sheep && !sheep.isSheared ? sheep.getWoolColor() : 0x93887d;
            centers.setColumn(count, new Vector4f(
                    x + (mesh.minX + mesh.maxX) * .5f,
                    y + (mesh.minY + mesh.maxY) * .5f,
                    z + (mesh.minZ + mesh.maxZ) * .5f, tint & 0xffffff));
            // A small pad keeps paper-thin faces hittable at parallel AABB boundaries.
            inverseRadii.setColumn(count, new Vector4f(inverseRadius(mesh.maxX - mesh.minX),
                    inverseRadius(mesh.maxY - mesh.minY), inverseRadius(mesh.maxZ - mesh.minZ), quads));
            if (++count == MAX_ACTORS) break;
        }
        actorVariant = LumiaPreparation.actorMode(maxQuads);
        if (quads > 0) {
            int usedTexels = 4 * quads;
            int first = 0;
            for (int actor = 0; actorVariant == LumiaPipelines.DENSE_ACTORS && actor < count; actor++) {
                int size = endQuads[actor] - first;
                if (size > LumiaPipelines.DENSE_QUAD_THRESHOLD) {
                    if (trees[actor] == null) trees[actor] = new PosedQuadBvh();
                    usedTexels = trees[actor].refit(vertices, first, size, usedTexels);
                }
                first = endQuads[actor];
            }
            int rows = Math.ceilDiv(usedTexels, WIDTH);
            vertices.position(0).limit(rows * WIDTH * BYTES_PER_TEXEL);
            var encoder = gpu.createCommandEncoder();
            encoder.writeToTexture(texture, vertices, 0, 0, 0, 0, WIDTH, rows);
            encoder.submit();
        }
        return RenderSystem.getDynamicUniforms().writeTransform(centers, new Vector4f(count, skyTop, 0, 0),
                new Vector3f(), inverseRadii);
    }

    private static float inverseRadius(double extent) {
        return 1f / ((float) extent * .5f + .001f);
    }

    void close() {
        if (view != null) view.close();
        if (texture != null) texture.close();
        if (vertices != null) MemoryUtil.memFree(vertices);
        view = null;
        texture = null;
        vertices = null;
    }
}
