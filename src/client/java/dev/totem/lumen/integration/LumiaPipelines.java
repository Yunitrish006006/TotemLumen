package dev.totem.lumen.integration;

import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.CompareOp;
import com.mojang.renderpearl.api.pipeline.PolygonMode;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.ShaderType;
import com.mojang.renderpearl.api.vertex.VertexFormat;
import dev.totem.lumen.render.RendererSettings;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.ShaderDefines;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.CardinalLighting;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Retains the native draw ABI, including blend targets, OIT defines, depth and instancing. */
public final class LumiaPipelines extends RenderPipeline {
    public static final CardinalLighting NEUTRAL_CARDINAL = new CardinalLighting(1, 1, 1, 1, 1, 1);
    private static final Identifier TERRAIN = Identifier.withDefaultNamespace("core/terrain");
    private static final Identifier LUMIA_TERRAIN = Identifier.fromNamespaceAndPath("totem-lumen", "core/lumia_terrain");

    private static final Identifier DEPTH = Identifier.fromNamespaceAndPath("totem-lumen", "core/lumia_solid_depth");
    private static final Identifier NATIVE_LIGHT = Identifier.fromNamespaceAndPath("totem-lumen", "core/lumia_native_light");
    private static final ShaderDefines MASK_LIGHT = ShaderDefines.builder().define("LUMIA_NATIVE_LIGHT").build();

    private static final int LOW_DAYLIGHT = 1;
    private static final int NO_LOCAL_LIGHTS = 2;
    private static final int NO_REFLECTIONS = 4;

    private static final int SIMPLE_BLOCK_SHAPES = 8;

    static final int NO_ACTORS = 16;
    static final int DENSE_ACTORS = 32;
    static final int DENSE_QUAD_THRESHOLD = 256;

    static boolean solidTerrain(RenderPipeline source) {
        return source == ChunkSectionLayer.SOLID.pipeline(false) || source == ChunkSectionLayer.SOLID.pipeline(true);
    }

    static int qualityFlags(RendererSettings.Quality shadows, RendererSettings.LocalLightQuality localLights,
                            boolean reflections, boolean detailedBlockShapes) {
        return (shadows == RendererSettings.Quality.LOW ? LOW_DAYLIGHT : 0)
                | (localLights == RendererSettings.LocalLightQuality.OFF ? NO_LOCAL_LIGHTS : 0)
                | (reflections ? 0 : NO_REFLECTIONS)
                | (detailedBlockShapes ? 0 : SIMPLE_BLOCK_SHAPES);
    }

    static int currentQualityFlags() {
        return qualityFlags(RendererSettings.shadowQuality(), RendererSettings.localLightQuality(),
                RendererSettings.reflectionsEnabled(), RendererSettings.detailedBlockShapes());
    }

    private record Key(RenderPipeline source, Identifier shaders, boolean translucent, int quality) {}
    private static final Map<Key, RenderPipeline> VARIANTS = new ConcurrentHashMap<>();
    private static final ShaderDefines TRANSLUCENT = ShaderDefines.builder().define("LUMIA_TRANSLUCENT").build();

    private static boolean nativeTerrain(RenderPipeline source) {
        return TERRAIN.equals(source.getShaders().get(ShaderType.VERTEX))
                && TERRAIN.equals(source.getShaders().get(ShaderType.FRAGMENT));
    }

    /** Only native pipelines installed by this device's shader reload can be selected for drawing. */
    static List<RenderPipeline> preparationVariants(Iterable<RenderPipeline> nativePipelines, int quality) {
        var variants = new LinkedHashSet<RenderPipeline>();
        for (var source : nativePipelines) {
            if (source instanceof LumiaPipelines) continue;
            var variant = drawVariant(source, quality);
            if (variant == source) continue;
            variants.add(variant);
            if (variant.getShaderDefines().flags().contains("LUMIA_PROBE_READ"))
                variants.add(LumiaProbeCache.pipelineFor((quality & SIMPLE_BLOCK_SHAPES) != 0));
            if (nativeTerrain(source)) {
                var fallback = nativeGlassFallback(source);
                if (fallback != source) variants.add(fallback);
            }
            if (supportsDepthPrepass(source)) variants.add(depthPrepass(source));
        }
        return List.copyOf(variants);
    }

    private static boolean translucentColor(RenderPipeline source) {
        if (!nativeTerrain(source) || source.getPolygonMode() == PolygonMode.WIREFRAME
                || source.getShaderDefines().flags().contains("OIT_ALPHA_ONLY")) return false;
        var layer = ChunkSectionLayer.TRANSLUCENT;
        return source == layer.pipeline(false) || source == layer.pipeline(true)
                || source.getShaderDefines().flags().contains("OIT_ACCUMULATE");
    }

    static List<RenderPipeline> actorPreparationVariants(Iterable<RenderPipeline> sources, int quality, int firstMode) {
        var variants = new LinkedHashSet<RenderPipeline>();
        for (int mode : new int[]{firstMode, firstMode == NO_ACTORS ? DENSE_ACTORS : NO_ACTORS}) {
            for (var source : sources) {
                if (solidTerrain(source)) variants.add(terrainVariant(source, false, quality | mode));
                else if (mode == NO_ACTORS && translucentColor(source))
                    variants.add(terrainVariant(source, true, quality | mode));
            }
        }
        return List.copyOf(variants);
    }

    static RenderPipeline drawVariant(RenderPipeline source, int quality) {
        if (nativeTerrain(source)) {
            if (source.getPolygonMode() == PolygonMode.WIREFRAME) return nativeGlassFallback(source);
            for (var layer : ChunkSectionLayer.values()) {
                if (source == layer.pipeline(false) || source == layer.pipeline(true))
                    return terrainVariant(source, layer.translucent(), quality);
            }
            // OIT overrides the regular translucent terrain draw's pipeline.
            var flags = source.getShaderDefines().flags();
            if (flags.contains("OIT_ALPHA_ONLY") || flags.contains("OIT_ACCUMULATE"))
                return terrainVariant(source, true, quality);
            return source;
        }
        return LumiaActors.variant(source, quality);
    }

    public static boolean supportsDepthPrepass(RenderPipeline source) {
        if (source != ChunkSectionLayer.SOLID.pipeline(false) && source != ChunkSectionLayer.SOLID.pipeline(true)) return false;
        var depth = source.getDepthStencilState();
        return depth != null && depth.writeDepth()
                && (depth.depthTest() == CompareOp.LESS_THAN_OR_EQUAL
                || depth.depthTest() == CompareOp.GREATER_THAN_OR_EQUAL);
    }

    public static RenderPipeline depthPrepass(RenderPipeline source) {
        return variant(source, DEPTH, false, 0);
    }

    public static RenderPipeline nativeGlassFallback(RenderPipeline source) {
        if (!nativeTerrain(source) || source.getShaderDefines().flags().contains("OIT_ALPHA_ONLY")) return source;
        return variant(source, NATIVE_LIGHT, false, 0);
    }

    public static RenderPipeline terrainVariant(RenderPipeline source, boolean translucent) {
        int quality = currentQualityFlags();
        int mode = LumiaScene.actorVariant();
        if (mode != 0 && (!translucent && solidTerrain(source)
                || mode == NO_ACTORS && translucent && translucentColor(source))) {
            var specialized = terrainVariant(source, translucent, quality | mode);
            if (LumiaPreparation.installed(specialized)) return specialized;
        }
        return terrainVariant(source, translucent, quality);
    }

    static RenderPipeline terrainVariant(RenderPipeline source, boolean translucent, int quality) {
        // OIT depth/transmittance and accumulation must use identical glass coverage.
        if (!nativeTerrain(source)) return source;
        return variant(source, LUMIA_TERRAIN, translucent, quality);
    }

    public static RenderPipeline variant(RenderPipeline source, Identifier shaders, boolean translucent) {
        return variant(source, shaders, translucent, currentQualityFlags());
    }

    static RenderPipeline variant(RenderPipeline source, Identifier shaders, boolean translucent, int quality) {
        return VARIANTS.computeIfAbsent(new Key(source, shaders, translucent, quality),
                key -> new LumiaPipelines(key.source(), key.shaders(), key.translucent(), key.quality()));
    }

    private static ShaderDefines defines(RenderPipeline source, Identifier shaders, boolean translucent, int quality) {
        var nativeDefines = source.getShaderDefines();
        if (shaders.equals(NATIVE_LIGHT) || shaders.equals(DEPTH)) return nativeDefines.withOverrides(MASK_LIGHT);
        var defines = translucent ? nativeDefines.withOverrides(TRANSLUCENT) : nativeDefines;
        boolean probes = readsProbes(source, shaders, quality);
        if (quality == 0 && !probes) return defines;
        var flags = ShaderDefines.builder();
        if ((quality & NO_ACTORS) != 0) flags.define("LUMIA_NO_ACTORS");
        if ((quality & DENSE_ACTORS) != 0) flags.define("LUMIA_DENSE_ACTORS", DENSE_QUAD_THRESHOLD);
        if (probes) flags.define("LUMIA_PROBE_READ");
        if ((quality & LOW_DAYLIGHT) != 0) flags.define("LUMIA_LOW_DAYLIGHT");
        if ((quality & NO_LOCAL_LIGHTS) != 0) flags.define("LUMIA_NO_LOCAL_LIGHTS");
        if ((quality & NO_REFLECTIONS) != 0) flags.define("LUMIA_NO_REFLECTIONS");
        if ((quality & SIMPLE_BLOCK_SHAPES) != 0) flags.define("LUMIA_SIMPLE_BLOCK_SHAPES");
        return defines.withOverrides(flags.build());
    }

    private LumiaPipelines(RenderPipeline source, Identifier shaders, boolean translucent, int quality) {
        super(Identifier.fromNamespaceAndPath("totem-lumen", "lumia/" + shaders.getPath() + "/"
                        + source.getLocation().getNamespace() + "/" + source.getLocation().getPath()
                        + (translucent ? "/translucent" : "/solid") + (quality == 0 ? "" : "/q" + quality)),
                shaders.equals(NATIVE_LIGHT) ? Map.of(ShaderType.VERTEX, LUMIA_TERRAIN, ShaderType.FRAGMENT, TERRAIN)
                        : Map.of(ShaderType.VERTEX, shaders.equals(DEPTH) ? LUMIA_TERRAIN : shaders, ShaderType.FRAGMENT, shaders),
                defines(source, shaders, translucent, quality),
                layouts(source, shaders, translucent, quality), shaders.equals(DEPTH)
                        ? source.getColorTargetStates().stream().map(target -> new ColorTargetState(Optional.empty(),
                                target.format(), ColorTargetState.WRITE_NONE)).toArray(ColorTargetState[]::new)
                        : source.getColorTargetStates().toArray(ColorTargetState[]::new),
                source.getDepthStencilState(), source.getPolygonMode(), source.isCull(),
                source.getVertexFormatBindings().toArray(VertexFormat[]::new),
                source.getPrimitiveTopology(), source.pushConstantSize(), source.getSortKey());
    }

    private static boolean readsProbes(RenderPipeline source, Identifier shaders, int quality) {
        return shaders.equals(LUMIA_TERRAIN) && (quality & LOW_DAYLIGHT) == 0
                && !source.getShaderDefines().flags().contains("OIT_ALPHA_ONLY");
    }

    private static List<BindGroupLayout> layouts(RenderPipeline source, Identifier shaders, boolean translucent, int quality) {
        if (shaders.equals(NATIVE_LIGHT) || shaders.equals(DEPTH)) return source.getBindGroupLayouts();
        var layouts = new ArrayList<>(source.getBindGroupLayouts());
        layouts.add(LumiaScene.layout());
        if (readsProbes(source, shaders, quality)) layouts.add(LumiaProbeCache.READ);
        if (translucent && shaders.equals(LUMIA_TERRAIN) && !source.getShaderDefines().flags().contains("OIT_ALPHA_ONLY")) {
            layouts.add(LumiaGlassBackground.layout());
        }
        return layouts;
    }
}
