package dev.totem.lumen.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalBooleanRef;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import dev.totem.lumen.profile.lumia.LumiaActors;
import dev.totem.lumen.profile.lumia.LumiaScene;
import net.minecraft.client.renderer.WeatherEffectRenderer;
import net.minecraft.client.renderer.oit.OitStage;
import net.minecraft.client.renderer.state.level.WeatherRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(WeatherEffectRenderer.class)
public abstract class LumiaWeatherDrawMixin {
    private static final String DRAW = "render(Lnet/minecraft/client/renderer/state/level/WeatherRenderState;"
            + "Lcom/mojang/renderpearl/api/commands/RenderPass;Lnet/minecraft/client/renderer/oit/OitStage;)V";

    @ModifyArg(method = DRAW, at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/systems/RenderSystem;getCompiledPipeline(Lcom/mojang/blaze3d/pipeline/RenderPipeline;Lcom/mojang/renderpearl/api/pipeline/RenderPassLayout$Subpass;)Lcom/mojang/renderpearl/api/pipeline/CompiledRenderPipeline;"), index = 0)
    private RenderPipeline totemLumen$selectWeatherMaterial(RenderPipeline original,
            @Share("lumia") LocalBooleanRef selected, @Local(argsOnly = true) RenderPass pass) {
        var pipeline = LumiaActors.active() ? LumiaActors.variant(original, pass.activeSubpass()) : original;
        selected.set(pipeline != original);
        return pipeline;
    }

    @Inject(method = DRAW, at = @At(value = "INVOKE", shift = At.Shift.AFTER,
            target = "Lcom/mojang/renderpearl/api/commands/RenderPass;setPipeline(Lcom/mojang/renderpearl/api/pipeline/CompiledRenderPipeline;)V"))
    private void totemLumen$bindWeatherScene(WeatherRenderState state, RenderPass pass, OitStage stage,
            CallbackInfo ci, @Share("lumia") LocalBooleanRef selected) {
        // 降水使用獨立的繪製流程；在這個 pass 綁定 Lumia 環境，雨雪材質才讀得到本幀場景。
        if (selected.get()) LumiaScene.bind(pass);
    }

}
