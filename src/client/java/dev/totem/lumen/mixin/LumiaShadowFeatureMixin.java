package dev.totem.lumen.mixin;

import dev.totem.lumen.profile.lumia.LumiaActors;
import net.minecraft.client.renderer.feature.ShadowFeatureRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Suppress the whole vanilla ground-decal batch before its vertex builder is allocated. */
@Mixin(ShadowFeatureRenderer.class)
abstract class LumiaShadowFeatureMixin {
    @Inject(method = "buildGroup", at = @At("HEAD"), cancellable = true)
    private void totemLumen$skipWorldShadowBatch(CallbackInfo ci) {
        if (LumiaActors.suppressVanillaShadow()) ci.cancel();
    }
}
