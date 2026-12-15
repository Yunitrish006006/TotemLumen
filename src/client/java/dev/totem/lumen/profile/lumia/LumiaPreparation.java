package dev.totem.lumen.profile.lumia;

import dev.totem.lumen.integration.*;

import com.mojang.blaze3d.pipeline.PipelineCache;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.RenderPassLayout;
import java.util.LinkedHashSet;
import java.util.Set;
import dev.totem.lumen.render.ProfilePreparation.Status;
import dev.totem.lumen.render.RendererSettings;
import java.util.function.IntSupplier;

public final class LumiaPreparation {
    private static final CachedPipelinePreparation preparation = new CachedPipelinePreparation("Lumia");

    private static final CachedPipelinePreparation featurePreparation = new CachedPipelinePreparation("Lumia optional features");

    private static final CachedPipelinePreparation actorPreparation = new CachedPipelinePreparation("Lumia solid terrain actor");
    private static int requestedActorMode;

    private LumiaPreparation() {}

    public static Status status() { return preparation.status(); }

    public static CachedPipelinePreparation.Progress progress() { return preparation.progress(); }

    public static CachedPipelinePreparation.Progress actorProgress() { return actorPreparation.progress(); }

    public static void invalidate() {
        requestedActorMode = 0;
        actorPreparation.invalidate();
        featurePreparation.invalidate();
        preparation.invalidate();
    }

    public static void replaceCache(PipelineCache next) {
        preparation.replaceCache(next);
        actorPreparation.replaceCache(next);
        featurePreparation.replaceCache(next);
    }

    public static boolean installed(RenderPipeline pipeline, RenderPassLayout.Subpass subpass) {
        return subpass != null && preparation.installed(new PipelineCache.Key(pipeline, subpass));
    }

    static int actorMode(int maxQuads) {
        return actorMode(maxQuads, LumiaPipelines.currentQualityFlags());
    }

    static int actorMode(int maxQuads, int baseQuality) {
        if (maxQuads > 0 && maxQuads <= LumiaPipelines.DENSE_QUAD_THRESHOLD) return 0;
        int mode = maxQuads == 0 ? LumiaPipelines.NO_ACTORS : LumiaPipelines.DENSE_ACTORS;
        // 先要求適合目前投影實體數量與面數的版本；這裡只回傳已安裝的模式，讓背景編譯期間仍有通用地形管線可用。
        requestedActorMode = mode;
        return actorPreparation.status() == Status.READY ? mode : 0;
    }

    public static void tick() {
        tick(RendererSettings.betaRendering(), LumiaPipelines::currentQualityFlags);
    }

    static void tick(boolean enabled, IntSupplier qualityFlags) {
        preparation.tick(enabled, sources -> variants(sources, qualityFlags.getAsInt(), Group.TERRAIN, 0));
        boolean baseAvailable = enabled && preparation.status() == Status.READY && !preparation.busy();
        featurePreparation.tick(baseAvailable,
                sources -> variants(sources, qualityFlags.getAsInt(), Group.FEATURES, 0));
        // Optional actor-specialized terrain shaders never block terrain or feature preparation.
        boolean actorsAvailable = baseAvailable && !featurePreparation.busy() && requestedActorMode != 0;
        actorPreparation.tick(actorsAvailable,
                sources -> variants(sources, qualityFlags.getAsInt(), Group.ACTORS, requestedActorMode));
    }

    private enum Group { TERRAIN, FEATURES, ACTORS }

    private static Set<PipelineCache.Key> variants(Set<PipelineCache.Key> sources, int quality,
                                                    Group group, int mode) {
        var results = new LinkedHashSet<PipelineCache.Key>();
        if (group != Group.FEATURES && sources.stream().map(PipelineCache.Key::pipeline)
                .noneMatch(source -> LumiaPipelines.nativeTerrain(source)
                        && (group != Group.ACTORS || LumiaPipelines.solidTerrain(source)))) return results;
        for (var source : sources) {
            boolean terrain = LumiaPipelines.nativeTerrain(source.pipeline());
            if ((group == Group.FEATURES && terrain) || (group != Group.FEATURES && !terrain)) continue;
            var generated = group == Group.ACTORS
                    ? LumiaPipelines.actorPreparationVariants(java.util.List.of(source.pipeline()), quality, mode)
                    : LumiaPipelines.preparationVariants(java.util.List.of(source.pipeline()), quality);
            for (var pipeline : generated) {
                var subpass = (pipeline == LumiaProbeCache.pipelineFor(true) || pipeline == LumiaProbeCache.pipelineFor(false))
                        ? LumiaProbeCache.PROBE_LAYOUT.subpass(0) : source.subpass();
                results.add(new PipelineCache.Key(pipeline, subpass));
            }
        }
        return results;
    }
}
