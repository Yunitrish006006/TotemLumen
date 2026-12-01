package dev.totem.lumen.mixin;

import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.IndexType;
import com.mojang.renderpearl.api.pipeline.PolygonMode;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import dev.totem.lumen.TotemLumenClient;
import dev.totem.lumen.integration.LumiaGlassBackground;
import dev.totem.lumen.integration.LumiaGlassDemand;
import dev.totem.lumen.integration.LumiaGlassShaders;
import dev.totem.lumen.integration.LumiaPipelines;
import dev.totem.lumen.integration.LumiaScene;
import dev.totem.lumen.render.RendererSettings;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArgs;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;

@Mixin(ChunkSectionsToRender.class)
abstract class LumiaTerrainMixin implements LumiaGlassDemand.Batch {
    @Unique private boolean totemLumen$glassFree;
    @Override public boolean totemLumen$glassFree() {
        return LumiaGlassShaders.active() && (totemLumen$glassFree || LumiaScene.glassBackgroundDisabled());
    }
    @Override public void totemLumen$setGlassFree(boolean value) { totemLumen$glassFree = value; }

    @Shadow
    protected abstract void render(ChunkSectionLayer layer, RenderPass pass,
            GpuBuffer indices, IndexType indexType,
            RenderPipeline separate, RenderPipeline multi);

    @ModifyArgs(method = "renderLayers", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/chunk/ChunkSectionsToRender;render(Lnet/minecraft/client/renderer/chunk/ChunkSectionLayer;Lcom/mojang/renderpearl/api/commands/RenderPass;Lcom/mojang/renderpearl/api/buffers/GpuBuffer;Lcom/mojang/renderpearl/api/pipeline/IndexType;Lcom/mojang/renderpearl/api/pipeline/RenderPipeline;Lcom/mojang/renderpearl/api/pipeline/RenderPipeline;)V"))
    private void totemLumen$shadeTerrain(Args args) {
        if (dev.totem.lumen.integration.RgbGpuLighting.active()) {
            ChunkSectionLayer layer = args.get(0);
            RenderPipeline separate = args.get(4);
            RenderPipeline multi = args.get(5);
            if (separate == null) separate = layer.pipeline(false);
            if (multi == null) multi = layer.pipeline(true);
            if (dev.totem.lumen.integration.RgbGpuTerrainPipelines.installed(separate)
                    && dev.totem.lumen.integration.RgbGpuTerrainPipelines.installed(multi)) {
                args.set(4, dev.totem.lumen.integration.RgbGpuTerrainPipelines.variant(separate));
                args.set(5, dev.totem.lumen.integration.RgbGpuTerrainPipelines.variant(multi));
                dev.totem.lumen.integration.RgbGpuLightAtlas.bind(args.get(1));
                dev.totem.lumen.integration.RgbGpuLighting.recordDraw();
            } else {
                dev.totem.lumen.integration.RgbGpuLighting.rejectUnsupportedPipeline();
            }
            return;
        }
        boolean active = RendererSettings.lumiaEnabled();
        if (!active && !TotemLumenClient.hasLumiaTerrainMeshes()) return;
        ChunkSectionLayer layer = args.get(0);
        // 透明地形有時還要取樣不透明背景。先確認這批幾何需要的資源就緒，再替換原生單次與多重繪製用的管線。
        boolean shadedReady = active && LumiaScene.ready()
                && (!layer.translucent() || totemLumen$glassFree() || LumiaGlassBackground.ready());
        RenderPipeline separate = args.get(4);
        RenderPipeline multi = args.get(5);
        if (separate == null) separate = layer.pipeline(false);
        if (multi == null) multi = layer.pipeline(true);
        if (!shadedReady || separate.getPolygonMode() == PolygonMode.WIREFRAME) {
            args.set(4, LumiaPipelines.nativeGlassFallback(separate));
            args.set(5, LumiaPipelines.nativeGlassFallback(multi));
            return;
        }
        var shaded = LumiaPipelines.terrainVariant(separate, layer.translucent());
        if (shaded == separate) return;
        args.set(4, shaded);
        args.set(5, LumiaPipelines.terrainVariant(multi, layer.translucent()));
        RenderPass pass = args.get(1);
        // Populate opaque depth with the identical vertex transform. The original
        // colour pass then shades only the nearest surfaces, in its original order.
        if (layer == ChunkSectionLayer.SOLID && LumiaPipelines.supportsDepthPrepass(separate)
                && LumiaPipelines.supportsDepthPrepass(multi)) {
            render(layer, pass, args.get(2), args.get(3),
                    LumiaPipelines.depthPrepass(separate), LumiaPipelines.depthPrepass(multi));
        }
        LumiaScene.bind(pass);
        if (shaded.getShaderDefines().flags().contains("LUMIA_PROBE_READ")) LumiaScene.bindProbes(pass);
        if (layer.translucent() && !shaded.getShaderDefines().flags().contains("OIT_ALPHA_ONLY")) {
            LumiaGlassBackground.bind(pass, totemLumen$glassFree());
        }
    }
}
