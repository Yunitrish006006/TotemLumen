package dev.totem.lumen.gpu;

import java.nio.ByteBuffer;
import java.util.Random;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PosedQuadBvhTest {
    private static final int FIRST = 3;

    @Test
    void refitsCurrentVerticesAndPreservesBothTraceModes() {
        var bvh = new PosedQuadBvh();
        var random = new Random(0x73b7);
        // Reuse a tree after animation, a different mesh with the same leaf count, and topology changes.
        for (int count : new int[]{16, 17, 96, 96, 93, 255, 2048}) {
            int root = 4 * (FIRST + count);
            var data = ByteBuffer.allocate(16 * (root + PosedQuadBvh.nodeTexels(count)));
            float pose = random.nextFloat();
            for (int q = 0; q < count; q++) {
                float x = (q % 16) + pose, y = (q / 16) % 8, z = q / 128 + pose;
                quad(data, q, x, y, z);
            }
            // Equal-distance overlapping faces must keep the earlier submitted quad.
            quad(data, count - 1, pose, 0, pose);
            assertEquals(data.capacity() / 16, bvh.refit(data, FIRST, count, root));
            int linearTriangles = 0, acceleratedTriangles = 0;
            for (int i = 0; i < 110; i++) {
                Vector3f o = new Vector3f(i < 4 ? pose + .25f : random.nextFloat() * 18 - 1,
                        i < 4 ? .25f : random.nextFloat() * 10 - 1, i < 4 ? -1 : random.nextFloat() * 5 - 1);
                Vector3f d = switch (i % 5) {
                    case 0, 1 -> new Vector3f(0, 0, 1);
                    case 2 -> new Vector3f(0, 0, -1);
                    case 3 -> new Vector3f(1, 0, 0);
                    default -> new Vector3f(random.nextFloat() - .5f, random.nextFloat() - .5f, 1).normalize();
                };
                float limit = i % 7 == 0 ? .2f : 32f;
                for (boolean anyHit : new boolean[]{false, true}) {
                    var expected = new Hit(limit);
                    var actual = new Hit(limit);
                    range(data, 0, count, o, d, anyHit, expected);
                    trace(data, count, o, d, anyHit, actual);
                    assertEquals(expected.quad, actual.quad);
                    assertEquals(expected.distance, actual.distance);
                    assertEquals(expected.normal, actual.normal);
                    if (i == 1) assertEquals(0, actual.quad);
                    linearTriangles += expected.triangles;
                    acceleratedTriangles += actual.triangles;
                }
            }
            if (count >= 96) assertTrue(acceleratedTriangles < linearTriangles / 3,
                    "triangle tests: " + acceleratedTriangles + " vs " + linearTriangles);
        }
    }

    private static void quad(ByteBuffer data, int q, float x, float y, float z) {
        float[] xyz = {x,y,z, x+.8f,y,z+.04f, x+.8f,y+.8f,z, x,y+.8f,z-.02f};
        for (int v = 0; v < 4; v++) {
            for (int a = 0; a < 3; a++) data.putFloat(64 * (FIRST + q) + 16 * v + 4 * a, xyz[v*3+a]);
        }
    }

    private static void trace(ByteBuffer data, int count, Vector3f o, Vector3f d, boolean any, Hit hit) {
        int root = (int) data.getFloat(FIRST * 64 + 12);
        if (root == 0) {
            range(data, 0, count, o, d, any, hit);
            return;
        }
        int stop = (int) data.getFloat(root * 16 + 12);
        for (int node = root + 2; node < stop;) {
            int address = node * 16;
            if (!bounds(data, address, o, d, hit.distance)) {
                node = (int) data.getFloat(address + 12);
                continue;
            }
            int leaf = (int) data.getFloat(address + 28);
            if (leaf >= 0 && range(data, leaf, Math.min(leaf + 8, count), o, d, any, hit) && any) return;
            node += 2;
        }
    }

    private static boolean bounds(ByteBuffer data, int address, Vector3f o, Vector3f d, float far) {
        float near = 0;
        for (int a = 0; a < 3; a++) {
            float lo = data.getFloat(address + a * 4) - o.get(a);
            float hi = data.getFloat(address + 16 + a * 4) - o.get(a);
            if (d.get(a) == 0) {
                if (lo > 0 || hi < 0) return false;
            } else {
                float t0 = lo / d.get(a), t1 = hi / d.get(a);
                near = Math.max(near, Math.min(t0, t1));
                far = Math.min(far, Math.max(t0, t1));
            }
        }
        return near <= far;
    }

    private static boolean range(ByteBuffer data, int start, int end, Vector3f o, Vector3f d, boolean any, Hit hit) {
        boolean found = false;
        for (int q = start; q < end; q++) {
            int addr = (q + FIRST) * 64;
            Vector3f a = vertex(data, addr), b = vertex(data, addr + 16);
            Vector3f c = vertex(data, addr + 32), last = vertex(data, addr + 48);
            boolean first = triangle(o, d, a, b, c, hit);
            if (triangle(o, d, a, c, last, hit) || first) {
                hit.quad = q;
                if (any) return true;
                found = true;
            }
        }
        return found;
    }

    private static Vector3f vertex(ByteBuffer data, int addr) {
        return new Vector3f(data.getFloat(addr), data.getFloat(addr + 4), data.getFloat(addr + 8));
    }

    private static boolean triangle(Vector3f o, Vector3f ray, Vector3f a, Vector3f b, Vector3f c, Hit hit) {
        hit.triangles++;
        Vector3f ab = new Vector3f(b).sub(a), ac = new Vector3f(c).sub(a);
        Vector3f p = new Vector3f(ray).cross(ac);
        float det = ab.dot(p);
        if (Math.abs(det) < 1e-9f) return false;
        Vector3f fromA = new Vector3f(o).sub(a);
        float u = fromA.dot(p) / det;
        if (u < 0 || u > 1) return false;
        Vector3f q = fromA.cross(ab);
        float v = ray.dot(q) / det;
        if (v < 0 || u + v > 1) return false;
        float t = ac.dot(q) / det;
        if (t <= .0001f || t >= hit.distance) return false;
        hit.distance = t;
        hit.normal = ab.cross(ac).mul(Math.signum(det));
        return true;
    }

    private static final class Hit {
        int quad = -1, triangles;
        float distance;
        Vector3f normal;

        Hit(float distance) { this.distance = distance; }
    }
}
