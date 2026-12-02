package dev.totem.lumen.mixin;

import dev.totem.lumen.profile.lumia.LumiaGlassShaders;
import net.minecraft.client.renderer.ShaderManager;
import net.minecraft.server.packs.resources.ResourceManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ShaderManager.class)
abstract class LumiaGlassShaderMixin {
    @Inject(method = "loadConfigs", at = @At("RETURN"))
    private static void totemLumen$checkGlassShaders(ResourceManager resources,
            CallbackInfoReturnable<ShaderManager.Configs> ci) {
        LumiaGlassShaders.verify(resources, ci.getReturnValue());
    }
}
