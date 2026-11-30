package dev.totem.lumen.gpu;

import java.nio.ByteBuffer;

/** Stackless preorder BVH over contiguous capture-order quads. The GPU visits ties in submission order. */
public final class PosedQuadBvh {
    public static final int LINEAR_LIMIT = 16;
    public static final int LEAF_QUADS = 8;
    private static final int TEXEL_BYTES = 16;
    private static final int NODE_BYTES = 2 * TEXEL_BYTES;
    private static final float PAD = .001f;

    private int[] escape = new int[0];
    private int[] leafQuad = new int[0];

    public static int nodeTexels(int quadCount) {
        if (quadCount <= LINEAR_LIMIT) return 0;
        int leaves = (quadCount + LEAF_QUADS - 1) / LEAF_QUADS;
        return 2 * (2 * leaves - 1);
    }

    /**
     * Append two RGBA32F texels per node after the already-packed vertices. Record the root address in
     * the first vertex's spare w. Topology contains only ordinal ranges, so it is safe to reuse across
     * entity IDs, changed equipment, and poses. Every bound comes from this upload's actual vertices.
     */
    public int refit(ByteBuffer atlas, int firstQuad, int quadCount, int rootTexel) {
        int nodes = nodeTexels(quadCount) / 2;
        if (nodes == 0) return rootTexel;
        if (escape.length != nodes) {
            escape = new int[nodes];
            leafQuad = new int[nodes];
            build(0, 0, (nodes + 1) / 2);
        }
        atlas.putFloat(firstQuad * 4 * TEXEL_BYTES + 12, rootTexel);
        for (int node = nodes - 1; node >= 0; --node) {
            int address = rootTexel * TEXEL_BYTES + node * NODE_BYTES;
            if (leafQuad[node] >= 0) {
                int first = firstQuad + leafQuad[node];
                int end = firstQuad + Math.min(quadCount, leafQuad[node] + LEAF_QUADS);
                float minX = Float.POSITIVE_INFINITY, minY = minX, minZ = minX;
                float maxX = Float.NEGATIVE_INFINITY, maxY = maxX, maxZ = maxX;
                for (int v = first * 4 * TEXEL_BYTES; v < end * 4 * TEXEL_BYTES; v += TEXEL_BYTES) {
                    float x = atlas.getFloat(v), y = atlas.getFloat(v + 4), z = atlas.getFloat(v + 8);
                    minX = Math.min(minX, x);
                    minY = Math.min(minY, y);
                    minZ = Math.min(minZ, z);
                    maxX = Math.max(maxX, x);
                    maxY = Math.max(maxY, y);
                    maxZ = Math.max(maxZ, z);
                }
                atlas.putFloat(address, minX - PAD);
                atlas.putFloat(address + 4, minY - PAD);
                atlas.putFloat(address + 8, minZ - PAD);
                atlas.putFloat(address + 16, maxX + PAD);
                atlas.putFloat(address + 20, maxY + PAD);
                atlas.putFloat(address + 24, maxZ + PAD);
            } else {
                int left = address + NODE_BYTES;
                int right = rootTexel * TEXEL_BYTES + escape[node + 1] * NODE_BYTES;
                for (int axis = 0; axis < 3; axis++) {
                    int lo = axis * Float.BYTES, hi = TEXEL_BYTES + lo;
                    atlas.putFloat(address + lo, Math.min(atlas.getFloat(left + lo), atlas.getFloat(right + lo)));
                    atlas.putFloat(address + hi, Math.max(atlas.getFloat(left + hi), atlas.getFloat(right + hi)));
                }
            }
            atlas.putFloat(address + 12, rootTexel + 2 * escape[node]);
            atlas.putFloat(address + 28, leafQuad[node]);
        }
        return rootTexel + nodes * 2;
    }

    private int build(int node, int firstLeaf, int leafCount) {
        int next = node + 1;
        if (leafCount == 1) {
            leafQuad[node] = firstLeaf * LEAF_QUADS;
        } else {
            leafQuad[node] = -1;
            int leftCount = leafCount / 2;
            next = build(next, firstLeaf, leftCount);
            next = build(next, firstLeaf + leftCount, leafCount - leftCount);
        }
        escape[node] = next;
        return next;
    }
}
