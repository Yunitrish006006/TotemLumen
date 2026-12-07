package dev.totem.lumen.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.totem.lumen.integration.RgbDoorScene;
import dev.totem.lumen.profile.rgb.RgbDoorMesh;
import dev.totem.lumen.profile.lumia.LumiaTerrainMaterials;
import dev.totem.lumen.profile.lumia.LumiaPipelines;
import dev.totem.lumen.profile.rgb.VanillaRgbLighting;
import dev.totem.lumen.render.RendererSettings;
import net.fabricmc.fabric.api.client.renderer.v1.Renderer;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.MutableQuadView;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadEmitter;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadTransform;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.util.RandomSource;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Unique;
import java.util.function.Predicate;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.CardinalLighting;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Hooks Fabric Indigo's actual terrain quad transform path used by the development client. */
@Mixin(targets = "net.fabricmc.fabric.impl.client.indigo.renderer.render.AltModelBlockRendererImpl", remap = false)
public abstract class VanillaRgbIndigoLightingMixin {
    @Shadow private BlockAndTintGetter level;
    @Shadow private BlockPos pos;
    @Shadow private BlockState blockState;

    @Shadow @Final private Vector3f offset;
    @Unique private QuadEmitter totemLumen$output;
    @Unique private QuadEmitter totemLumen$relay;
    @Unique private RgbDoorScene.Local totemLumen$scene;

    @WrapOperation(method = "tesselateBlock", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/block/dispatch/BlockStateModel;emitQuads(Lnet/fabricmc/fabric/api/client/renderer/v1/mesh/QuadEmitter;Lnet/minecraft/client/renderer/block/BlockAndTintGetter;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/util/RandomSource;Ljava/util/function/Predicate;)V"))
    private void totemLumen$stageDoorQuads(BlockStateModel model, QuadEmitter output, BlockAndTintGetter world,
            BlockPos block, BlockState state, RandomSource random, Predicate<Direction> cull, Operation<Void> emit) {
        var scene = world instanceof RenderSectionRegion
                && RendererSettings.renderProfile() == RendererSettings.RenderProfile.MINECRAFT_RGB
                ? RgbDoorScene.local(block) : null;
        if (scene == null) {
            emit.call(model, output, world, block, state, random, cull);
            return;
        }
        // Move this renderer's transform to a separate emitter. It culls, shades, and tints
        // each original quad once. Tiles can then use the original sink and its remaining transforms.
        var renderer = (QuadTransform)(Object)this;
        if (totemLumen$relay == null) {
            // The sink is installed only while the block emits. A terrain worker may reuse this
            // relay across sections/worlds without retaining a previous section emitter.
            totemLumen$relay = Renderer.get().quadEmitter(quad -> totemLumen$output.copyFrom(quad).emit());
        }
        var relay = totemLumen$output == null ? totemLumen$relay :
                Renderer.get().quadEmitter(quad -> output.copyFrom(quad).emit());
        relay.clear();
        relay.pushTransform(renderer);
        var oldOutput = totemLumen$output;
        var oldScene = totemLumen$scene;
        output.popTransform();
        try {
            totemLumen$output = output;
            totemLumen$scene = scene;
            emit.call(model, relay, world, block, state, random, cull);
        } finally {
            totemLumen$output = oldOutput;
            totemLumen$scene = oldScene;
            output.pushTransform(renderer);
            relay.popTransform();
        }
    }

    // Indigo shades authored vertex colours in place before multiplying the biome tint.
    @ModifyArg(method = "shadeQuad", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/util/ARGB;scaleRGB(IF)I"), index = 1, require = 2)
    private float totemLumen$ambientFactor(float shade) {
        return RendererSettings.lumiaEnabled() ? 1.0f : shade;
    }

    @ModifyExpressionValue(method = "shadeQuad", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/block/BlockAndTintGetter;cardinalLighting()Lnet/minecraft/world/level/CardinalLighting;"))
    private CardinalLighting totemLumen$directionalFactor(CardinalLighting light) {
        return RendererSettings.lumiaEnabled() ? LumiaPipelines.NEUTRAL_CARDINAL : light;
    }

    // Indigo translates model-local vertices into section-local coordinates at the end of
    // transform(). RGB sampling needs model-local coordinates so it can add the world block
    // position exactly once; sampling at TAIL looked up the wrong light voxels.
    @Inject(
            method = "transform",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/fabricmc/fabric/api/client/renderer/v1/mesh/MutableQuadView;translate(FFF)Lnet/fabricmc/fabric/api/client/renderer/v1/mesh/MutableQuadView;",
                    shift = At.Shift.BEFORE
            ),
            require = 1, cancellable = true
    )
    private void totemLumen$applyRgb(MutableQuadView quad, CallbackInfoReturnable<Boolean> cir) {
        if (RendererSettings.lumiaEnabled() && level instanceof RenderSectionRegion) {
            LumiaTerrainMaterials.tagTerrain(quad, blockState);
        }
        if (totemLumen$scene != null) {
            RgbDoorMesh.indigo(totemLumen$scene, pos, blockState, level, quad, totemLumen$output, offset);
            // Already translated and submitted each rectangle directly to the original sink.
            cir.setReturnValue(false);
            return;
        }
        Direction face = quad.cullFace() != null ? quad.cullFace() : quad.nominalFace();
        VanillaRgbLighting.applySurfaceTint(quad, level, blockState, pos, face);
    }
}
