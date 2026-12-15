package dev.totem.lumen.mixin;

import com.mojang.blaze3d.pipeline.PipelineCache;
import com.mojang.blaze3d.pipeline.PipelineBuilder;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import com.mojang.blaze3d.pipeline.ShaderSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.Map;

@Mixin(PipelineCache.class)
public interface LumiaPipelineCacheAccessor {
    @Accessor("pipelineBuilder")
    PipelineBuilder totemLumen$pipelineBuilder();

    @Accessor("shaderSource")
    ShaderSource totemLumen$shaderSource();

    @Accessor("cache")
    Map<PipelineCache.Key, CompiledRenderPipeline> totemLumen$compiled();
}
