package dev.totem.lumen.gameplay.light;

import java.util.Arrays;

/** Dense packed RGB storage allocated only for sections that actually receive block light. */
final class ServerLightSection {
    static final int SIZE = 16;
    static final int VOXEL_COUNT = SIZE * SIZE * SIZE;

    private final char[] values;
    private int nonZeroCount;

    ServerLightSection() {
        values = new char[VOXEL_COUNT];
    }

    ServerLightSection(char[] snapshot) {
        values = snapshot.clone();
        for (char value : values) {
            if (value != 0) nonZeroCount++;
        }
    }

    int get(int localX, int localY, int localZ) {
        return values[index(localX, localY, localZ)];
    }

    // 維護非零格數，最後一格熄滅時即可回收整個區段，不必每次都掃描 4096 格。
    boolean set(int localX, int localY, int localZ, int packed) {
        int index = index(localX, localY, localZ);
        char next = (char) packed;
        char previous = values[index];
        if (previous == next) {
            return false;
        }
        if (previous == 0 && next != 0) nonZeroCount++;
        if (previous != 0 && next == 0) nonZeroCount--;
        values[index] = next;
        return true;
    }

    void clear() {
        Arrays.fill(values, (char) 0);
        nonZeroCount = 0;
    }

    boolean isEmpty() {
        return nonZeroCount == 0;
    }

    char[] copyValues() {
        return values.clone();
    }

    static int index(int x, int y, int z) {
        // 區段中的 X 變化最快、接著是 Z、Y。封包和存檔直接複製此陣列，讀寫兩端必須使用相同順序。
        return ((y & 15) << 8) | ((z & 15) << 4) | (x & 15);
    }
}
