package dev.totem.lumen.profile.lumia;

import dev.totem.lumen.integration.*;

import dev.totem.lumen.profile.lumia.LumiaPipelines;
import dev.totem.lumen.profile.lumia.LumiaProbeCache;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.device.HintsAndWorkarounds;
import com.mojang.renderpearl.api.device.DeviceFeatures;
import com.mojang.renderpearl.api.device.DeviceInfo;
import com.mojang.renderpearl.api.device.DeviceType;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.ShaderSource;
import com.mojang.renderpearl.api.pipeline.ShaderType;
import com.mojang.renderpearl.api.device.DeviceLimits;
import com.mojang.renderpearl.api.pipeline.RenderPassLayout;
import com.mojang.renderpearl.frontend.shaders.PipelineValidator;
import com.mojang.renderpearl.frontend.shaders.SPIRVModule;
import com.mojang.blaze3d.pipeline.PipelineCache;
import com.mojang.blaze3d.pipeline.PipelineBuilder;
import dev.totem.lumen.render.RendererSettings;
import net.minecraft.client.renderer.pipeline.RenderPipelines;
import net.minecraft.client.renderer.ShaderManager;
import net.minecraft.client.renderer.state.OptionsRenderState;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.RenderPassLayouts;
import net.minecraft.client.renderer.oit.OitStage;
import net.minecraft.client.renderer.pipeline.variant.TextRenderPipelineVariant;
import net.minecraft.client.CloudStatus;
import net.minecraft.resources.Identifier;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/** Runs the game's shaderc compiler, SPIR-V reflection and RenderPearl pipeline linker without a GPU. */
public final class LumiaPipelineVerifier {
    private LumiaPipelineVerifier() {}

    public static void main(String[] args) throws Exception {
        LumiaMixinVerifier.verify();
        LumiaPanelMaskVerifier.verify();
        LumiaPreparationVerifier.verify();
        verifyTextSelection();
        var device = frontendOnlyDevice();
        var candidates = nativePipelines();
        Set<String> shaderFamilies = new LinkedHashSet<>();
        var failed = new ArrayList<String>();
        int defaults = LumiaPipelines.qualityFlags(RendererSettings.Quality.BALANCED,
                RendererSettings.LocalLightQuality.FULL, true, true);
        int low = LumiaPipelines.qualityFlags(RendererSettings.Quality.LOW,
                RendererSettings.LocalLightQuality.OFF, false, true);
        int simple = LumiaPipelines.qualityFlags(RendererSettings.Quality.BALANCED,
                RendererSettings.LocalLightQuality.FULL, true, false);
        Set<String> lowDefines = Set.of("LUMIA_LOW_DAYLIGHT", "LUMIA_NO_LOCAL_LIGHTS", "LUMIA_NO_REFLECTIONS");
        int compiled = 0;
        try (var assets = new Assets(); var builder = new PipelineBuilder(device)) {
            for (var pipeline : java.util.List.of(LumiaProbeCache.pipelineFor(false), LumiaProbeCache.pipelineFor(true))) {
                var pending = builder.compilePipeline(pipeline, LumiaProbeCache.PROBE_LAYOUT.subpass(0), assets, Runnable::run).join();
                if (pending == CompiledRenderPipeline.Pending.NULL)
                    throw new AssertionError("Unable to link " + pipeline.getLocation());
                pending.finishCompile();
            }
            for (var candidate : candidates) {
                var nativePipeline = candidate.pipeline();
                var variants = new LinkedHashSet<RenderPipeline>();
                var standard = LumiaPipelines.drawVariant(nativePipeline, defaults);
                var reduced = LumiaPipelines.drawVariant(nativePipeline, low);
                var simpleShapes = LumiaPipelines.drawVariant(nativePipeline, simple);
                var fallback = LumiaPipelines.nativeGlassFallback(nativePipeline);
                if (nativePipeline.getPolygonMode() == com.mojang.renderpearl.api.pipeline.PolygonMode.WIREFRAME
                        && LumiaPipelines.nativeTerrain(nativePipeline)) {
                    if (standard != fallback || reduced != fallback ||
                            standard.getPolygonMode() != com.mojang.renderpearl.api.pipeline.PolygonMode.WIREFRAME)
                        throw new AssertionError("Missing masked wireframe " + nativePipeline.getLocation());
                } else if (standard != nativePipeline) {
                    String shapeDefine = "LUMIA_SIMPLE_BLOCK_SHAPES";
                    if (simpleShapes.getLocation().equals(standard.getLocation())
                            || !simpleShapes.getShaderDefines().flags().contains(shapeDefine)
                            || !java.util.Collections.disjoint(simpleShapes.getShaderDefines().flags(), lowDefines)
                            || reduced.getShaderDefines().flags().contains(shapeDefine)
                            || standard.getShaderDefines().flags().contains(shapeDefine)
                            || fallback.getShaderDefines().flags().contains(shapeDefine)
                            || simpleShapes != LumiaPipelines.drawVariant(nativePipeline, simple)) {
                        throw new AssertionError("Incorrect Lumia block shape variant for " + nativePipeline.getLocation());
                    }
                    if (standard.getLocation().equals(reduced.getLocation())
                            || !reduced.getShaderDefines().flags().containsAll(lowDefines)
                            || !java.util.Collections.disjoint(standard.getShaderDefines().flags(), lowDefines)
                            || standard != LumiaPipelines.drawVariant(nativePipeline, defaults)) {
                        throw new AssertionError("Incorrect Lumia quality variant for " + nativePipeline.getLocation());
                    }
                }
                if (!java.util.Collections.disjoint(fallback.getShaderDefines().flags(), lowDefines))
                    throw new AssertionError("Quality flags leaked into native fallback " + fallback.getLocation());
                if (LumiaPipelines.supportsDepthPrepass(nativePipeline)) {
                    var depth = LumiaPipelines.depthPrepass(nativePipeline);
                    if (depth.getColorTargetStates().stream().anyMatch(target -> target.writeMask() != 0))
                        throw new AssertionError("Depth pass wrote colour");
                    variants.add(depth);
                }
                if (LumiaPipelines.solidTerrain(nativePipeline)) {
                    variants.addAll(LumiaPipelines.actorPreparationVariants(java.util.List.of(nativePipeline), defaults, LumiaPipelines.NO_ACTORS));
                    variants.addAll(LumiaPipelines.actorPreparationVariants(java.util.List.of(nativePipeline), simple, LumiaPipelines.DENSE_ACTORS));
                }
                variants.add(standard);
                variants.add(reduced);
                variants.add(simpleShapes);
                variants.add(fallback);
                variants.remove(nativePipeline);
                for (var pipeline : variants) {
                    var pending = builder.compilePipeline(pipeline, candidate.subpass(), assets, Runnable::run).join();
                    if (pending == CompiledRenderPipeline.Pending.NULL) {
                        failed.add(pipeline.getLocation() + " " + pipeline.getShaderDefines());
                        continue;
                    }
                    pending.finishCompile(); // releases the intermediate SPIR-V modules
                    shaderFamilies.add(pipeline.getShaders().get(ShaderType.FRAGMENT).getPath());
                    compiled++;
                }
            }
        }
        if (!failed.isEmpty()) throw new AssertionError("Could not link Lumia pipelines " + failed);
        if (!shaderFamilies.containsAll(Set.of("core/lumia_terrain", "core/lumia_entity", "core/lumia_item",
                "core/lumia_block", "core/lumia_particle", "core/lumia_leash", "core/lumia_text", "core/lumia_clouds"))) {
            throw new AssertionError("Missing Lumia shader family in " + shaderFamilies);
        }
        System.out.println("Linked " + compiled + " Lumia pipeline variants across " + shaderFamilies);
    }

    private static void verifyTextSelection() {
        for (var variant : TextRenderPipelineVariant.values()) {
            var source = RenderPipelines.text(new RenderPipelines.TextParameters(variant, null));
            boolean selected = LumiaActors.variant(source, 0) != source;
            if (selected != variant.affectedByFogAndLight()) {
                throw new AssertionError("Incorrect Lumia text selection for " + variant.name());
            }
        }
    }

    /** Enumerate Mojang's own precompile matrix and the explicitly drawn wireframe variants. */
    private static Set<PipelineCache.Key> nativePipelines() {
        var candidates = new LinkedHashSet<PipelineCache.Key>();
        RenderPipelines.staticPipelinesToPrecompile().forEach(candidates::add);
        for (boolean transparency : new boolean[]{false, true}) {
            for (boolean fog : new boolean[]{false, true}) {
                for (boolean multi : new boolean[]{false, true}) {
                    var options = new OptionsRenderState();
                    options.improvedTransparency = transparency;
                    options.improvedFog = fog;
                    options.cloudStatus = CloudStatus.FANCY;
                    RenderPipelines.dynamicPipelinesToPrecompile(
                            new ShaderManager.PipelineCompilationContext(options, multi)).forEach(candidates::add);
                    for (var layer : ChunkSectionLayer.values()) {
                        var pipeline = layer.pipeline(multi, fog, fog, true, null, false);
                        candidates.add(new PipelineCache.Key(pipeline, RenderPassLayouts.COLOR_DEPTH.subpass(0)));
                    }
                }
            }
        }
        // Water-mask variants are resolved at draw time and need shader/interface validation too.
        for (boolean multi : new boolean[]{false, true}) {
            for (var stage : OitStage.values()) {
                var pipeline = ChunkSectionLayer.TRANSLUCENT.pipeline(multi, true, true, false, stage, true);
                candidates.add(new PipelineCache.Key(pipeline, stage.subpass()));
            }
            var pipeline = ChunkSectionLayer.TRANSLUCENT.pipeline(multi, true, true, false, null, true);
            candidates.add(new PipelineCache.Key(pipeline, RenderPassLayouts.COLOR_DEPTH.subpass(0)));
        }
        return candidates;
    }

    // The real frontend performs SPIR-V reflection and interface validation before calling
    // the backend. Run those same validations, but stop before any GPU allocation.
    private static GpuDevice frontendOnlyDevice() throws ReflectiveOperationException {
        var features = new DeviceFeatures(false, true, true, true, true, true, true, true, true);
        var limits = new DeviceLimits(16, 256, 16384, 1L << 32, 65535, 65535, 1 << 27);
        var info = new DeviceInfo("Lumia verification", "", "", true, "Vulkan", 1, limits,
                features, Set.of(), new HintsAndWorkarounds(false, false, false, false), DeviceType.CPU);
        var device = (GpuDevice) Proxy.newProxyInstance(GpuDevice.class.getClassLoader(),
                new Class<?>[]{GpuDevice.class}, (proxy, method, arguments) -> switch (method.getName()) {
                    case "getDeviceInfo" -> info;
                    case "createSpvModule" -> {
                        var bytes = (java.nio.ByteBuffer) arguments[1];
                        var type = (ShaderType) arguments[2];
                        PipelineValidator.validateSPIRV((String) arguments[0], bytes, type);
                        yield new SPIRVModule((String) arguments[0], bytes, type, (String) arguments[3]);
                    }
                    case "compilePipeline" -> {
                        PipelineValidator.validatePipelineCreateInfo(info,
                                (CompiledRenderPipeline.CreateInfo) arguments[0]);
                        yield (CompiledRenderPipeline.Pending) () -> null;
                    }
                    default -> throw new UnsupportedOperationException(method.toString());
                });
        var field = RenderSystem.class.getDeclaredField("DEVICE");
        field.setAccessible(true);
        field.set(null, device);
        return device;
    }

    private static final class Assets implements ShaderSource {
        private final Map<Identifier, CachedIncludeSource> includes = new HashMap<>();

        @Override
        public String getShader(Identifier id, ShaderType type) {
            return read(id.withPath("shaders/" + id.getPath() + type.getExtension()));
        }

        @Override
        public CachedIncludeSource getInclude(Identifier id) {
            return includes.computeIfAbsent(id, key -> {
                String source = read(key.withPrefix("shaders/include/"));
                return source == null ? null : CachedIncludeSource.create(key, source);
            });
        }

        private static String read(Identifier file) {
            String path = "/assets/" + file.getNamespace() + "/" + file.getPath();
            try (var stream = LumiaPipelineVerifier.class.getResourceAsStream(path)) {
                return stream == null ? null : new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new UncheckedIOException(path, e);
            }
        }

        @Override
        public void close() {
            includes.values().forEach(CachedIncludeSource::close);
        }
    }
}
