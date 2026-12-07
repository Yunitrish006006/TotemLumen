package dev.totem.lumen.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.QuadInstance;
import dev.totem.lumen.integration.RgbDoorScene;
import dev.totem.lumen.profile.rgb.RgbDoorMesh;
import dev.totem.lumen.profile.rgb.VanillaRgbLighting;
import dev.totem.lumen.render.RendererSettings;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.BlockQuadOutput;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Applies RGB to the final culled, shaded and tinted quad before vanilla appends terrain vertices. */
@Mixin(ModelBlockRenderer.class)
public abstract class VanillaRgbLightingMixin {
    @WrapOperation(method = "putQuadWithTint", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/block/BlockQuadOutput;put(FFFLnet/minecraft/client/resources/model/geometry/BakedQuad;Lcom/mojang/blaze3d/vertex/QuadInstance;)V"))
    private void totemLumen$applyRgbSurfaceColor(BlockQuadOutput output, float x, float y, float z,
            BakedQuad quad, QuadInstance instance, Operation<Void> put,
            @Local(argsOnly = true) BlockAndTintGetter world, @Local(argsOnly = true) BlockState state,
            @Local(argsOnly = true) BlockPos pos) {
        if (world instanceof RenderSectionRegion && RendererSettings.renderProfile() == RendererSettings.RenderProfile.MINECRAFT_RGB) {
            var scene = RgbDoorScene.local(pos);
            if (scene != null) {
                RgbDoorMesh.vanilla(scene, pos, state, world, quad, instance,
                        (dx, dy, dz, tile, shade) -> put.call(output, dx, dy, dz, tile, shade), x, y, z);
                return;
            }
        }
        VanillaRgbLighting.applySurfaceTint(instance, world, state, pos, quad, quad.direction());
        put.call(output, x, y, z, quad, instance);
    }
}
