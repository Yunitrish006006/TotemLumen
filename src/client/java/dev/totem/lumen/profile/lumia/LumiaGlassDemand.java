package dev.totem.lumen.profile.lumia;

import dev.totem.lumen.integration.*;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.renderpearl.api.GpuFormat;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Positive proof that the translucent terrain shader cannot enter its glass branch. */
public interface LumiaGlassDemand {
    boolean totemLumen$glassFree();

    interface Batch extends LumiaGlassDemand {
        void totemLumen$setGlassFree(boolean glassFree);
    }

    static boolean glassFree(Object draw) {
        return draw instanceof LumiaGlassDemand demand && demand.totemLumen$glassFree();
    }

    // Called on the section compiler's CPU buffer before vanilla uploads or releases it.
    static boolean glassFree(MeshData mesh) {
        var state = mesh.drawState();
        var format = state.format();
        if (format != DefaultVertexFormat.BLOCK) return false;
        var uv2 = format.getElement(DefaultVertexFormat.UV2_SEMANTIC_NAME);
        if (uv2 == null || uv2.format() != GpuFormat.RG16_SINT) return false;
        return untagged(mesh.vertexBuffer(), state.vertexCount(), format.getVertexSize(), uv2.offset());
    }

    static boolean untagged(ByteBuffer vertices, int count, int stride, int offset) {
        if (vertices.order() != ByteOrder.nativeOrder() || count < 0 || offset < 0 || stride < Short.BYTES || offset > stride - Short.BYTES
                || (long) count * stride != vertices.remaining()) return false;
        for (int i = 0; i < count; i++) {
            if ((vertices.getShort(vertices.position() + i * stride + offset) & 0x100) != 0) return false;
        }
        return true;
    }
}
