package dev.totem.lumen.profile.lumia;

import dev.totem.lumen.integration.*;

import com.mojang.blaze3d.vertex.MeshData;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;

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
        var layer = ChunkSectionLayer.TRANSLUCENT;
        return untagged(mesh.vertexBuffer(), mesh.drawState().vertexCount(),
                layer.vertexBufferFaceSize(), layer.vertexBufferBakedFaceSize());
    }

    // The tag writer must initialize every face; without that invariant this cannot prove absence.
    static boolean untagged(ByteBuffer vertices, int count, int faceSize, int bakedFaceSize) {
        if (vertices.order() != ByteOrder.nativeOrder() || count < 0 || count % 4 != 0
                || faceSize < 24 || bakedFaceSize < 48 || bakedFaceSize % 4 != 0) return false;
        int faceCount = count / 4;
        long faceBytes = (long) faceCount * faceSize;
        if (faceBytes > vertices.remaining() || (vertices.remaining() - faceBytes) % bakedFaceSize != 0) return false;
        int bakedCount = (int) ((vertices.remaining() - faceBytes) / bakedFaceSize);
        for (int i = 0; i < faceCount; i++) {
            int face = vertices.position() + i * faceSize;
            int index = vertices.getInt(face + 20);
            if (index < 0 || index >= bakedCount) return false;
            int tag = vertices.getInt(face) >>> 24;
            if (tag != 127 && tag != 255 && (tag & 1) != 0) return false;
        }
        return true;
    }
}
