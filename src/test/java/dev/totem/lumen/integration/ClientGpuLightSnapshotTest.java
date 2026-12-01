package dev.totem.lumen.integration;

import dev.totem.lumen.gameplay.light.PackedRgbLight;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.SectionPos;
import net.minecraft.resources.Identifier;
import dev.totem.lumen.network.GameplayLightSectionsPayload;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClientGpuLightSnapshotTest {
    @AfterEach
    void clear() {
        ClientGameplayLightField.clear();
        ClientHeldLightField.visible = new ClientHeldLightField.Snapshot("", new Long2ObjectOpenHashMap<>());
    }

    @Test
    void authoritativeAndHeldOnlySectionsAreCopiedAndRemoved() {
        String dimension = "minecraft:overworld";
        char authoritative = PackedRgbLight.packRgba(7, 9, 1, 12);
        char held = PackedRgbLight.packRgba(0, 0, 15, 8);
        char[] values = new char[4096];
        values[0] = authoritative;
        ClientGameplayLightField.apply(new GameplayLightSectionsPayload(Identifier.parse(dimension), 1,
                List.of(new GameplayLightSectionsPayload.Section(0, 0, 0, values)), true));
        var heldSections = new Long2ObjectOpenHashMap<char[]>();
        char[] heldValues = new char[4096];
        heldValues[0] = held;
        heldSections.put(SectionPos.asLong(1, -1, 2), heldValues);
        ClientHeldLightField.visible = new ClientHeldLightField.Snapshot(dimension, heldSections);

        var snapshot = ClientGameplayLightField.gpuSnapshot(dimension);
        assertEquals(2, snapshot.sections().size());
        assertEquals(authoritative, snapshot.sections().getFirst().values()[0]);
        assertEquals(held, snapshot.sections().getLast().values()[0]);
        assertEquals(-1, snapshot.sections().getLast().y());

        ClientGameplayLightField.clearDimension(dimension);
        ClientHeldLightField.visible = new ClientHeldLightField.Snapshot("", new Long2ObjectOpenHashMap<>());
        var cleared = ClientGameplayLightField.gpuSnapshot(dimension);
        assertTrue(cleared.sections().isEmpty());
        assertNotEquals(snapshot.generation(), cleared.generation());
        assertEquals(authoritative, snapshot.sections().getFirst().values()[0]);
        assertEquals(held, snapshot.sections().getLast().values()[0]);
    }

    @Test
    void snapshotCombinesHeldLightAndPublishesChangesByDimension() {
        String dimension = "minecraft:overworld";
        char placed = PackedRgbLight.packRgba(15, 0, 0, 10);
        char hand = PackedRgbLight.packRgba(0, 0, 15, 8);
        ClientGameplayLightField.setLocalPacked(dimension, -1, 1, 2, placed);
        ClientGameplayLightField.finishLocalBatch(true);

        var heldSections = new Long2ObjectOpenHashMap<char[]>();
        char[] heldValues = new char[4096];
        int index = (1 << 8) | (2 << 4) | 15;
        heldValues[index] = hand;
        heldSections.put(SectionPos.asLong(-1, 0, 0), heldValues);
        ClientHeldLightField.visible = new ClientHeldLightField.Snapshot(dimension, heldSections);

        var snapshot = ClientGameplayLightField.gpuSnapshot(dimension);
        assertEquals(1, snapshot.sections().size());
        assertEquals(-1, snapshot.sections().getFirst().x());
        assertEquals(PackedRgbLight.componentMax(placed, hand), snapshot.sections().getFirst().values()[index]);
        assertSame(snapshot, ClientGameplayLightField.gpuSnapshot(dimension));

        char[] copy = snapshot.sections().getFirst().values();
        copy[index] = 0;
        assertNotEquals(0, snapshot.sections().getFirst().values()[index]);

        ClientHeldLightField.visible = new ClientHeldLightField.Snapshot(dimension, new Long2ObjectOpenHashMap<>());
        var updated = ClientGameplayLightField.gpuSnapshot(dimension);
        assertNotEquals(snapshot.generation(), updated.generation());
        assertEquals(placed, updated.sections().getFirst().values()[index]);
        assertTrue(ClientGameplayLightField.gpuSnapshot("minecraft:the_nether").sections().isEmpty());
    }
}
