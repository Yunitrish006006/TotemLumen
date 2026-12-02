package dev.totem.lumen.profile.lumia;

import dev.totem.lumen.integration.*;

import dev.totem.lumen.profile.lumia.LumiaGlassDemand;
import dev.totem.lumen.profile.lumia.LumiaWaterPlanes;
import dev.totem.lumen.profile.lumia.LumiaGlassShaders;


import com.google.gson.JsonParser;
import com.mojang.blaze3d.pipeline.PipelineCache;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.pipeline.ShaderSource;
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
            if (call.owner.equals("net/minecraft/util/ARGB") && call.name.equals("scaleRGB")
                    && call.desc.equals("(IF)I")) events.add("shade");
            if (call.owner.equals("net/minecraft/client/renderer/block/FluidRenderer") && call.name.equals("addFace")
                    && call.desc.equals("(Lcom/mojang/blaze3d/vertex/VertexConsumer;FFFFFFFFFFFFFFFFFFFFIIZ)V"))
                events.add("face");
        }
        if (!events.equals(java.util.List.of("shade", "face", "shade", "face", "shade", "face")))
            throw new AssertionError("Water top, bottom and side no longer receive their own cardinal shade: " + events);
    }

    static void verify() throws Exception {
        verifyFluidFaces();
        verifyWaterPlaneMesh();
        try (var config = new InputStreamReader(LumiaMixinVerifier.class.getResourceAsStream(
                "/totem-lumen.client.mixins.json"), StandardCharsets.UTF_8)) {
            var mixins = JsonParser.parseReader(config).getAsJsonObject().getAsJsonArray("client");
            for (String name : new String[]{"FluidRendererCaptureMixin", "LumiaTerrainMixin", "LumiaPipelineCacheLifecycleMixin", "LumiaPipelineCacheAccessor", "LumiaGlassBackgroundMixin", "LumiaCompiledGlassMixin", "LumiaGlassShaderMixin", "LumiaWorldDrawMixin",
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
        if (PipelineCache.class.getDeclaredField("device").getType() != GpuDevice.class
                || PipelineCache.class.getDeclaredField("shaderSource").getType() != ShaderSource.class
                || PipelineCache.class.getDeclaredField("cache").getType() != java.util.Map.class)
            throw new AssertionError("Native pipeline cache accessor contract changed");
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
        String pipeline = "Lcom/mojang/renderpearl/api/pipeline/RenderPipeline;";
        String compiled = "Lcom/mojang/renderpearl/api/pipeline/CompiledRenderPipeline;";
        for (var method : new MethodNode[]{actor, particle}) {
            call(method, "com/mojang/blaze3d/systems/RenderSystem", "getCompiledPipeline", "(" + pipeline + ")" + compiled);
            call(method, "com/mojang/renderpearl/api/commands/RenderPass", "setPipeline", "(" + compiled + ")V");
        }
        String pass = "Lcom/mojang/renderpearl/api/commands/RenderPass;";
        String weather = "Lnet/minecraft/client/renderer/state/level/WeatherRenderState;";
        var clouds = method(CloudRenderer.class, "render", "(" + pass + pipeline + ")V");
        var precipitation = method(WeatherEffectRenderer.class, "render", "(" + weather + pass + pipeline + ")V");
        verifyDrawSelector(LumiaCloudDrawMixin.class, clouds);
        verifyDrawSelector(LumiaWeatherDrawMixin.class, precipitation);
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
                + pipeline + pipeline + ")V");
    }

    private static void verifyWaterPlaneMesh() {
        var format = com.mojang.blaze3d.vertex.DefaultVertexFormat.BLOCK;
        int stride = format.getVertexSize();
        int position = format.getElement(com.mojang.blaze3d.vertex.DefaultVertexFormat.POSITION_SEMANTIC_NAME).offset();
        int uv = format.getElement(com.mojang.blaze3d.vertex.DefaultVertexFormat.UV2_SEMANTIC_NAME).offset();
        var vertices = java.nio.ByteBuffer.allocate(4 * stride + 3).order(java.nio.ByteOrder.nativeOrder());
        vertices.position(3);
        float level = 2.887889f;
        for (int i = 0; i < 4; i++) {
            int p = vertices.position() + i * stride;
            vertices.putFloat(p + position, i >= 2 ? 1f : 0f);
            vertices.putFloat(p + position + 4, level);
            vertices.putFloat(p + position + 8, i == 1 || i == 2 ? 1f : 0f);
            vertices.putShort(p + uv + 2, (short) 0xfff0);
        }
        var votes = new it.unimi.dsi.fastutil.floats.Float2IntOpenHashMap();
        var top = LumiaWaterPlanes.capture(vertices, 4, stride, position, uv);
        LumiaWaterPlanes.addVotes(top, -4, 48, 0, votes);
        if (!votes.isEmpty()) throw new AssertionError("Outside water voted inside the footprint");
        LumiaWaterPlanes.addVotes(top, 0, 48, 0, votes);
        if (LumiaWaterPlanes.bestHeight(votes, 60) != 48f + level || LumiaWaterPlanes.bestHeight(votes, 50) != -1)
            throw new AssertionError("Lost native water height or selected its underside");
        vertices.putFloat(3 + 3 * stride + position + 4, Math.nextUp(level));
        if (LumiaWaterPlanes.capture(vertices, 4, stride, position, uv).length != 0)
            throw new AssertionError("Tilted water entered the flat receiver cache");
        vertices.putFloat(3 + 3 * stride + position + 4, level);
        vertices.putShort(3 + stride + uv + 2, (short) 240);
        if (LumiaWaterPlanes.capture(vertices, 4, stride, position, uv).length != 0)
            throw new AssertionError("A partly untagged quad entered the water cache");
        vertices.putShort(3 + stride + uv + 2, (short) 0xfff0);
        for (int i = 0; i < 4; i++) {
            int p = vertices.position() + i * stride + position;
            vertices.putFloat(p, 1f - vertices.getFloat(p));
        }
        if (LumiaWaterPlanes.capture(vertices, 4, stride, position, uv).length != 0)
            throw new AssertionError("Downward back face entered the water cache");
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
        var format = com.mojang.blaze3d.vertex.DefaultVertexFormat.BLOCK;
        int stride = format.getVertexSize();
        int uv = format.getElement(com.mojang.blaze3d.vertex.DefaultVertexFormat.UV2_SEMANTIC_NAME).offset();
        var vertices = java.nio.ByteBuffer.allocate(4 * stride + 3).order(java.nio.ByteOrder.nativeOrder());
        vertices.position(3);
        // Planar and metal tags leave the glass bit clear, including negative signed UV2 values.
        vertices.putShort(vertices.position() + uv, (short) 0xfef0);
        if (!LumiaGlassDemand.untagged(vertices, 4, stride, uv)) throw new AssertionError("Ordinary terrain needs copies");
        vertices.putShort(vertices.position() + 3 * stride + uv, (short) 0x83f0);
        if (LumiaGlassDemand.untagged(vertices, 4, stride, uv)) throw new AssertionError("Missed last glass vertex");
        if (LumiaGlassDemand.untagged(vertices, 3, stride, uv) || LumiaGlassDemand.glassFree(new Object())) {
            throw new AssertionError("Unknown draw skipped glass capture");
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
        int solid = call(main, level, "executeSolid", "(" + chunks + features + pass + ")V");
        int classic = call(main, level, "executeClassicTransparency", "(" + chunks + features + pass + ")V");
        int close = call(main, "com/mojang/renderpearl/api/commands/RenderPass", "close", "()V");
        int oit = call(main, level, "executeOit", "(" + chunks + features + ")V");
        int outline = call(main, level, "executeOutline", "(" + features + ")V");
        if (!(solid < classic && classic < close && close < oit && oit < outline)) {
            throw new AssertionError("Opaque/transparent world pass boundaries changed");
        }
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
        try (var input = type.getResourceAsStream(type.getSimpleName() + ".class")) {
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
