package dev.totem.lumen.mixin;

import dev.totem.lumen.integration.FluidRenderGeometryCache;
import dev.totem.lumen.integration.SceneExtractionBridge;
import dev.totem.lumen.integration.ClientGameplayLightPredictor;
import dev.totem.lumen.integration.RasterLightingScene;
import dev.totem.lumen.integration.RgbDoorScene;
import dev.totem.lumen.render.RendererSettings;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Mirrors Minecraft 26.3's client-world block update into Totem Lumen's high-priority
 * section snapshot queue and invalidates exact fluid geometry that depends on the changed cell.
 *
 * <p>ClientLevel.sendBlockUpdated is the canonical client-side bridge that forwards a block
 * state change to LevelRenderer. Fluid corner heights and side visibility depend on neighboring
 * cells, so P14E removes a bounded 3x3x3 capture neighborhood until Minecraft's section mesher
 * emits the replacement fluid faces.</p>
 */
@Mixin(ClientLevel.class)
abstract class ClientLevelBlockUpdateMixin {
    @Inject(method = "sendBlockUpdated", at = @At("HEAD"))
    private void totemLumen$onBlockUpdated(
            BlockPos pos,
            BlockState oldState,
            BlockState newState,
            int updateFlags,
            CallbackInfo ci
    ) {
        if (RendererSettings.rendererEnabled()) FluidRenderGeometryCache.invalidateNeighborhood(pos);
        SceneExtractionBridge.onBlockChanged(pos, updateFlags);
    }

    // Level.setBlock invokes this for each actual state transition, including
    // neighbor shape corrections with flags that suppress sendBlockUpdated.
    @Inject(method = "setBlocksDirty", at = @At("HEAD"))
    private void totemLumen$onStateChanged(BlockPos pos, BlockState oldState, BlockState newState, CallbackInfo ci) {
        if (RendererSettings.renderProfile() == RendererSettings.RenderProfile.MINECRAFT_RGB) {
            RgbDoorScene.blockChanged((ClientLevel) (Object) this, pos, oldState, newState);
            ClientGameplayLightPredictor.onBlockChanged((ClientLevel) (Object) this, pos, oldState, newState);
        }
        RasterLightingScene.onBlockChanged((ClientLevel) (Object) this, pos);
    }
}
