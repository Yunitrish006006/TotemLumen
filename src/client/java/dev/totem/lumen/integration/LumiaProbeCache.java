package dev.totem.lumen.integration;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.pipeline.*;
import com.mojang.renderpearl.api.textures.*;
import dev.totem.lumen.render.LumiaPlacementMask;
import dev.totem.lumen.render.LumiaProbePlanes;
import dev.totem.lumen.render.LumiaVoxelAtlas;
import dev.totem.lumen.render.LumiaEmitterMasks;
import dev.totem.lumen.render.RasterLightingVolume;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

import java.util.Optional;

/** Caches canonical samples, before per-receiver clipping and bilinear reconstruction. */
final class LumiaProbeCache {
    static final BindGroupLayout READ = BindGroupLayout.builder()
            .withUniform("LumiaProbes", UniformType.COMBINED_IMAGE_SAMPLER).build();
    private static final RenderPipeline DETAILED = pipeline(false), SIMPLE = pipeline(true);
    private final LumiaProbePlanes planes = new LumiaProbePlanes();
    private final LumiaPlacementMask[] masks = new LumiaPlacementMask[LumiaProbePlanes.SLOTS];
    private final NativeImage[] maskPixels = new NativeImage[LumiaProbePlanes.SLOTS];
    private int pendingMasks;
    private final Vector4f previousSky = new Vector4f();
    private final Vector3f previousSun = new Vector3f();
    private RasterLightingVolume previousVolume;
    private GpuTexture texture;
    private GpuTextureView view;
    private CompiledRenderPipeline previousPipeline;
    private boolean dirty = true, simple;

    private static RenderPipeline pipeline(boolean simple) {
        var builder = RenderPipeline.builder()
                .withLocation(Identifier.fromNamespaceAndPath("totem-lumen", "pipeline/lumia_probe" + (simple ? "_simple" : "")))
                .withVertexShader(RenderPipelines.TRACY_BLIT.getShaders().get(ShaderType.VERTEX))
                .withFragmentShader(Identifier.fromNamespaceAndPath("totem-lumen", "core/lumia_probe"))
                .withBindGroupLayout(LumiaScene.layout())
                .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
                .withColorTargetState(new ColorTargetState(Optional.empty(), GpuFormat.RGBA32_FLOAT, ColorTargetState.WRITE_ALL));
        if (simple) builder.withShaderDefine("LUMIA_SIMPLE_BLOCK_SHAPES");
        return builder.build();
    }

    static RenderPipeline pipelineFor(boolean simple) { return simple ? SIMPLE : DETAILED; }
    GpuTextureView view() { return view; }

    void prepare(RasterLightingVolume volume, Vector3f offset, Matrix4f rotation, Matrix4f directions,
                 Vector4f sky, Vector4f sun, boolean simpleShapes, boolean sceneChanged, boolean atlasChanged, LumiaVoxelAtlas atlas) {
        // The negative third row of the view matrix is camera forward in world space.
        boolean moved = planes.update(volume, offset.x, offset.y, offset.z,
                -rotation.m02(), -rotation.m12(), -rotation.m22());
        for (int i = 0; i < 4; i++) {
            if (dirty || moved || previousVolume != volume || atlasChanged || masks[i] == null) {
                if (masks[i] == null) masks[i] = new LumiaPlacementMask();
                if (masks[i].update(planes.planes[i], planes.baseX[i], planes.baseZ[i], volume, atlas)) {
                    pendingMasks |= 1 << i;
                }
            }
            directions.set(1, i, planes.planes[i]);
            directions.set(2, i, planes.baseX[i]);
            directions.set(3, i, planes.baseZ[i]);
        }
        dirty |= moved || sceneChanged || previousVolume != volume || simple != simpleShapes
                || !previousSky.equals(sky) || !previousSun.equals(sun.x, sun.y, sun.z);
        previousVolume = volume;
        previousSky.set(sky);
        previousSun.set(sun.x, sun.y, sun.z);
        simple = simpleShapes;
    }

    void draw(GpuDevice gpu, GpuTexture lights) {
        if (texture == null) {
            // Direct samples occupy x=0..128; ambient samples occupy x=130..138.
            texture = gpu.createTexture("Lumia daylight probes", GpuTexture.USAGE_RENDER_ATTACHMENT | GpuTexture.USAGE_TEXTURE_BINDING,
                    GpuFormat.RGBA32_FLOAT, 139, 520, 1, 1);
            view = gpu.createTextureView(texture);
        }
        var pipeline = RenderSystem.getCompiledPipeline(pipelineFor(simple));
        if (!dirty && previousPipeline == pipeline) return;
        var encoder = gpu.createCommandEncoder();
        for (int i = 0; i < masks.length; i++) {
            if ((pendingMasks & (1 << i)) == 0) continue;
            int size = LumiaPlacementMask.SIZE;
            if (maskPixels[i] == null) maskPixels[i] = new NativeImage(size, size, false);
            for (int y = 0; y < size; y++) for (int x = 0; x < size; x++) {
                maskPixels[i].setPixelABGR(x, y, masks[i].texel(x, y));
            }
            encoder.writeToTexture(lights, maskPixels[i], 0, 0, RasterLightingVolume.SIDE + size * i, 1 + LumiaEmitterMasks.HEIGHT);
        }
        try (var pass = encoder.createRenderPass(() -> "Lumia daylight probes", view, Optional.empty())) {
            pass.setPipeline(pipeline);
            LumiaScene.bind(pass);
            pass.draw(3, 1, 0, 0);
        }
        encoder.submit();
        pendingMasks = 0;
        previousPipeline = pipeline;
        dirty = false;
    }

    void invalidate() { dirty = true; }

    void close() {
        if (view != null) view.close();
        if (texture != null) texture.close();
        view = null;
        texture = null;
        for (int i = 0; i < masks.length; i++) {
            if (maskPixels[i] != null) maskPixels[i].close();
            maskPixels[i] = null;
            masks[i] = null;
        }
        pendingMasks = 0;
        previousVolume = null;
        previousPipeline = null;
        planes.update(null, 0, 0, 0, 0, 0, 0);
        dirty = true;
    }
}
