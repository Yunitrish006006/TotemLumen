package dev.totem.lumen.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import dev.totem.lumen.profile.lumia.LumiaActors;
import dev.totem.lumen.profile.lumia.LumiaPipelines;
import dev.totem.lumen.profile.lumia.LumiaScene;
import net.minecraft.client.renderer.CloudRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(CloudRenderer.class)
public abstract class LumiaCloudDrawMixin {
    private static final String DRAW = "render("
            + "Lcom/mojang/renderpearl/api/commands/RenderPass;Lcom/mojang/blaze3d/pipeline/RenderPipeline;)V";

    @ModifyVariable(method = DRAW, at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private RenderPipeline totemLumen$selectCloudMaterial(RenderPipeline original, @Local(argsOnly = true) RenderPass pass) {
        return LumiaActors.active() ? LumiaActors.variant(original, pass.activeSubpass()) : original;
    }

    @Inject(method = DRAW, at = @At(value = "INVOKE", shift = At.Shift.AFTER,
            target = "Lcom/mojang/renderpearl/api/commands/RenderPass;setPipeline(Lcom/mojang/renderpearl/api/pipeline/CompiledRenderPipeline;)V"))
    private void totemLumen$bindCloudScene(RenderPass pass, RenderPipeline selected, CallbackInfo ci) {
        // 雲有自己的原生 draw。選到 Lumia 管線時要補綁當幀的光照資料，讓雲跟地形使用相同的日照。
        if (selected instanceof LumiaPipelines) LumiaScene.bind(pass);
    }
}
