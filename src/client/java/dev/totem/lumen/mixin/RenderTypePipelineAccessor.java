package dev.totem.lumen.mixin;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import net.minecraft.client.renderer.rendertype.RenderType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Exposes the ordinary pipeline used by RenderType before any OIT-stage substitution. */
@Mixin(RenderType.class)
public interface RenderTypePipelineAccessor {
    @Accessor("nonOitPipeline")
    RenderPipeline totemLumen$nonOitPipeline();
}
