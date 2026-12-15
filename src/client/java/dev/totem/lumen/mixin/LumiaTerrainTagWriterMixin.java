package dev.totem.lumen.mixin;

import dev.totem.lumen.integration.LumiaFluidTagContext;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.QuadInstance;
import com.mojang.blaze3d.vertex.SectionBufferBuilder;
import dev.totem.lumen.render.RendererSettings;
import dev.totem.lumen.profile.lumia.LumiaTerrainMaterials;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadView;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import org.lwjgl.system.MemoryUtil;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

/** Adds the Lumia tag to the unused byte in 26.4's packed terrain face position. */
@Mixin(value = SectionBufferBuilder.class, priority = 900)
public abstract class LumiaTerrainTagWriterMixin {
    @Shadow @Final private ByteBufferBuilder buffer;
    @Shadow @Final private ChunkSectionLayer layer;

    @WrapMethod(method = "addFluidQuad")
    private void totemLumen$tagFluid(float x, float y, float z, BakedQuad quad,
                                    int color, int brightness, int light, Operation<Void> original) {
        int tag = LumiaFluidTagContext.tag();
        if (tag == 0) {
            original.call(x, y, z, quad, color, brightness, light);
            return;
        }
        long before = ((ByteBufferBuilderAccessor) buffer).totemLumen$writeOffset();
        original.call(x, y, z, quad, color, brightness, light);
        totemLumen$writeTag(before, tag);
    }

    // Fabric adds this public overload to SectionBufferBuilder. Its private writer and
    // baked-quad cache differ from vanilla, but this overload appends exactly one face.
    @WrapMethod(method = "addQuad(FFFLnet/fabricmc/fabric/api/client/renderer/v1/mesh/QuadView;Lcom/mojang/blaze3d/vertex/QuadInstance;)V", remap = false)
    private void totemLumen$tagFabric(float x, float y, float z, QuadView quad,
                                     QuadInstance instance, Operation<Void> original) {
        int tag = RendererSettings.lumiaEnabled() ? (quad.lightmap(0) >>> 8) & 0xff : 0;
        if (tag == 0) {
            original.call(x, y, z, quad, instance);
            return;
        }
        long before = ((ByteBufferBuilderAccessor) buffer).totemLumen$writeOffset();
        original.call(x, y, z, quad, instance);
        totemLumen$writeTag(before, tag);
    }

    @Unique
    private void totemLumen$writeTag(long before, int tag) {
        var accessor = (ByteBufferBuilderAccessor) buffer;
        long after = accessor.totemLumen$writeOffset();
        if (after - before != layer.vertexBufferFaceSize() || layer.vertexBufferFaceSize() != 32
                || accessor.totemLumen$pointer() == 0) {
            throw new IllegalStateException("Unexpected 26.4 terrain face layout while writing Lumia material");
        }
        long address = accessor.totemLumen$pointer() + before;
        int packedPosition = MemoryUtil.memGetInt(address);
        if ((packedPosition & 0xff000000) != 0) {
            throw new IllegalStateException("Terrain position tag byte is not empty");
        }
        MemoryUtil.memPutInt(address, LumiaTerrainMaterials.packedPositionTag(packedPosition, tag));
    }
}
