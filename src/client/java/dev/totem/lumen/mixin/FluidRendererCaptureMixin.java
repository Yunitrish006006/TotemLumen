package dev.totem.lumen.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.totem.lumen.integration.FluidRenderGeometryCapture;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalIntRef;
import dev.totem.lumen.render.RendererSettings;
import net.minecraft.tags.FluidTags;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.FluidRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Captures Minecraft 26.3's renderer-resolved fluid faces without reimplementing fluid heights. */
@Mixin(FluidRenderer.class)
public abstract class FluidRendererCaptureMixin {
    // Minecraft scales the tint immediately before emitting each face. Keep its
    // directional shade with water vertices so lighting can change without remeshing.
    @ModifyArg(method = "tesselate", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/util/ARGB;scaleRGB(IF)I"), index = 1, require = 3)
    private float totemLumen$fluidShade(float shade, @Local(argsOnly = true) FluidState fluid,
            @Share("waterShade") LocalIntRef waterShade) {
        if (!RendererSettings.lumiaEnabled()) return shade;
        if (fluid.is(FluidTags.WATER)) {
            waterShade.set(1 + Math.round(Math.clamp(shade, 0f, 1f) * 254f));
        }
        return 1f;
    }

    @ModifyArg(method = "tesselate", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/block/FluidRenderer;addFace(Lcom/mojang/blaze3d/vertex/VertexConsumer;FFFFFFFFFFFFFFFFFFFFIIZ)V"),
            index = 22, require = 3)
    private int totemLumen$tagWater(VertexConsumer builder,
            float x0, float y0, float z0, float u0, float v0,
            float x1, float y1, float z1, float u1, float v1,
            float x2, float y2, float z2, float u2, float v2,
            float x3, float y3, float z3, float u3, float v3,
            int color, int light, boolean addBackFace, @Share("waterShade") LocalIntRef waterShade) {
        // The native sky light occupies bits 16..23. Zero in the high byte is ordinary terrain.
        int shade = waterShade.get();
        // Certify the whole emitted quad before interpolation. Even a triangle of a
        // sloping quad can appear perfectly horizontal from fragment derivatives.
        int meshPlane = shade != 0 && y0 == y1 && y0 == y2 && y0 == y3 ? 0x8000 : 0;
        return light | (shade << 24) | meshPlane;
    }

    @Inject(method = "tesselate", at = @At("HEAD"))
    private void totemLumen$beginFluidCapture(
            BlockAndTintGetter level,
            BlockPos pos,
            FluidRenderer.Output output,
            BlockState blockState,
            FluidState fluidState,
            CallbackInfo ci
    ) {
        FluidRenderGeometryCapture.begin(pos, blockState, fluidState);
    }

    @ModifyExpressionValue(
            method = "tesselate",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/color/block/BlockTintSource;colorInWorld(Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/client/renderer/block/BlockAndTintGetter;Lnet/minecraft/core/BlockPos;)I"
            )
    )
    private int totemLumen$captureFluidTint(int original) {
        FluidRenderGeometryCapture.tint(original);
        return original;
    }

    @Inject(method = "addFace", at = @At("HEAD"))
    private void totemLumen$captureFluidFace(
            VertexConsumer builder,
            float x0, float y0, float z0, float u0, float v0,
            float x1, float y1, float z1, float u1, float v1,
            float x2, float y2, float z2, float u2, float v2,
            float x3, float y3, float z3, float u3, float v3,
            int color,
            int lightCoords,
            boolean addBackFace,
            CallbackInfo ci
    ) {
        FluidRenderGeometryCapture.face(
                x0, y0, z0, u0, v0,
                x1, y1, z1, u1, v1,
                x2, y2, z2, u2, v2,
                x3, y3, z3, u3, v3,
                color,
                addBackFace
        );
    }

    @Inject(method = "tesselate", at = @At("RETURN"))
    private void totemLumen$endFluidCapture(
            BlockAndTintGetter level,
            BlockPos pos,
            FluidRenderer.Output output,
            BlockState blockState,
            FluidState fluidState,
            CallbackInfo ci
    ) {
        FluidRenderGeometryCapture.end();
    }
}
