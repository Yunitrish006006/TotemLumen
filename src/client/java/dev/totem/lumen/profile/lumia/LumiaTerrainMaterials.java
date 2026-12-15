package dev.totem.lumen.profile.lumia;

import dev.totem.lumen.integration.*;

import net.fabricmc.fabric.api.client.renderer.v1.mesh.MutableQuadView;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import java.util.concurrent.ConcurrentHashMap;

/** Encodes the surface response above the native block-light byte in Lumia terrain meshes. */
public final class LumiaTerrainMaterials {
    private static volatile ConcurrentHashMap<Block, Integer> metalTags = new ConcurrentHashMap<>();

    private LumiaTerrainMaterials() {}

    public static void invalidate() {
        metalTags = new ConcurrentHashMap<>();
    }

    public static void tagTerrain(MutableQuadView quad, BlockState state) {
        // 藉由頂點光照欄位的高位元，讓地形 shader 辨認玻璃、金屬與平面。重新編碼時要一併核對 lumia_terrain.vsh 的解碼。
        int glass = LumiaGlassMaterials.id(state);
        int tag;
        if (glass >= 0) {
            tag = LumiaGlassMaterials.terrainTag(glass);
            quad.chunkLayer(ChunkSectionLayer.TRANSLUCENT);
        } else {
            tag = metalTags.computeIfAbsent(state.getBlock(), LumiaTerrainMaterials::metalTag);
        }
        // Use one unused material bit to certify a true axis-aligned sixteenth-block plane.
        // Perspective interpolation alone cannot prove that the original model was planar.
        int axis = quad.faceNormal().maxComponent();
        float plane = quad.posByIndex(0, axis);
        if (plane * 16f == Math.round(plane * 16f)
                && plane == quad.posByIndex(1, axis) && plane == quad.posByIndex(2, axis)
                && plane == quad.posByIndex(3, axis)) tag |= 1 << 15;
        if (tag == 0) return;
        for (int vertex = 0; vertex < 4; vertex++) {
            quad.lightmap(vertex, quad.lightmap(vertex) | tag);
        }
    }

    /** Encodes water without consuming Fabric's tint-alpha or vertex-color channels. */
    public static int waterFaceTag(float y0, float y1, float y2, float y3) {
        return y0 == y1 && y0 == y2 && y0 == y3 ? 255 : 127;
    }

    /** Only the top byte of 26.4's packed position belongs to Lumia. */
    public static int packedPositionTag(int packedPosition, int tag) {
        if ((packedPosition & 0xff000000) != 0 || tag < 0 || tag > 255) {
            throw new IllegalArgumentException("Invalid Lumia terrain tag or occupied position byte");
        }
        return packedPosition | (tag << 24);
    }

    public static int waterLight(int light, int shade, float y0, float y1, float y2, float y3) {
        // Certify the whole quad before interpolation. A triangle of a sloping
        // quad can still produce a perfectly horizontal derivative normal.
        int plane = shade != 0 && y0 == y1 && y0 == y2 && y0 == y3 ? 1 << 15 : 0;
        return light | (shade << 24) | plane;
    }

    private static int metalTag(Block block) {
        // These three material properties are block-wide, including resource pack overrides.
        var material = MinecraftMaterialResolver.resolve(block.defaultBlockState());
        float response = material.metallic() * (1f - material.roughness()) * material.reflectionScale();
        // Bit 8 identifies glass. Bits 9..14 carry a metal response on other surfaces.
        return Math.round(Math.clamp(response, 0f, 1f) * 63f) << 9;
    }
}
