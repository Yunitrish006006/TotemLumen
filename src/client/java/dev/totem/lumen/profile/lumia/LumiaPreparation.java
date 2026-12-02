package dev.totem.lumen.profile.lumia;

import dev.totem.lumen.integration.*;

import com.mojang.blaze3d.pipeline.PipelineCache;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import dev.totem.lumen.render.ProfilePreparation.Status;
import dev.totem.lumen.render.RendererSettings;
import java.util.function.IntSupplier;

public final class LumiaPreparation {
    private static final CachedPipelinePreparation preparation = new CachedPipelinePreparation("Lumia");

    private static final CachedPipelinePreparation actorPreparation = new CachedPipelinePreparation("Lumia solid terrain actor");
    private static int requestedActorMode;

    private LumiaPreparation() {}

    public static Status status() { return preparation.status(); }

    public static CachedPipelinePreparation.Progress progress() { return preparation.progress(); }

    public static CachedPipelinePreparation.Progress actorProgress() { return actorPreparation.progress(); }

    public static void invalidate() {
        requestedActorMode = 0;
        actorPreparation.invalidate();
        preparation.invalidate();
    }

    public static void replaceCache(PipelineCache next) {
        preparation.replaceCache(next);
        actorPreparation.replaceCache(next);
    }

    static boolean installed(RenderPipeline pipeline) { return actorPreparation.installed(pipeline); }

    static int actorMode(int maxQuads) {
        return actorMode(maxQuads, LumiaPipelines.currentQualityFlags());
    }

    static int actorMode(int maxQuads, int baseQuality) {
        if (maxQuads > 0 && maxQuads <= LumiaPipelines.DENSE_QUAD_THRESHOLD) return 0;
        int mode = maxQuads == 0 ? LumiaPipelines.NO_ACTORS : LumiaPipelines.DENSE_ACTORS;
        // 先要求適合目前投影實體數量與面數的版本；這裡只回傳已安裝的模式，讓背景編譯期間仍有通用地形管線可用。
        requestedActorMode = mode;
        int quality = baseQuality | mode;
        var solid = ChunkSectionLayer.SOLID;
        return installed(LumiaPipelines.terrainVariant(solid.pipeline(false), false, quality))
                || installed(LumiaPipelines.terrainVariant(solid.pipeline(true), false, quality)) ? mode : 0;
    }

    public static void tick() {
        tick(RendererSettings.betaRendering(), LumiaPipelines::currentQualityFlags);
    }

    static void tick(boolean enabled, IntSupplier qualityFlags) {
        preparation.tick(enabled, sources -> LumiaPipelines.preparationVariants(sources, qualityFlags.getAsInt()));
        if (requestedActorMode != 0 || actorPreparation.status() == Status.PREPARING) {
            actorPreparation.tick(enabled && preparation.status() == Status.READY,
                    sources -> LumiaPipelines.actorPreparationVariants(sources, qualityFlags.getAsInt(), requestedActorMode));
        }
    }
}
