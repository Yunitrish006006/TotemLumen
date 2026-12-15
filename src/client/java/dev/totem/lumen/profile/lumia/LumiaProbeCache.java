package dev.totem.lumen.profile.lumia;

import dev.totem.lumen.integration.*;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.pipeline.*;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.textures.*;
import dev.totem.lumen.render.LumiaProbePlanes;
import dev.totem.lumen.render.LumiaProbeUpdate;
import dev.totem.lumen.render.RasterLightingVolume;
import dev.totem.lumen.render.RendererSettings;
import net.minecraft.client.renderer.pipeline.RenderPipelines;
import net.minecraft.resources.Identifier;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

import java.util.Optional;

/** Caches canonical samples, before per-receiver clipping and bilinear reconstruction. */
final class LumiaProbeCache {
    static final BindGroupLayout READ = BindGroupLayout.builder()
            .withUniform("LumiaProbes", UniformType.COMBINED_IMAGE_SAMPLER).build();
    static final RenderPassLayout PROBE_LAYOUT =
            RenderPassLayout.simple("Lumia daylight probes", GpuFormat.RGBA32_FLOAT);
    private static final RenderPipeline DETAILED = pipeline(false), SIMPLE = pipeline(true);
    private final LumiaProbePlanes planes = new LumiaProbePlanes();
    // Retain the original full-atlas shader pass for paired developer measurements.
    private static final boolean FULL_REFRESH = Boolean.getBoolean("totem.lumen.lumia.fullProbeRefresh");
    private static long updatedTexels, referenceTexels;
    private final LumiaProbeUpdate.Published published = new LumiaProbeUpdate.Published();
    private final Vector4f previousSky = new Vector4f();
    private final Vector3f previousSun = new Vector3f();
    private RasterLightingVolume previousVolume, editedFrom;
    private GpuTexture texture, spareTexture;
    private GpuTextureView view, spareView;
    private CompiledRenderPipeline previousPipeline;
    private boolean dirty = true, moved, simple;

    private static RenderPipeline pipeline(boolean simple) {
        var builder = RenderPipeline.builder()
                .withLocation(Identifier.fromNamespaceAndPath("totem-lumen", "pipeline/lumia_probe" + (simple ? "_simple" : "")))
                .withVertexShader(RenderPipelines.TRACY_BLIT.getShaders().get(ShaderType.VERTEX))
                .withFragmentShader(Identifier.fromNamespaceAndPath("totem-lumen", "core/lumia_probe"))
                .withBindGroupLayout(LumiaScene.layout())
                .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
                .withColorTargetState(new ColorTargetState(Optional.empty(), ColorTargetState.WRITE_ALL));
        if (simple) builder.withShaderDefine("LUMIA_SIMPLE_BLOCK_SHAPES");
        return builder.build();
    }

    static RenderPipeline pipelineFor(boolean simple) { return simple ? SIMPLE : DETAILED; }
    GpuTextureView view() { return view; }

    // 將相機方向、水面與光照視窗轉成探針平面的位置。平面移動後，同一張貼圖的格點會代表不同的世界座標。
    boolean preparePlanes(RasterLightingVolume volume, Vector3f offset, Matrix4f rotation, Matrix4f directions,
                          boolean simpleShapes, boolean sceneChanged, boolean residentEdit) {
        // The negative third row of the view matrix is camera forward in world space.
        double lookX = -rotation.m02(), lookY = -rotation.m12(), lookZ = -rotation.m22();
        float waterKey = RendererSettings.lumiaWaterLighting()
                ? LumiaWaterPlanes.select(volume, offset.x, offset.y, offset.z, lookX, lookZ) : 0f;
        moved |= planes.update(volume, offset.x, offset.y, offset.z, lookX, lookY, lookZ, waterKey,
                waterKey == 0 ? 0 : LumiaWaterPlanes.selectedQuads());
        for (int i = 0; i < 4; i++) {
            directions.set(1, i, planes.planes[i]);
            directions.set(2, i, planes.baseX[i]);
            directions.set(3, i, planes.baseZ[i]);
        }
        editedFrom = residentEdit && previousVolume != null && previousVolume.epoch == volume.epoch
                && previousVolume != volume && !moved ? previousVolume : null;
        dirty |= sceneChanged || (previousVolume != volume && editedFrom == null) || simple != simpleShapes;
        previousVolume = volume;
        simple = simpleShapes;
        return moved || dirty || editedFrom != null;
    }

    void updateLighting(Vector4f sky, Vector4f sun) {
        dirty |= !previousSky.equals(sky) || !previousSun.equals(sun.x, sun.y, sun.z);
        previousSky.set(sky);
        previousSun.set(sun.x, sun.y, sun.z);
    }

    static long updatedTexels() { return updatedTexels; }
    static long referenceTexels() { return referenceTexels; }

    private static GpuTexture createAtlas(GpuDevice gpu) {
        return gpu.createTexture("Lumia daylight probes", GpuTexture.USAGE_RENDER_ATTACHMENT
                        | GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_COPY_SRC | GpuTexture.USAGE_COPY_DST,
                GpuFormat.RGBA32_FLOAT, 260, 520, 1, 1);
    }

    void draw(GpuDevice gpu, Matrix4f orbit) {
        if (!LumiaPreparation.installed(pipelineFor(simple), PROBE_LAYOUT.subpass(0))) return;
        if (texture == null) {
            texture = createAtlas(gpu);
            view = gpu.createTextureView(texture);
        }
        var pipeline = RenderSystem.getCompiledPipeline(pipelineFor(simple), PROBE_LAYOUT.subpass(0));
        boolean full = dirty || previousPipeline != pipeline;
        if (!full && !moved && editedFrom == null) return;
        long activeSamples = 0;
        for (float key : planes.planes) if (key != 0) activeSamples += LumiaProbeUpdate.SAMPLES_PER_PLANE;
        referenceTexels += activeSamples;
        if (full || FULL_REFRESH) {
            var encoder = gpu.createCommandEncoder();
            try (var pass = encoder.createRenderPass(() -> "Lumia daylight probes", PROBE_LAYOUT, view, Optional.empty())) {
                pass.setPipeline(pipeline);
                LumiaScene.bind(pass);
                pass.draw(3, 1, 0, 0);
            }
            encoder.submit();
            updatedTexels += activeSamples;
        } else if (editedFrom != null) {
            drawChanges(gpu, pipeline, new LumiaProbeUpdate(editedFrom, previousVolume, planes, orbit));
        } else {
            drawChanges(gpu, pipeline, new LumiaProbeUpdate(published, planes));
        }
        editedFrom = null;
        published.record(planes);
        previousPipeline = pipeline;
        dirty = moved = false;
    }

    private void drawChanges(GpuDevice gpu, CompiledRenderPipeline pipeline, LumiaProbeUpdate update) {
        if (update.copies.isEmpty() && update.redraws.isEmpty()) return;
        var encoder = gpu.createCommandEncoder();
        if (update.swapAtlas) {
            if (spareTexture == null) {
                spareTexture = createAtlas(gpu);
                spareView = gpu.createTextureView(spareTexture);
            }
            for (var copy : update.copies) {
                var r = copy.destination();
                encoder.copyTextureToTexture(texture, spareTexture, 0, r.x(), r.y(), copy.sourceX(), copy.sourceY(),
                        r.width(), r.height());
            }
        }
        if (!update.redraws.isEmpty()) {
            var target = update.swapAtlas ? spareView : view;
            try (var pass = encoder.createRenderPass(() -> "Lumia daylight probe strips", PROBE_LAYOUT, target, Optional.empty())) {
                pass.setPipeline(pipeline);
                LumiaScene.bind(pass);
                for (var r : update.redraws) {
                    pass.enableScissor(r.x(), r.y(), r.width(), r.height());
                    pass.draw(3, 1, 0, 0);
                    updatedTexels += (long) r.width() * r.height();
                }
            }
        }
        encoder.submit();
        if (update.swapAtlas) {
            var oldTexture = texture;
            texture = spareTexture;
            spareTexture = oldTexture;
            var oldView = view;
            view = spareView;
            spareView = oldView;
        }
    }

    void invalidate() { dirty = true; }

    void close() {
        LumiaWaterPlanes.clear();
        if (spareView != null) spareView.close();
        if (spareTexture != null) spareTexture.close();
        spareTexture = null;
        spareView = null;
        if (view != null) view.close();
        if (texture != null) texture.close();
        view = null;
        texture = null;
        previousVolume = null;
        editedFrom = null;
        previousPipeline = null;
        planes.update(null, 0, 0, 0, 0, 0, 0);
        dirty = true;
    }
}
