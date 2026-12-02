package dev.totem.lumen.mixin;

import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.blaze3d.resource.GraphicsResourceAllocator;
import dev.totem.lumen.vulkan.P5StableLookupRenderer;
import dev.totem.lumen.render.HybridTerrainPolicy;
import dev.totem.lumen.profile.lumia.LumiaScene;
import dev.totem.lumen.profile.lumia.LumiaEntityGeometry;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import dev.totem.lumen.profile.raster.RasterLightingRenderer;
import dev.totem.lumen.profile.raster.RasterMaterialCapture;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.joml.Vector4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Replaces Minecraft's level drawing phase after Totem Lumen has a complete frame.
 *
 * <p>Minecraft 26.3 separates level extraction from level drawing. Cancelling this method therefore
 * removes terrain/entities/sky/weather/particles from the vanilla GPU path without stopping the
 * extraction callbacks Totem Lumen uses to build its own immutable scene.</p>
 */
@Mixin(LevelRenderer.class)
public abstract class LevelRendererTakeoverMixin {
    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private void totemLumen$replaceVanillaWorldDrawing(
            GraphicsResourceAllocator resourceAllocator,
            boolean renderOutline,
            CameraRenderState cameraState,
            GpuBufferSlice terrainFog,
            Vector4f fogColor,
            boolean shouldRenderSky,
            boolean shouldRenderWeather,
            CallbackInfo ci
    ) {
        RasterMaterialCapture.beginFrame();
        if (HybridTerrainPolicy.ENABLED || !P5StableLookupRenderer.readyForWorldTakeover()) {
            return;
        }

        // 完整 Totem 畫面就緒後，先畫到 Minecraft 的世界目標再取消原版世界繪製。HUD 仍走之後的階段，因此 F1 只會隱藏介面。
        P5StableLookupRenderer.presentToWorldTarget();
        ci.cancel();
    }

    @Inject(method = "submitEntities", at = @At("HEAD"))
    private void totemLumen$selectShadowCasters(PoseStack pose, LevelRenderState level,
            SubmitNodeCollector collector, CallbackInfo ci) {
        LumiaEntityGeometry.select(level.entityRenderStates);
    }

    // Native feature preparation has emitted the posed vertices; world passes have not started yet.
    @Inject(method = "render", at = @At(value = "INVOKE", shift = At.Shift.AFTER,
            target = "Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher;prepareFrame("
                    + "Lnet/minecraft/client/renderer/SubmitNodeStorage;)"
                    + "Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher$PreparedFrame;"))
    private void totemLumen$prepareLumiaScene(GraphicsResourceAllocator allocator, boolean outline,
            CameraRenderState camera, GpuBufferSlice fog, Vector4f fogColor, boolean sky, boolean weather,
            CallbackInfo ci) {
        LumiaScene.beginFrame(camera);
    }

    @Inject(method = "render", at = @At("RETURN"))
    private void totemLumen$compositeNearLighting(
            GraphicsResourceAllocator resourceAllocator, boolean renderOutline,
            CameraRenderState cameraState, GpuBufferSlice terrainFog, Vector4f fogColor,
            boolean shouldRenderSky, boolean shouldRenderWeather, CallbackInfo ci
    ) {
        if (HybridTerrainPolicy.ENABLED) P5StableLookupRenderer.presentHybridTerrain(cameraState);
        RasterMaterialCapture.render();
        RasterLightingRenderer.render(cameraState);
    }
}
