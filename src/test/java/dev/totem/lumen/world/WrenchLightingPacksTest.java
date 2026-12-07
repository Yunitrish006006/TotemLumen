package dev.totem.lumen.world;

import net.minecraft.SharedConstants;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

final class WrenchLightingPacksTest {
    private static final Identifier TORCH = Identifier.withDefaultNamespace("torch");
    private static final Identifier LANTERN = Identifier.withDefaultNamespace("lantern");
    private static final LightingWorldRule RED = new LightingWorldRule(15, 0, 1, 12);
    private static final LightingWorldRule BLUE = new LightingWorldRule(0, 2, 15, 4);

    @TempDir Path world;

    @Test
    void overlappingPreviewsSurviveRebuildAndCanBeRemovedIndependently() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        var red = new WrenchLightingPacks.Preview(first, Map.of(TORCH, RED));
        var blue = new WrenchLightingPacks.Preview(second, Map.of(TORCH, BLUE, LANTERN, BLUE));
        try {
            assertTrue(WrenchLightingPacks.setPreview(first, red));
            assertTrue(WrenchLightingPacks.setPreview(second, blue));
            EffectiveLightingRules.rebuild();
            assertEquals(BLUE, EffectiveLightingRules.ruleFor(TORCH));
            assertFalse(WrenchLightingPacks.setPreview(second, blue));
            assertTrue(WrenchLightingPacks.setPreview(second, null));
            assertEquals(RED, EffectiveLightingRules.ruleFor(TORCH));
            assertFalse(WrenchLightingPacks.overlay().containsKey(LANTERN));
            assertTrue(WrenchLightingPacks.setPreview(first, null));
            assertTrue(WrenchLightingPacks.overlay().isEmpty());
            assertNotEquals(RED, EffectiveLightingRules.ruleFor(TORCH));
        } finally {
            EffectiveLightingRules.reset();
        }
    }

    @Test
    void repeatedSaveAndRollbackRetainOnePackAndUnrelatedWorldFiles() throws Exception {
        var id = UUID.randomUUID();
        Path datapacks = world.resolve("datapacks");
        var first = WrenchLightingPacks.install(datapacks, id, Map.of(TORCH, RED, LANTERN, BLUE));
        first.cleanup();
        Path pack = first.destination();
        assertTrue(WrenchLightingPacks.isWrenchPack("file/" + pack.getFileName()));
        var extra = Files.writeString(pack.resolve("author.txt"), "notes");
        var torch = pack.resolve("data/minecraft/totem_lumen/lighting/torch.json");
        var lantern = pack.resolve("data/minecraft/totem_lumen/lighting/lantern.json");
        var update = WrenchLightingPacks.install(datapacks, id, Map.of(TORCH, BLUE));
        assertEquals(pack, update.destination());
        assertEquals("{\"emission_color\":[0,2,15,4]}", Files.readString(torch).trim());
        assertFalse(Files.exists(lantern));
        assertEquals("notes", Files.readString(extra));
        update.restore();
        assertEquals("{\"emission_color\":[15,0,1,12]}", Files.readString(torch).trim());
        assertTrue(Files.exists(lantern));
        var second = WrenchLightingPacks.install(datapacks, UUID.randomUUID(), Map.of(TORCH, BLUE));
        second.cleanup();
        assertNotEquals(pack, second.destination());
        Files.writeString(pack.resolve("pack.mcmeta"), "{}");
        assertThrows(IOException.class, () -> WrenchLightingPacks.install(datapacks, id, Map.of(TORCH, BLUE)));
        assertEquals("{}", Files.readString(pack.resolve("pack.mcmeta")));
    }
}
