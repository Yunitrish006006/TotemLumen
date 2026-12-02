package dev.totem.lumen.mixin;

import dev.totem.lumen.profile.lumia.LumiaGlassDemand;
import dev.totem.lumen.profile.lumia.LumiaWaterPlanes;
import dev.totem.lumen.render.RendererSettings;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.SectionCompiler;
import net.minecraft.client.renderer.chunk.TranslucencyPointOfView;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(CompiledSectionMesh.class)
abstract class LumiaCompiledGlassMixin implements LumiaGlassDemand, LumiaWaterPlanes.Source {
    @Unique private boolean totemLumen$untagged;

    @Unique private long[] totemLumen$water;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void totemLumen$classify(TranslucencyPointOfView view, SectionCompiler.Results results,
                                     long start, CallbackInfo ci) {
        var translucent = results.renderedLayers.get(ChunkSectionLayer.TRANSLUCENT);
        if (translucent != null && RendererSettings.lumiaEnabled()) {
            totemLumen$water = LumiaWaterPlanes.capture(translucent);
            totemLumen$untagged = LumiaGlassDemand.glassFree(translucent);
        }
    }

    @Override public long[] totemLumen$waterPlanes() { return totemLumen$water; }

    @Override public boolean totemLumen$glassFree() { return totemLumen$untagged; }
}
