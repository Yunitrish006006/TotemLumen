package dev.totem.lumen.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.QuadInstance;
import dev.totem.lumen.profile.rgb.VanillaRgbLighting;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/** Adds server-rule RGB to emissive vanilla block surfaces without replacing vanilla geometry. */
@Mixin(ModelBlockRenderer.class)
public abstract class VanillaRgbLightingMixin {
    @ModifyArg(
            method = "putQuadWithTint",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/block/BlockQuadOutput;put(FFFLnet/minecraft/client/resources/model/geometry/BakedQuad;Lcom/mojang/blaze3d/vertex/QuadInstance;)V"
            ),
            index = 4
    )
    private QuadInstance totemLumen$applyRgbSurfaceColor(
            QuadInstance instance,
            @Local(argsOnly = true) BlockAndTintGetter world,
            @Local(argsOnly = true) BlockState state,
            @Local(argsOnly = true) BlockPos pos,
            @Local(argsOnly = true) BakedQuad quad
    ) {
        VanillaRgbLighting.applySurfaceTint(instance, world, state, pos, quad, quad.direction());
        return instance;
    }
}
