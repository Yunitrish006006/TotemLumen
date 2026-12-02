package dev.totem.lumen.integration;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** CPU-side stable-slot plan; an atlas publishes this only after all copies are submitted. */
final class RgbGpuAtlasPlan {
    record Key(int x, int y, int z) {}
    record Entry(int slot, char[] values) {}

    private final Map<Key, Entry> entries;
    private final List<Entry> writes;
    private final boolean indexChanged;

    /** Build the same open-addressed four-row index the terrain shader reads. */
    static int[] indexWords(Map<Key, Entry> entries) {
        int size = RgbGpuLightAtlas.HASH_SIZE;
        if (entries.size() > RgbGpuLightAtlas.MAX_SECTIONS) throw new IllegalArgumentException("atlas capacity exceeded");
        int[] words = new int[size * 4];
        for (var entry : entries.entrySet()) {
            Key key = entry.getKey();
            int bucket = (key.x() * 0x8da6b343 ^ key.y() * 0xd8163841 ^ key.z() * 0xcb1ab31f) & (size - 1);
            while (words[size * 3 + bucket] != 0) bucket = (bucket + 1) & (size - 1);
            words[bucket] = key.x();
            words[size + bucket] = key.y();
            words[size * 2 + bucket] = key.z();
            words[size * 3 + bucket] = entry.getValue().slot() + 1;
        }
        return words;
    }

    private RgbGpuAtlasPlan(Map<Key, Entry> entries, List<Entry> writes, boolean indexChanged) {
        this.entries = Map.copyOf(entries);
        this.writes = List.copyOf(writes);
        this.indexChanged = indexChanged;
    }

    static RgbGpuAtlasPlan build(List<ClientGameplayLightField.GpuFieldSection> sections,
                                 Map<Key, Entry> previous) {
        if (sections.size() > RgbGpuLightAtlas.MAX_SECTIONS) throw new IllegalArgumentException("atlas capacity exceeded");
        Map<Key, ClientGameplayLightField.GpuFieldSection> incoming = new HashMap<>();
        for (var section : sections) {
            Key key = new Key(section.x(), section.y(), section.z());
            if (incoming.put(key, section) != null) throw new IllegalArgumentException("duplicate section " + key);
        }
        boolean[] used = new boolean[RgbGpuLightAtlas.MAX_SECTIONS];
        Map<Key, Entry> next = new HashMap<>();
        List<Entry> writes = new ArrayList<>();
        boolean changed = incoming.size() != previous.size();
        // Keep retained sections in their original slot even if the source list is reordered.
        for (var section : sections) {
            Key key = new Key(section.x(), section.y(), section.z());
            Entry old = previous.get(key);
            if (old == null) continue;
            if (old.slot() < 0 || old.slot() >= used.length || used[old.slot()]) {
                throw new IllegalArgumentException("invalid previous slot");
            }
            used[old.slot()] = true;
            char[] values = section.values();
            Entry entry = Arrays.equals(values, old.values()) ? old : new Entry(old.slot(), values);
            next.put(key, entry);
            if (entry != old) writes.add(entry);
        }
        int free = 0;
        for (var section : sections) {
            Key key = new Key(section.x(), section.y(), section.z());
            if (next.containsKey(key)) continue;
            while (free < used.length && used[free]) free++;
            if (free == used.length) throw new IllegalArgumentException("atlas capacity exceeded");
            Entry entry = new Entry(free, section.values());
            used[free] = true;
            next.put(key, entry);
            writes.add(entry);
            changed = true;
        }
        return new RgbGpuAtlasPlan(next, writes, changed);
    }

    Map<Key, Entry> entries() { return entries; }
    List<Entry> writes() { return writes; }
    boolean indexChanged() { return indexChanged; }


}
