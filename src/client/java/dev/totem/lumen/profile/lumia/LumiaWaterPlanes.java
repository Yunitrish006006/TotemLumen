package dev.totem.lumen.profile.lumia;

import dev.totem.lumen.integration.*;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.renderpearl.api.GpuFormat;
import dev.totem.lumen.render.LumiaProbePlanes;
import dev.totem.lumen.render.RasterLightingVolume;
import it.unimi.dsi.fastutil.floats.Float2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

/** Immutable summaries belong to vanilla's compiled meshes. Frame scratch belongs to the render thread. */
public final class LumiaWaterPlanes {
    public interface Source {
        long[] totemLumen$waterPlanes();
    }

    private static final int WIDTH = 32;
    private static final long[] EMPTY = new long[0];
    // The snapped footprint intersects at most 3x3 section columns.
    private static final long[][] sections = new long[3 * 3 * RasterLightingVolume.SECTIONS][];
    private static final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
    private static final Float2IntOpenHashMap votes = new Float2IntOpenHashMap();
    private static int lastX, lastY, lastZ;
    private static boolean valid;
    private static double lastEye;
    private static float selected;
    private static int selectedQuads;

    private LumiaWaterPlanes() {}

    // 從完成的地形網格找出可用的平坦水面並保留其高度，讓探針能對準原生水面實際繪製的位置。
    public static long[] capture(MeshData mesh) {
        var state = mesh.drawState();
        var format = state.format();
        if (format != DefaultVertexFormat.BLOCK) return EMPTY;
        var position = format.getElement(DefaultVertexFormat.POSITION_SEMANTIC_NAME);
        var light = format.getElement(DefaultVertexFormat.UV2_SEMANTIC_NAME);
        if (position == null || position.format() != GpuFormat.RGB32_FLOAT
                || light == null || light.format() != GpuFormat.RG16_SINT) return EMPTY;
        return capture(mesh.vertexBuffer(), state.vertexCount(), format.getVertexSize(), position.offset(), light.offset());
    }

    static long[] capture(ByteBuffer vertices, int count, int stride, int position, int light) {
        if (vertices.order() != ByteOrder.nativeOrder() || count <= 0 || count % 4 != 0
                || position < 0 || position > stride - 12 || light < 0 || light > stride - 4
                || (long) count * stride != vertices.remaining()) return EMPTY;
        Long2IntOpenHashMap tiles = null;
        for (int i = 0; i < count; i += 4) {
            int first = vertices.position() + i * stride;
            boolean water = true;
            for (int v = 0; v < 4; v++) {
                if ((vertices.getShort(first + v * stride + light + 2) & 0xff00) == 0) {
                    water = false;
                    break;
                }
            }
            if (!water) continue;
            int p = first + position;
            float y = vertices.getFloat(p + 4);
            if (!(y >= 0 && y <= 16) || vertices.getFloat(p + stride + 4) != y
                    || vertices.getFloat(p + 2 * stride + 4) != y || vertices.getFloat(p + 3 * stride + 4) != y) continue;
            float x0 = vertices.getFloat(p), z0 = vertices.getFloat(p + 8);
            float x1 = vertices.getFloat(p + stride), z1 = vertices.getFloat(p + stride + 8);
            float x2 = vertices.getFloat(p + 2 * stride), z2 = vertices.getFloat(p + 2 * stride + 8);
            // Only the upward winding votes. The bottom and the optional duplicate back face face down.
            if (!((z1 - z0) * (x2 - x0) > (x1 - x0) * (z2 - z0))) continue;
            float cx = (x0 + x2) * 0.5f, cz = (z0 + z2) * 0.5f;
            if (!(cx >= 0 && cx < 16 && cz >= 0 && cz < 16)) continue;
            int tile = ((int) cz >> 2) * 4 + ((int) cx >> 2);
            long key = ((long) Float.floatToIntBits(y) << 4) | tile;
            if (tiles == null) tiles = new Long2IntOpenHashMap();
            tiles.addTo(key, 1);
        }
        if (tiles == null) return EMPTY;
        long[] summary = new long[tiles.size()];
        int i = 0;
        for (var it = tiles.long2IntEntrySet().fastIterator(); it.hasNext();) {
            var entry = it.next();
            // Native terrain emits one upward fluid quad per block. A 4x4 tile has at most 16 at one height.
            summary[i++] = (entry.getLongKey() << 8) | Math.min(255, entry.getIntValue());
        }
        return summary;
    }

    public static float select(RasterLightingVolume volume, double localX, double localY, double localZ,
                               double lookX, double lookZ) {
        var view = Minecraft.getInstance().levelRenderer.viewArea();
        if (view == null || volume == null) {
            clear();
            return 0;
        }
        int x = volume.x + LumiaProbePlanes.footprintBase(localX + 12 * lookX);
        int z = volume.z + LumiaProbePlanes.footprintBase(localZ + 12 * lookZ);
        boolean changed = !valid || x != lastX || volume.y != lastY || z != lastZ;
        int slot = 0;
        for (int sy = 0; sy < RasterLightingVolume.SECTIONS; sy++) {
            int y = volume.y + sy * 16;
            for (int sz = z >> 4; sz <= (z + WIDTH - 1) >> 4; sz++) {
                for (int sx = x >> 4; sx <= (x + WIDTH - 1) >> 4; sx++) {
                    cursor.set(sx << 4, y, sz << 4);
                    var section = view.getRenderSectionAt(cursor);
                    long[] summary = section != null && section.getSectionNode() == SectionPos.asLong(cursor)
                            && section.getSectionMesh() instanceof Source source ? source.totemLumen$waterPlanes() : null;
                    changed |= sections[slot] != summary;
                    sections[slot++] = summary;
                }
            }
        }
        if (changed) {
            Arrays.fill(sections, slot, sections.length, null);
            votes.clear();
            slot = 0;
            for (int sy = 0; sy < RasterLightingVolume.SECTIONS; sy++) {
                for (int sz = z >> 4; sz <= (z + WIDTH - 1) >> 4; sz++) {
                    for (int sx = x >> 4; sx <= (x + WIDTH - 1) >> 4; sx++) {
                        addVotes(sections[slot++], (sx << 4) - x, sy * 16, (sz << 4) - z, votes);
                    }
                }
            }
            lastX = x;
            lastY = volume.y;
            lastZ = z;
            valid = true;
        }
        if (changed || lastEye != localY) {
            float height = bestHeight(votes, localY);
            selected = height + 1;
            selectedQuads = votes.get(height);
            lastEye = localY;
        }
        return selected;
    }

    static void addVotes(long[] summary, int offsetX, int offsetY, int offsetZ, Float2IntOpenHashMap votes) {
        if (summary == null) return;
        for (long item : summary) {
            int tile = (int)(item >>> 8) & 15;
            int x = offsetX + 4 * (tile & 3), z = offsetZ + 4 * (tile >> 2);
            if (x >= 0 && x < WIDTH && z >= 0 && z < WIDTH) {
                float y = offsetY + Float.intBitsToFloat((int)(item >>> 12));
                votes.addTo(y, (int) item & 255);
            }
        }
    }

    static float bestHeight(Float2IntOpenHashMap votes, double eye) {
        int best = 0;
        float height = -1;
        for (var it = votes.float2IntEntrySet().fastIterator(); it.hasNext();) {
            var entry = it.next();
            float y = entry.getFloatKey();
            int area = entry.getIntValue();
            if (y <= eye && (area > best || area == best && y > height)) {
                best = area;
                height = y;
            }
        }
        return height;
    }

    /** Number of upward native quads at the selected height within the footprint. */
    public static int selectedQuads() { return selectedQuads; }

    public static void clear() {
        selectedQuads = 0;
        selected = 0;
        Arrays.fill(sections, null);
        votes.clear();
        valid = false;
    }
}
