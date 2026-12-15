package dev.totem.lumen.mixin;

import dev.totem.lumen.integration.LumiaFluidTagContext;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.totem.lumen.integration.FluidRenderGeometryCapture;
import dev.totem.lumen.profile.lumia.LumiaTerrainMaterials;
import dev.totem.lumen.render.RendererSettings;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.FluidRenderer;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.ARGB;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import org.joml.Vector3fc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/** Captures exact fluid faces and scopes Lumia metadata to the synchronous face submission. */
@Mixin(FluidRenderer.class)
public abstract class FluidRendererCaptureMixin {
    @WrapMethod(method = "tesselate")
    private void totemLumen$captureFluid(BlockAndTintGetter level, BlockPos pos, FluidRenderer.Output output,
                                        BlockState blockState, FluidState fluidState, Operation<Void> original) {
        int previous = LumiaFluidTagContext.kind();
        int kind = !RendererSettings.lumiaEnabled() ? LumiaFluidTagContext.NONE
                : fluidState.is(FluidTags.WATER) ? LumiaFluidTagContext.WATER : LumiaFluidTagContext.OTHER;
        LumiaFluidTagContext.kind(kind);
        try {
            FluidRenderGeometryCapture.begin(pos, blockState, fluidState);
            original.call(level, pos, output, blockState, fluidState);
            FluidRenderGeometryCapture.end();
        } catch (Throwable failure) {
            FluidRenderGeometryCapture.abort();
            throw failure;
        } finally {
            LumiaFluidTagContext.kind(previous);
        }
    }

    @ModifyExpressionValue(method = "tesselate", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/color/block/BlockTintSource;colorInWorld(Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/client/renderer/block/BlockAndTintGetter;Lnet/minecraft/core/BlockPos;)I"))
    private int totemLumen$captureFluidTint(int original) {
        FluidRenderGeometryCapture.tint(original);
        return original;
    }

    @WrapMethod(method = "addFace")
    private void totemLumen$captureFace(ChunkSectionLayer layer, FluidRenderer.Output output,
            float x, float y, float z,
            Vector3fc p0, float u0, float v0, Vector3fc p1, float u1, float v1,
            Vector3fc p2, float u2, float v2, Vector3fc p3, float u3, float v3,
            int color, int brightness, int light, Direction direction, boolean backFace,
            Operation<Void> original) {
        FluidRenderGeometryCapture.face(
                totemLumen$sectionCoordinate(x, p0.x()), totemLumen$sectionCoordinate(y, p0.y()), totemLumen$sectionCoordinate(z, p0.z()), u0, v0,
                totemLumen$sectionCoordinate(x, p1.x()), totemLumen$sectionCoordinate(y, p1.y()), totemLumen$sectionCoordinate(z, p1.z()), u1, v1,
                totemLumen$sectionCoordinate(x, p2.x()), totemLumen$sectionCoordinate(y, p2.y()), totemLumen$sectionCoordinate(z, p2.z()), u2, v2,
                totemLumen$sectionCoordinate(x, p3.x()), totemLumen$sectionCoordinate(y, p3.y()), totemLumen$sectionCoordinate(z, p3.z()), u3, v3,
                ARGB.scaleRGB(color, brightness / 255.0f), backFace);
        int previous = LumiaFluidTagContext.tag();
        int kind = LumiaFluidTagContext.kind();
        int tag = kind == LumiaFluidTagContext.WATER
                ? LumiaTerrainMaterials.waterFaceTag(p0.y(), p1.y(), p2.y(), p3.y()) : 0;
        LumiaFluidTagContext.tag(tag);
        try {
            // Lumia shades lava itself; water retains its native shade for the fallback shader.
            int outputBrightness = kind == LumiaFluidTagContext.OTHER ? 255 : brightness;
            original.call(layer, output, x, y, z, p0, u0, v0, p1, u1, v1,
                    p2, u2, v2, p3, u3, v3, color, outputBrightness, light, direction, backFace);
        } finally {
            LumiaFluidTagContext.tag(previous);
        }
    }

    @Unique
    private static float totemLumen$sectionCoordinate(float blockOffset, float localCoordinate) {
        return blockOffset + localCoordinate;
    }

}
