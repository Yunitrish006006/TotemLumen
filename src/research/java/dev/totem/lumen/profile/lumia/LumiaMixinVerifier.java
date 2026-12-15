package dev.totem.lumen.profile.lumia;

import dev.totem.lumen.integration.*;

import dev.totem.lumen.profile.lumia.LumiaGlassDemand;
import dev.totem.lumen.profile.lumia.LumiaWaterPlanes;
import dev.totem.lumen.profile.lumia.LumiaGlassShaders;


import com.google.gson.JsonParser;
import com.mojang.blaze3d.pipeline.PipelineCache;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.pipeline.PipelineBuilder;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.RenderPassLayout;
import com.mojang.blaze3d.pipeline.PipelineCache.Key;
import com.mojang.blaze3d.pipeline.ShaderSource;
import dev.totem.lumen.mixin.LumiaCloudDrawMixin;
import dev.totem.lumen.mixin.LumiaWeatherDrawMixin;
import net.minecraft.client.renderer.CloudRenderer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.ShaderManager;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.WeatherEffectRenderer;
import net.minecraft.client.renderer.block.FluidRenderer;
import net.minecraft.client.renderer.blockentity.AbstractSignRenderer;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import net.minecraft.client.renderer.feature.QuadParticleFeatureRenderer;
import net.minecraft.client.renderer.feature.ShadowFeatureRenderer;
import net.minecraft.client.renderer.rendertype.PreparedRenderType;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.io.InputStreamReader;
import java.lang.invoke.MethodType;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** Checks the native draw boundaries and call sites used by the Lumia client mixins. */
final class LumiaMixinVerifier {
    private LumiaMixinVerifier() {}

    private static void verifyFluidFaces() throws Exception {
        var tesselate = method(FluidRenderer.class, "tesselate");
        var events = new java.util.ArrayList<String>();
        for (var instruction : tesselate.instructions) {
            if (!(instruction instanceof MethodInsnNode call)) continue;
            if (call.owner.equals("java/lang/Math") && call.name.equals("round")
                    && call.desc.equals("(F)I")) events.add("shade");
            if (call.owner.equals("net/minecraft/client/renderer/block/FluidRenderer") && call.name.equals("addFace")
                    && call.desc.equals("(Lnet/minecraft/client/renderer/chunk/ChunkSectionLayer;"
                            + "Lnet/minecraft/client/renderer/block/FluidRenderer$Output;FFFLorg/joml/Vector3fc;FF"
                            + "Lorg/joml/Vector3fc;FFLorg/joml/Vector3fc;FFLorg/joml/Vector3fc;FF"
                            + "IIILnet/minecraft/core/Direction;Z)V"))
                events.add("face");
        }
        if (!events.equals(java.util.List.of("shade", "face", "shade", "face", "shade", "face")))
            throw new AssertionError("Water top, bottom and side no longer receive their own cardinal shade: " + events);
    }

    static void verify() throws Exception {
        verifyFluidFaces();
        verifyWaterPlaneMesh();
        verifyTerrainBrightness();
        try (var config = new InputStreamReader(LumiaMixinVerifier.class.getResourceAsStream(
                "/totem-lumen.client.mixins.json"), StandardCharsets.UTF_8)) {
            var mixins = JsonParser.parseReader(config).getAsJsonObject().getAsJsonArray("client");
            for (String name : new String[]{"FluidRendererCaptureMixin", "LumiaTerrainMixin", "LumiaTerrainDrawMixin", "LumiaTerrainTagWriterMixin", "LumiaPipelineCacheLifecycleMixin", "LumiaPipelineCacheAccessor", "LumiaGlassBackgroundMixin", "LumiaCompiledGlassMixin", "LumiaGlassShaderMixin", "LumiaWorldDrawMixin",
                    "LumiaActorDrawMixin", "LumiaShadowFeatureMixin", "LumiaParticleDrawMixin", "LumiaCloudDrawMixin", "LumiaWeatherDrawMixin", "LumiaSignGlowMixin"}) {
                if (!mixins.contains(new com.google.gson.JsonPrimitive(name))) {
                    throw new AssertionError("Missing client mixin " + name);
                }
            }
        }
        String cache = "Lcom/mojang/blaze3d/pipeline/PipelineCache;";
        var apply = method(ShaderManager.class, "apply");
        int replace = call(apply, "com/mojang/blaze3d/systems/RenderSystem", "setCurrentPipelineCache", "(" + cache + ")" + cache);
        boolean closesOldCache = false;
        for (var instruction : apply.instructions) {
            if (instruction instanceof MethodInsnNode call && call.owner.equals("com/mojang/blaze3d/pipeline/PipelineCache")
                    && call.name.equals("close") && apply.instructions.indexOf(call) > replace) closesOldCache = true;
        }
        if (!closesOldCache) throw new AssertionError("Shader reload no longer retires the old pipeline cache after replacement");
        call(method(RenderSystem.class, "shutdownRenderer"), "com/mojang/blaze3d/pipeline/PipelineCache", "close", "()V");
        if (PipelineCache.class.getDeclaredField("pipelineBuilder").getType() != PipelineBuilder.class
                || PipelineCache.class.getDeclaredField("shaderSource").getType() != ShaderSource.class
                || PipelineCache.class.getDeclaredField("cache").getType() != java.util.Map.class)
            throw new AssertionError("Native pipeline cache accessor contract changed");
        Key.class.getDeclaredConstructor(RenderPipeline.class, RenderPassLayout.Subpass.class);
        PipelineBuilder.class.getDeclaredMethod("compilePipeline", RenderPipeline.class,
                RenderPassLayout.Subpass.class, ShaderSource.class, java.util.concurrent.Executor.class);
        GameRenderer.class.getDeclaredMethod("renderLevel");
        method(ShadowFeatureRenderer.class, "buildGroup");
        var submitFeatures = method(LevelRenderer.class, "submitFeatures");
        int captured = call(submitFeatures, "net/minecraft/client/renderer/LevelRenderer", "submitEntities",
                "(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/state/level/LevelRenderState;"
                        + "Lnet/minecraft/client/renderer/SubmitNodeCollector;)V");
        int cleared = call(submitFeatures, "java/util/List", "clear", "()V");
        if (captured >= cleared) throw new AssertionError("Entity render states cleared before Lumia model capture");
        var render = method(LevelRenderer.class, "render");
        int submitted = call(render, "net/minecraft/client/renderer/LevelRenderer", "submitFeatures",
                "(Lnet/minecraft/client/renderer/state/level/LevelRenderState;Lnet/minecraft/client/renderer/SubmitNodeCollector;Z)V");
        int prepared = call(render, "net/minecraft/client/renderer/feature/FeatureRenderDispatcher", "prepareFrame",
                "(Lnet/minecraft/client/renderer/SubmitNodeStorage;)Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher$PreparedFrame;");
        if (submitted >= prepared) throw new AssertionError("Actor features prepared before entity submission");
        var actor = method(PreparedRenderType.class, "draw");
        var particle = method(QuadParticleFeatureRenderer.class, "drawLayers");
        String pipeline = "Lcom/mojang/blaze3d/pipeline/RenderPipeline;";
        String subpass = "Lcom/mojang/renderpearl/api/pipeline/RenderPassLayout$Subpass;";
        String compiled = "Lcom/mojang/renderpearl/api/pipeline/CompiledRenderPipeline;";
        for (var method : new MethodNode[]{actor, particle}) {
            call(method, "com/mojang/blaze3d/systems/RenderSystem", "getCompiledPipeline", "(" + pipeline + subpass + ")" + compiled);
            call(method, "com/mojang/renderpearl/api/commands/RenderPass", "setPipeline", "(" + compiled + ")V");
        }
        String pass = "Lcom/mojang/renderpearl/api/commands/RenderPass;";
        String weather = "Lnet/minecraft/client/renderer/state/level/WeatherRenderState;";
        var clouds = method(CloudRenderer.class, "render", "(" + pass + pipeline + ")V");
        var precipitation = method(WeatherEffectRenderer.class, "render", "(" + weather + pass
                + "Lnet/minecraft/client/renderer/oit/OitStage;)V");
        verifyDrawSelector(LumiaCloudDrawMixin.class, clouds);
        verifyWeatherSelector(precipitation, pipeline, subpass, compiled);
        for (var method : new MethodNode[]{clouds, precipitation}) {
            call(method, "com/mojang/renderpearl/api/commands/RenderPass", "setPipeline", "(" + compiled + ")V");
        }
        boolean glow = false;
        for (var instruction : method(AbstractSignRenderer.class, "submitSignText").instructions) {
            if (instruction instanceof LdcInsnNode constant && Integer.valueOf(15728880).equals(constant.cst)) glow = true;
        }
        if (!glow) throw new AssertionError("Missing glowing sign light constant");

        verifyGlassCaptureOrder(pass);
        verifyGlassDemand();
        verifyGlassShaderPacks();

        String terrain = "net/minecraft/client/renderer/chunk/ChunkSectionsToRender";
        call(method(ChunkSectionsToRender.class, "renderLayers"), terrain, "render",
                "(Lnet/minecraft/client/renderer/chunk/ChunkSectionLayer;Lcom/mojang/renderpearl/api/commands/RenderPass;"
                + "Lcom/mojang/renderpearl/api/buffers/GpuBuffer;Lcom/mojang/renderpearl/api/pipeline/IndexType;"
                + "ZZZLnet/minecraft/client/renderer/oit/OitStage;Z)V");
        for (String nested : new String[]{"DrawSeparate", "DrawIndirect"}) {
            var type = Class.forName(terrain.replace('/', '.') + "$" + nested);
            var draw = method(type, "render");
            call(draw, "net/minecraft/client/renderer/chunk/ChunkSectionLayer", "pipeline",
                    "(ZZZZLnet/minecraft/client/renderer/oit/OitStage;Z)" + pipeline);
            call(draw, "com/mojang/blaze3d/systems/RenderSystem", "getCompiledPipeline",
                    "(" + pipeline + subpass + ")" + compiled);
        }
    }

    private static void verifyTerrainBrightness() throws Exception {
        var target = Class.forName("net.fabricmc.fabric.impl.client.indigo.renderer.render.TerrainAltModelBlockRendererImpl");
        if (target.getDeclaredField("quadInstance").getType() != com.mojang.blaze3d.vertex.QuadInstance.class)
            throw new AssertionError("Indigo terrain quad instance field changed");
        var adjust = dev.totem.lumen.mixin.VanillaRgbIndigoTerrainMixin.class
                .getDeclaredMethod("totemLumen$adjustBrightness", com.mojang.blaze3d.vertex.QuadInstance.class, boolean.class);
        adjust.setAccessible(true);
        var quad = new com.mojang.blaze3d.vertex.QuadInstance();
        for (int i = 0; i < 4; i++) quad.setBrightness(i, (short) (30 + i));
        adjust.invoke(null, quad, false);
        for (int i = 0; i < 4; i++) if (quad.getBrightness(i) != 30 + i)
            throw new AssertionError("Non-Lumia brightness changed at vertex " + i);
        adjust.invoke(null, quad, true);
        for (int i = 0; i < 4; i++) if (quad.getBrightness(i) != 255)
            throw new AssertionError("Lumia brightness not neutral at vertex " + i);
    }

    private static void verifyWaterPlaneMesh() {
        int faceSize = 32, bakedFaceSize = 128, vertexSize = bakedFaceSize / 4;
        var vertices = java.nio.ByteBuffer.allocate(3 + faceSize + bakedFaceSize)
                .order(java.nio.ByteOrder.nativeOrder());
        vertices.position(3);
        int face = vertices.position();
        int baked = face + faceSize;
        // A zero section-local face origin is encoded as three 7s; 255 marks planar water.
        vertices.putInt(face, 0xff070707);
        vertices.putInt(face + 20, 0);
        float level = 2.887889f;
        for (int i = 0; i < 4; i++) {
            int p = baked + i * vertexSize;
            vertices.putFloat(p, i >= 2 ? 1f : 0f);
            vertices.putFloat(p + 4, level);
            vertices.putFloat(p + 8, i == 1 || i == 2 ? 1f : 0f);
        }
        var votes = new it.unimi.dsi.fastutil.floats.Float2IntOpenHashMap();
        var top = LumiaWaterPlanes.capturePacked(vertices, 4, faceSize, bakedFaceSize);
        LumiaWaterPlanes.addVotes(top, -4, 48, 0, votes);
        if (!votes.isEmpty()) throw new AssertionError("Outside water voted inside the footprint");
        LumiaWaterPlanes.addVotes(top, 0, 48, 0, votes);
        if (LumiaWaterPlanes.bestHeight(votes, 60) != 48f + level || LumiaWaterPlanes.bestHeight(votes, 50) != -1)
            throw new AssertionError("Lost native water height or selected its underside");
        vertices.putFloat(baked + 3 * vertexSize + 4, Math.nextUp(level));
        if (LumiaWaterPlanes.capturePacked(vertices, 4, faceSize, bakedFaceSize).length != 0)
            throw new AssertionError("Tilted water entered the flat receiver cache");
        vertices.putFloat(baked + 3 * vertexSize + 4, level);
        vertices.putInt(face, 0x7f070707);
        if (LumiaWaterPlanes.capturePacked(vertices, 4, faceSize, bakedFaceSize).length != 0)
            throw new AssertionError("Nonplanar water tag entered the flat receiver cache");
        vertices.putInt(face, 0xff070707);
        for (int i = 0; i < 4; i++) {
            int p = baked + i * vertexSize;
            vertices.putFloat(p, 1f - vertices.getFloat(p));
        }
        if (LumiaWaterPlanes.capturePacked(vertices, 4, faceSize, bakedFaceSize).length != 0)
            throw new AssertionError("Downward back face entered the water cache");
        vertices.putInt(face + 20, 1);
        if (LumiaWaterPlanes.capturePacked(vertices, 4, faceSize, bakedFaceSize).length != 0)
            throw new AssertionError("Out-of-range baked index entered the water cache");
    }

    private static void verifyGlassDemand() throws Exception {
        String level = "net/minecraft/client/renderer/LevelRenderer";
        String chunk = "net/minecraft/client/renderer/chunk/";
        for (String name : new String[]{"prepareChunkRenders", "prepareChunkRendersIndirect"}) {
            call(method(LevelRenderer.class, name), level, "extractSectionDrawGroups", "(ZLjava/util/List;Ljava/util/Map;)I");
        }
        var extraction = method(LevelRenderer.class, "extractSectionDrawGroups");
        int slice = call(extraction, chunk + "SectionRenderDispatcher", "getRenderSectionSlice", "(L" + chunk
                + "SectionMesh;L" + chunk + "ChunkSectionLayer;)L" + chunk + "SectionRenderDispatcher$RenderSectionBufferSlice;");
        int classify = call(extraction, chunk + "ChunkSectionLayer", "translucent", "()Z");
        int append = call(extraction, "net/minecraft/client/renderer/DynamicGpuData$IndexedDraw", "<init>", "(IIIII)V");
        if (!(slice < classify && classify < append)) throw new AssertionError("Visible draw classification boundary changed");
        int faceSize = 32, bakedFaceSize = 128;
        var vertices = java.nio.ByteBuffer.allocate(3 + 2 * faceSize + bakedFaceSize)
                .order(java.nio.ByteOrder.nativeOrder());
        vertices.position(3);
        int first = vertices.position(), second = first + faceSize;
        // Water tags are odd, but belong to water rather than glass.
        vertices.putInt(first, 0x7f070707);
        vertices.putInt(second, 0xfe070707);
        if (!LumiaGlassDemand.untagged(vertices, 8, faceSize, bakedFaceSize))
            throw new AssertionError("Water or metal was misclassified as glass");
        vertices.putInt(first, 0xff070707);
        if (!LumiaGlassDemand.untagged(vertices, 8, faceSize, bakedFaceSize))
            throw new AssertionError("Flat water was misclassified as glass");
        vertices.putInt(second, 0x83070707);
        if (LumiaGlassDemand.untagged(vertices, 8, faceSize, bakedFaceSize))
            throw new AssertionError("Missed the second face's glass tag");
        vertices.putInt(second, 0x00070707);
        vertices.putInt(second + 20, 1);
        if (LumiaGlassDemand.untagged(vertices, 8, faceSize, bakedFaceSize)
                || LumiaGlassDemand.untagged(vertices, 3, faceSize, bakedFaceSize)
                || LumiaGlassDemand.glassFree(new Object())) {
            throw new AssertionError("Malformed or unknown draw skipped glass capture");
        }
    }

    private static void verifyGlassShaderPacks() throws Exception {
        method(ShaderManager.class, "loadConfigs",
                "(Lnet/minecraft/server/packs/resources/ResourceManager;)Lnet/minecraft/client/renderer/ShaderManager$Configs;");
        for (String changed : new String[]{"", "shaders/core/lumia_terrain.vsh", "shaders/core/lumia_terrain.fsh",
                "shaders/include/lumia_glass.glsl", "shaders/include/lumia_scene.glsl", "shaders/include/lumia_optics.glsl",
                "shaders/include/oit_common.glsl"}) {
            boolean matches = LumiaGlassShaders.matchesTerrain(id -> {
                var file = "/assets/" + id.getNamespace() + "/" + id.getPath();
                return java.util.Optional.of(new net.minecraft.server.packs.resources.Resource(null,
                        () -> id.getPath().equals(changed) ? new java.io.ByteArrayInputStream(new byte[0])
                                : LumiaMixinVerifier.class.getResourceAsStream(file)));
            });
            if (matches != changed.isEmpty()) throw new AssertionError("Incorrect refraction decision for shader override " + changed);
        }
    }

    private static void verifyGlassCaptureOrder(String pass) throws Exception {
        var main = method(LevelRenderer.class, "lambda$addMainPass$0");
        String level = "net/minecraft/client/renderer/LevelRenderer";
        String chunks = "Lnet/minecraft/client/renderer/chunk/ChunkSectionsToRender;";
        String features = "Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher$PreparedFrame;";
        String fog = "Lnet/minecraft/client/renderer/chunk/ChunkSectionsToRender$ImprovedFogTextures;";
        int solid = call(main, level, "executeSolid", "(" + chunks + fog + features + pass + "Z)V");
        int classic = call(main, level, "executeClassicTransparency", "(" + chunks + fog + features + pass + "Z)V");
        int close = call(main, "com/mojang/renderpearl/api/commands/RenderPass", "close", "()V");
        int oit = call(main, level, "executeOit", "(" + chunks + features + "Z)V");
        int outline = call(main, level, "executeOutline", "(" + features + ")V");
        if (!(solid < classic && classic < close && close < oit && oit < outline)) {
            throw new AssertionError("Opaque/transparent world pass boundaries changed");
        }
    }

    private static void verifyWeatherSelector(MethodNode target, String pipeline, String subpass, String compiled) {
        call(target, "com/mojang/blaze3d/systems/RenderSystem", "getCompiledPipeline",
                "(" + pipeline + subpass + ")" + compiled);
        String selector = target.name + target.desc;
        boolean select = false, bind = false;
        for (var handler : LumiaWeatherDrawMixin.class.getDeclaredMethods()) {
            var modify = handler.getAnnotation(ModifyArg.class);
            if (modify != null) select = Arrays.asList(modify.method()).contains(selector)
                    && modify.index() == 0 && Arrays.stream(modify.at()).anyMatch(at -> at.target().contains("getCompiledPipeline"));
            var inject = handler.getAnnotation(Inject.class);
            if (inject != null) bind = Arrays.asList(inject.method()).contains(selector)
                    && inject.at()[0].target().contains("setPipeline");
        }
        if (!select || !bind) throw new AssertionError("Invalid weather pipeline selector or binding");
    }

    private static void verifyDrawSelector(Class<?> mixin, MethodNode target) {
        var loader = mixin.getClassLoader();
        var callback = MethodType.fromMethodDescriptorString(target.desc, loader).appendParameterTypes(CallbackInfo.class);
        String[] selector = {target.name + target.desc};
        boolean select = false;
        boolean bind = false;
        for (var handler : mixin.getDeclaredMethods()) {
            var modify = handler.getAnnotation(ModifyVariable.class);
            if (modify != null) {
                select = Arrays.equals(selector, modify.method()) && modify.argsOnly()
                        && modify.at().length == 1 && modify.at()[0].value().equals("HEAD");
            }
            var inject = handler.getAnnotation(Inject.class);
            if (inject != null) {
                bind = Arrays.equals(selector, inject.method()) && Arrays.equals(callback.parameterArray(), handler.getParameterTypes());
            }
        }
        if (!select || !bind) throw new AssertionError("Invalid draw selector or callback for " + mixin.getSimpleName());
    }

    private static MethodNode method(Class<?> type, String name) throws Exception {
        return method(type, name, null);
    }

    private static MethodNode method(Class<?> type, String name, String descriptor) throws Exception {
        var node = new ClassNode();
        try (var input = type.getResourceAsStream("/" + type.getName().replace('.', '/') + ".class")) {
            new ClassReader(input).accept(node, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        }
        var methods = node.methods.stream().filter(m -> m.name.equals(name) && (descriptor == null || descriptor.equals(m.desc))).toList();
        if (methods.size() != 1) throw new AssertionError("Ambiguous or absent " + type.getName() + "." + name);
        return methods.getFirst();
    }

    private static int call(MethodNode method, String owner, String name, String descriptor) {
        for (var instruction : method.instructions) {
            if (instruction instanceof MethodInsnNode call && call.owner.equals(owner)
                    && call.name.equals(name) && call.desc.equals(descriptor)) return method.instructions.indexOf(call);
        }
        throw new AssertionError(method.name + method.desc + " does not call " + owner + "." + name + descriptor);
    }
}
