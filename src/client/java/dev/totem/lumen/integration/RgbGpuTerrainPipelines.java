package dev.totem.lumen.integration;

import com.mojang.blaze3d.pipeline.PipelineCache;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.ShaderType;
import com.mojang.renderpearl.api.vertex.VertexFormat;
import dev.totem.lumen.render.ProfilePreparation.Status;
import net.minecraft.resources.Identifier;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Native terrain draw variants that read the packed RGBA field in the vertex shader. */
public final class RgbGpuTerrainPipelines extends RenderPipeline {
    private static final Identifier NATIVE_TERRAIN = Identifier.withDefaultNamespace("core/terrain");
    private static final Identifier RGB_VERTEX = Identifier.fromNamespaceAndPath("totem-lumen", "core/rgb_gpu_terrain");
    private static final Map<RenderPipeline, RenderPipeline> VARIANTS = new ConcurrentHashMap<>();
    private static final CachedPipelinePreparation PREPARATION = new CachedPipelinePreparation("RGB GPU terrain");

    private RgbGpuTerrainPipelines(RenderPipeline source) {
        super(Identifier.fromNamespaceAndPath("totem-lumen", "rgb_gpu/" + source.getLocation().getNamespace()
                        + "/" + source.getLocation().getPath()),
                Map.of(ShaderType.VERTEX, RGB_VERTEX, ShaderType.FRAGMENT, NATIVE_TERRAIN),
                source.getShaderDefines(), layouts(source),
                source.getColorTargetStates().toArray(com.mojang.renderpearl.api.pipeline.ColorTargetState[]::new),
                source.getDepthStencilState(), source.getPolygonMode(), source.isCull(),
                source.getVertexFormatBindings().toArray(VertexFormat[]::new), source.getPrimitiveTopology(),
                source.pushConstantSize(), source.getSortKey());
    }

    private static java.util.List<com.mojang.renderpearl.api.pipeline.BindGroupLayout> layouts(RenderPipeline source) {
        var layouts = new ArrayList<>(source.getBindGroupLayouts());
        layouts.add(RgbGpuLightAtlas.layout());
        return layouts;
    }

    public static boolean supports(RenderPipeline source) {
        return source != null && NATIVE_TERRAIN.equals(source.getShaders().get(ShaderType.VERTEX))
                && NATIVE_TERRAIN.equals(source.getShaders().get(ShaderType.FRAGMENT));
    }

    public static RenderPipeline variant(RenderPipeline source) {
        return supports(source) ? VARIANTS.computeIfAbsent(source, RgbGpuTerrainPipelines::new) : source;
    }

    public static boolean installed(RenderPipeline source) {
        return supports(source) && PREPARATION.installed(variant(source));
    }

    public static boolean ready() {
        return PREPARATION.status() == Status.READY;
    }

    /** Standard single- and multi-draw variants must all be installed before activating GPU terrain. */
    public static boolean readyForStandardTerrain() {
        if (!ready()) return false;
        for (var layer : ChunkSectionLayer.values()) {
            if (!installed(layer.pipeline(false)) || !installed(layer.pipeline(true))) return false;
        }
        return true;
    }

    public static void tick(boolean enabled) {
        PREPARATION.tick(enabled, nativePipelines -> {
            var result = new LinkedHashSet<RenderPipeline>();
            for (var layer : ChunkSectionLayer.values()) {
                for (boolean multi : new boolean[]{false, true}) {
                    RenderPipeline source = layer.pipeline(multi);
                    if (supports(source)) result.add(variant(source));
                }
            }
            for (RenderPipeline pipeline : nativePipelines) {
                if (supports(pipeline)) result.add(variant(pipeline));
            }
            return result;
        });
    }

    public static void replaceCache(PipelineCache cache) {
        PREPARATION.replaceCache(cache);
    }

    public static void invalidate() {
        PREPARATION.invalidate();
    }
}
