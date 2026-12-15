package dev.totem.lumen.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.commands.RenderPass;
import dev.totem.lumen.profile.lumia.LumiaGlassBackground;
import dev.totem.lumen.profile.lumia.LumiaGlassDemand;
import dev.totem.lumen.profile.lumia.LumiaGlassShaders;
import dev.totem.lumen.profile.lumia.LumiaScene;
import dev.totem.lumen.render.RendererSettings;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LevelTargetBundle;
import net.minecraft.client.renderer.RenderPassLayouts;
import com.mojang.renderpearl.api.textures.FilterMode;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.SectionMesh;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Optional;
import java.util.OptionalDouble;

@Mixin(LevelRenderer.class)
abstract class LumiaGlassBackgroundMixin {
    @Shadow @Final private LevelTargetBundle targets;

    // Render-thread scratch for the native extractor shared by direct and indirect batches.
    @Unique private boolean totemLumen$glassFree;

    @Inject(method = "extractSectionDrawGroups", at = @At("HEAD"))
    private void totemLumen$beginExtraction(CallbackInfoReturnable<Integer> ci) {
        totemLumen$glassFree = LumiaGlassShaders.active() && RendererSettings.lumiaEnabled();
    }

    @ModifyExpressionValue(method = "extractSectionDrawGroups", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/chunk/ChunkSectionLayer;translucent()Z"))
    private boolean totemLumen$inspectDraw(boolean translucent, @Local SectionMesh mesh) {
        // Vanilla has already accepted this layer's draw and upload slice at this point.
        if (translucent && totemLumen$glassFree) {
            totemLumen$glassFree = mesh.getClass() == CompiledSectionMesh.class && LumiaGlassDemand.glassFree(mesh);
        }
        return translucent;
    }

    @Inject(method = {"prepareChunkRenders", "prepareChunkRendersIndirect"}, at = @At("HEAD"))
    private void totemLumen$beginBatch(CallbackInfoReturnable<ChunkSectionsToRender> ci) {
        totemLumen$glassFree = false;
    }

    @Inject(method = {"prepareChunkRenders", "prepareChunkRendersIndirect"}, at = @At("RETURN"))
    private void totemLumen$finishBatch(CallbackInfoReturnable<ChunkSectionsToRender> ci) {
        var chunks = ci.getReturnValue();
        if (chunks instanceof ChunkSectionsToRender.DrawSeparate || chunks instanceof ChunkSectionsToRender.DrawIndirect) {
            ((LumiaGlassDemand.Batch) chunks).totemLumen$setGlassFree(totemLumen$glassFree);
        }
    }

    // Classic normally draws into the still-open opaque pass. Run the same draw after
    // that pass closes so the two attachment copies are legal on Vulkan and MoltenVK.
    @WrapOperation(method = "lambda$addMainPass$0", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/LevelRenderer;executeClassicTransparency(Lnet/minecraft/client/renderer/chunk/ChunkSectionsToRender;Lnet/minecraft/client/renderer/chunk/ChunkSectionsToRender$ImprovedFogTextures;Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher$PreparedFrame;Lcom/mojang/renderpearl/api/commands/RenderPass;Z)V"))
    private void totemLumen$deferClassic(LevelRenderer renderer, ChunkSectionsToRender chunks,
            ChunkSectionsToRender.ImprovedFogTextures fogTextures, FeatureRenderDispatcher.PreparedFrame features,
            RenderPass opaquePass, boolean waterMask, Operation<Void> draw,
            @Share("lumiaClassic") LocalRef<Runnable> deferred) {
        if (!LumiaScene.ready() || LumiaGlassDemand.glassFree(chunks)) {
            draw.call(renderer, chunks, fogTextures, features, opaquePass, waterMask);
            return;
        }
        var target = targets.main.get();
        // 等不透明 pass 關閉後才複製顏色與深度。玻璃折射因此能讀取它後面的場景，也能避免在附件仍被寫入時複製它。
        deferred.set(() -> {
            LumiaGlassBackground.capture(target);
            try (var pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(
                    () -> "Lumia classic transparency", RenderPassLayouts.COLOR_DEPTH, target.getColorTextureView(), Optional.empty(),
                    target.getDepthTextureView(), OptionalDouble.empty())) {
                RenderSystem.bindDefaultUniforms(pass);
                pass.setUniform("WaterMaskSampler", targets.waterMask.get().getColorTextureView(),
                        RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
                draw.call(renderer, chunks, fogTextures, features, pass, waterMask);
            } finally {
                LumiaGlassBackground.endTransparency();
            }
        });
    }

    @Inject(method = "lambda$addMainPass$0", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/LevelRenderer;executeOutline(Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher$PreparedFrame;)V"))
    private void totemLumen$drawDeferredClassic(CallbackInfo ci, @Share("lumiaClassic") LocalRef<Runnable> deferred) {
        if (deferred.get() != null) deferred.get().run();
    }

    @WrapOperation(method = "lambda$addMainPass$0", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/LevelRenderer;executeOit(Lnet/minecraft/client/renderer/chunk/ChunkSectionsToRender;Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher$PreparedFrame;Z)V"))
    private void totemLumen$captureBeforeOit(LevelRenderer renderer, ChunkSectionsToRender chunks,
            FeatureRenderDispatcher.PreparedFrame features, boolean waterMask, Operation<Void> draw) {
        if (!LumiaScene.ready() || LumiaGlassDemand.glassFree(chunks)) {
            draw.call(renderer, chunks, features, waterMask);
            return;
        }
        LumiaGlassBackground.capture(targets.main.get());
        try {
            draw.call(renderer, chunks, features, waterMask);
        } finally {
            LumiaGlassBackground.endTransparency();
        }
    }
}
