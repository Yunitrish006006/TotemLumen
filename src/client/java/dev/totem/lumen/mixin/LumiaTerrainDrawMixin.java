package dev.totem.lumen.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.IndexType;
import com.mojang.renderpearl.api.pipeline.PolygonMode;
import dev.totem.lumen.TotemLumenClient;
import dev.totem.lumen.profile.lumia.LumiaGlassBackground;
import dev.totem.lumen.profile.lumia.LumiaGlassDemand;
import dev.totem.lumen.profile.lumia.LumiaPipelines;
import dev.totem.lumen.profile.lumia.LumiaPreparation;
import dev.totem.lumen.profile.lumia.LumiaScene;
import dev.totem.lumen.render.RendererSettings;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.oit.OitStage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/** 26.4 resolves the terrain pipeline inside each concrete draw path. */
@Mixin(targets = {
        "net.minecraft.client.renderer.chunk.ChunkSectionsToRender$DrawSeparate",
        "net.minecraft.client.renderer.chunk.ChunkSectionsToRender$DrawIndirect"
}, remap = false)
abstract class LumiaTerrainDrawMixin {
    @Unique private boolean totemLumen$depthOnly;

    @Shadow(remap = false) protected abstract void render(ChunkSectionLayer layer, RenderPass pass,
            GpuBuffer indices, IndexType indexType, boolean improvedFog, boolean cloudsInFog,
            boolean wireframe, OitStage oitStage, boolean checkWaterMask);

    @ModifyExpressionValue(method = "render", remap = false, at = @At(value = "INVOKE", remap = false,
            target = "Lnet/minecraft/client/renderer/chunk/ChunkSectionLayer;pipeline(ZZZZLnet/minecraft/client/renderer/oit/OitStage;Z)Lcom/mojang/blaze3d/pipeline/RenderPipeline;"))
    private RenderPipeline totemLumen$shadeTerrain(RenderPipeline original, ChunkSectionLayer layer,
            RenderPass pass, GpuBuffer indices, IndexType indexType, boolean improvedFog,
            boolean cloudsInFog, boolean wireframe, OitStage oitStage, boolean checkWaterMask) {
        if (totemLumen$depthOnly) return LumiaPipelines.depthPrepass(original);
        boolean active = RendererSettings.lumiaEnabled();
        if (!active && !TotemLumenClient.hasLumiaTerrainMeshes()) return original;
        boolean glassFree = ((LumiaGlassDemand.Batch) this).totemLumen$glassFree();
        boolean shadedReady = active && LumiaScene.ready()
                && (!layer.translucent() || glassFree || LumiaGlassBackground.ready());
        if (!shadedReady || original.getPolygonMode() == PolygonMode.WIREFRAME) {
            return oitStage != null ? original : totemLumen$readyFallback(original, pass);
        }
        // OIT alpha-only and accumulation stages must agree on glass coverage.
        // Keep every stage native until the full matching variant set is installed.
        if (layer.translucent() && oitStage != null
                && !totemLumen$oitReady(original, layer, improvedFog, cloudsInFog, wireframe, checkWaterMask)) {
            return original;
        }
        var shaded = LumiaPipelines.terrainVariant(original, layer.translucent(), pass.activeSubpass());
        if (shaded == original || !LumiaPreparation.installed(shaded, pass.activeSubpass())
                || (shaded.getShaderDefines().flags().contains("LUMIA_PROBE_READ") && !LumiaScene.probesReady())) {
            return oitStage != null ? original : totemLumen$readyFallback(original, pass);
        }
        if (layer == ChunkSectionLayer.SOLID && LumiaPipelines.supportsDepthPrepass(original)
                && LumiaPreparation.installed(LumiaPipelines.depthPrepass(original), pass.activeSubpass())) {
            // Re-enter the same concrete draw with its exact 26.4 pipeline parameters.
            // The guard chooses the prepass pipeline and prevents recursive submissions.
            totemLumen$depthOnly = true;
            try {
                render(layer, pass, indices, indexType, improvedFog, cloudsInFog, wireframe,
                        oitStage, checkWaterMask);
            } finally {
                totemLumen$depthOnly = false;
            }
        }
        LumiaScene.bind(pass);
        if (shaded.getShaderDefines().flags().contains("LUMIA_PROBE_READ")) LumiaScene.bindProbes(pass);
        if (layer.translucent() && !shaded.getShaderDefines().flags().contains("OIT_ALPHA_ONLY")) {
            LumiaGlassBackground.bind(pass, glassFree);
        }
        return shaded;
    }

    @Unique
    private static boolean totemLumen$oitReady(RenderPipeline original, ChunkSectionLayer layer,
            boolean improvedFog, boolean cloudsInFog, boolean wireframe, boolean checkWaterMask) {
        boolean multidraw = original.getShaderDefines().flags().contains("MULTIDRAW_TERRAIN");
        for (var stage : OitStage.values()) {
            var nativePipeline = layer.pipeline(multidraw, improvedFog, cloudsInFog, wireframe, stage, checkWaterMask);
            var candidate = LumiaPipelines.terrainVariant(nativePipeline, true, stage.subpass());
            if (candidate == nativePipeline || !LumiaPreparation.installed(candidate, stage.subpass())
                    || (candidate.getShaderDefines().flags().contains("LUMIA_PROBE_READ") && !LumiaScene.probesReady())) {
                return false;
            }
        }
        return true;
    }

    @Unique
    private static RenderPipeline totemLumen$readyFallback(RenderPipeline original, RenderPass pass) {
        var fallback = LumiaPipelines.nativeGlassFallback(original);
        return fallback != original && LumiaPreparation.installed(fallback, pass.activeSubpass())
                ? fallback : original;
    }
}
