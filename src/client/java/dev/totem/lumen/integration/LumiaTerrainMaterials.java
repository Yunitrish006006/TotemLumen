package dev.totem.lumen.integration;

import net.fabricmc.fabric.api.client.renderer.v1.mesh.MutableQuadView;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import java.util.concurrent.ConcurrentHashMap;

/** Encodes Lumia surface response and cardinal face geometry above the two native light bytes. */
public final class LumiaTerrainMaterials {
    private static volatile ConcurrentHashMap<Block, Integer> metalTags = new ConcurrentHashMap<>();

    private LumiaTerrainMaterials() {}

    static void invalidate() {
        metalTags = new ConcurrentHashMap<>();
    }

    public static void tagTerrain(MutableQuadView quad, BlockState state) {
        int glass = LumiaGlassMaterials.id(state);
        int tag;
        if (glass >= 0) {
            tag = LumiaGlassMaterials.terrainTag(glass);
            quad.chunkLayer(ChunkSectionLayer.TRANSLUCENT);
        } else {
            tag = metalTags.computeIfAbsent(state.getBlock(), LumiaTerrainMaterials::metalTag);
        }
        int face = cardinalFace(quad);
        int axis = (face - 1) / 2;
        int tangentU = axis == 0 ? 1 : 0;
        int tangentV = axis == 2 ? 1 : 2;
        float centerU = face == 0 ? 0 : center(quad, tangentU);
        float centerV = face == 0 ? 0 : center(quad, tangentV);
        for (int vertex = 0; vertex < 4; vertex++) {
            int packed = (quad.lightmap(vertex) & ~0x7f000000) | tag;
            if (face != 0) {
                int u = inwardSign(centerU, quad.posByIndex(vertex, tangentU));
                int v = inwardSign(centerV, quad.posByIndex(vertex, tangentV));
                packed |= (face << 24) | (u << 27) | (v << 29);
            }
            quad.lightmap(vertex, packed);
        }
    }

    // Check all four positions as a twisted quad can still have a cardinal average normal.
    private static int cardinalFace(MutableQuadView quad) {
        var normal = quad.faceNormal();
        int axis = normal.maxComponent();
        float component = normal.get(axis);
        if (!(Math.abs(component) > .99999f)) return 0;
        float plane = quad.posByIndex(0, axis);
        for (int vertex = 1; vertex < 4; vertex++) {
            if (quad.posByIndex(vertex, axis) != plane) return 0;
        }
        return axis * 2 + (component > 0 ? 1 : 2);
    }

    private static float center(MutableQuadView quad, int axis) {
        return .25f * (quad.posByIndex(0, axis) + quad.posByIndex(1, axis)
                + quad.posByIndex(2, axis) + quad.posByIndex(3, axis));
    }

    private static int inwardSign(float center, float coordinate) {
        return center > coordinate ? 1 : center < coordinate ? 2 : 0;
    }

    private static int metalTag(Block block) {
        // These three material properties are block-wide, including resource pack overrides.
        var material = MinecraftMaterialResolver.resolve(block.defaultBlockState());
        float response = material.metallic() * (1f - material.roughness()) * material.reflectionScale();
        // Bit 8 identifies glass. Bits 9..14 carry a metal response on other surfaces.
        return Math.round(Math.clamp(response, 0f, 1f) * 63f) << 9;
    }
}
