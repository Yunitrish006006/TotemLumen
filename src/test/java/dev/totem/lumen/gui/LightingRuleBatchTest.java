package dev.totem.lumen.gui;

import com.google.gson.JsonParser;
import dev.totem.lumen.network.ServerLightingViewPackets;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class LightingRuleBatchTest {
    @TempDir Path staging;

    private static ServerLightingViewPackets.Entry entry(String path, int origin) {
        Identifier id = Identifier.fromNamespaceAndPath("minecraft", path);
        return new ServerLightingViewPackets.Entry(id, id, origin,
                1.0f, 8 / 15.0f, 4 / 15.0f, 0, 0, 0, 14, true, "");
    }

    @Test
    void unchangedSlidersAreNotPendingAndOverridesCannotBeStaged() {
        var torch = entry("torch", 3);
        assertFalse(new LightingRuleDraft(torch, 15, 8, 4, 14).changed());
        assertTrue(new LightingRuleDraft(torch, 14, 8, 4, 14).changed());
        assertThrows(IllegalArgumentException.class,
                () -> new LightingRuleDraft(entry("redstone_torch", 2), 15, 8, 4, 7));
    }

    @Test
    void batchWritesTwoRulesIntoOnePack() throws Exception {
        var torch = new LightingRuleDraft(entry("torch", 3), 14, 8, 4, 14);
        var lantern = new LightingRuleDraft(entry("lantern", 0), 2, 11, 15, 15);
        ClientLightingPackManager.writePack(staging, "multi-test", List.of(torch, lantern));

        Path rules = staging.resolve("data/minecraft/totem_lumen/lighting");
        var torchJson = JsonParser.parseString(Files.readString(rules.resolve("torch.json")))
                .getAsJsonObject();
        var lanternJson = JsonParser.parseString(Files.readString(rules.resolve("lantern.json")))
                .getAsJsonObject();
        assertEquals(14, torchJson.getAsJsonArray("emission_color").get(0).getAsInt());
        assertFalse(torchJson.has("gameplay_strength"));
        assertEquals(14, torchJson.getAsJsonArray("emission_color").get(3).getAsInt());
        assertEquals(15, lanternJson.getAsJsonArray("emission_color").get(3).getAsInt());
        assertEquals(129, JsonParser.parseString(Files.readString(staging.resolve("pack.mcmeta")))
                .getAsJsonObject().getAsJsonObject("pack").get("max_format").getAsInt());
    }

    @Test
    void editingOwnedPackPreservesOtherRulesAndOriginalUntilInstalled() throws Exception {
        Path original = staging.resolve("totem-lumen-lighting-multi-test");
        var torch = new LightingRuleDraft(entry("torch", 3), 14, 8, 4, 14);
        var lantern = new LightingRuleDraft(entry("lantern", 0), 2, 11, 15, 15);
        ClientLightingPackManager.writePack(original, "multi-test", List.of(torch, lantern));
        Path changed = staging.resolve("changed");
        var newTorch = new LightingRuleDraft(entry("torch", 3), 1, 8, 4, 14);
        var newLamp = new LightingRuleDraft(entry("redstone_lamp", 0), 15, 5, 1, 15);

        ClientLightingPackManager.copyPackForEdit(original, changed, "multi-test",
                List.of(newTorch, newLamp));

        Path rules = Path.of("data/minecraft/totem_lumen/lighting");
        assertEquals(14, JsonParser.parseString(
                Files.readString(original.resolve(rules).resolve("torch.json")))
                .getAsJsonObject().getAsJsonArray("emission_color").get(0).getAsInt());
        assertEquals(1, JsonParser.parseString(
                Files.readString(changed.resolve(rules).resolve("torch.json")))
                .getAsJsonObject().getAsJsonArray("emission_color").get(0).getAsInt());
        assertEquals(Files.readString(original.resolve(rules).resolve("lantern.json")),
                Files.readString(changed.resolve(rules).resolve("lantern.json")));
        assertFalse(Files.exists(original.resolve(rules).resolve("redstone_lamp.json")));
        assertEquals(15, JsonParser.parseString(Files.readString(
                        changed.resolve(rules).resolve("redstone_lamp.json")))
                .getAsJsonObject().getAsJsonArray("emission_color").get(3).getAsInt());
        assertEquals(Files.readString(original.resolve("pack.mcmeta")),
                Files.readString(changed.resolve("pack.mcmeta")));

        Path backup = staging.resolve("backup");
        ClientLightingPackManager.installEditedPack(original, changed, backup);
        assertEquals(1, JsonParser.parseString(
                Files.readString(original.resolve(rules).resolve("torch.json")))
                .getAsJsonObject().getAsJsonArray("emission_color").get(0).getAsInt());
        ClientLightingPackManager.restoreEditedPack(original, backup, staging.resolve("failed"));
        assertEquals(14, JsonParser.parseString(
                Files.readString(original.resolve(rules).resolve("torch.json")))
                .getAsJsonObject().getAsJsonArray("emission_color").get(0).getAsInt());
    }

    @Test
    void savingLegacyPackMigratesOnlyStagedMetadataAndPreservesUnrelatedData() throws Exception {
        Path original = staging.resolve("totem-lumen-lighting-legacy");
        var torch = new LightingRuleDraft(entry("torch", 3), 14, 8, 4, 14);
        ClientLightingPackManager.writePack(original, "legacy", List.of(torch));
        String legacy = """
                {"pack":{"min_format":121,"max_format":121,"description":"Totem Lumen lighting: legacy",
                         "custom":{"keep":[1,2]}},"other":{"keep":true}}
                """;
        Files.writeString(original.resolve("pack.mcmeta"), legacy);
        Files.writeString(original.resolve("extra.txt"), "unrelated");
        Path edited = staging.resolve("edited");
        ClientLightingPackManager.copyPackForEdit(original, edited, "legacy", List.of(torch));

        assertEquals(legacy, Files.readString(original.resolve("pack.mcmeta")));
        var migrated = JsonParser.parseString(Files.readString(edited.resolve("pack.mcmeta"))).getAsJsonObject();
        var pack = migrated.getAsJsonObject("pack");
        assertEquals(129, pack.get("min_format").getAsInt());
        assertEquals(129, pack.get("max_format").getAsInt());
        assertEquals("Totem Lumen lighting: legacy", pack.get("description").getAsString());
        assertEquals(JsonParser.parseString("{\"keep\":[1,2]}"), pack.get("custom"));
        assertTrue(migrated.getAsJsonObject("other").get("keep").getAsBoolean());
        assertEquals("unrelated", Files.readString(edited.resolve("extra.txt")));

        Path backup = staging.resolve("legacy-backup");
        ClientLightingPackManager.installEditedPack(original, edited, backup);
        ClientLightingPackManager.restoreEditedPack(original, backup, staging.resolve("legacy-failed"));
        assertEquals(legacy, Files.readString(original.resolve("pack.mcmeta")));
    }

    @Test
    void legacyPackWithOtherGameDataIsNotUpgradedOrChanged() throws Exception {
        Path original = staging.resolve("legacy-mixed");
        var torch = new LightingRuleDraft(entry("torch", 3), 14, 8, 4, 14);
        ClientLightingPackManager.writePack(original, "mixed", List.of(torch));
        String legacy = "{\"pack\":{\"min_format\":121,\"max_format\":121,"
                + "\"description\":\"Totem Lumen lighting: mixed\"}}";
        Files.writeString(original.resolve("pack.mcmeta"), legacy);
        Path foreign = original.resolve("data/minecraft/function/hello.mcfunction");
        Files.createDirectories(foreign.getParent());
        Files.writeString(foreign, "say hello");
        Path edited = staging.resolve("mixed-edited");

        IOException failure = assertThrows(IOException.class,
                () -> ClientLightingPackManager.copyPackForEdit(original, edited, "mixed", List.of(torch)));
        assertTrue(failure.getMessage().contains("data/minecraft/function/hello.mcfunction"));
        assertEquals(legacy, Files.readString(original.resolve("pack.mcmeta")));
        assertEquals("say hello", Files.readString(foreign));
        assertFalse(Files.exists(edited));
    }

    @Test
    void legacyPackWithOverlaysIsNotUpgraded() throws Exception {
        Path original = staging.resolve("legacy-overlay");
        var torch = new LightingRuleDraft(entry("torch", 3), 14, 8, 4, 14);
        ClientLightingPackManager.writePack(original, "overlay", List.of(torch));
        String legacy = "{\"pack\":{\"min_format\":121,\"max_format\":121,"
                + "\"description\":\"Totem Lumen lighting: overlay\"},"
                + "\"overlays\":{\"entries\":[{\"directory\":\"old\",\"formats\":121}]}}";
        Files.writeString(original.resolve("pack.mcmeta"), legacy);
        IOException failure = assertThrows(IOException.class, () -> ClientLightingPackManager.copyPackForEdit(
                original, staging.resolve("overlay-edited"), "overlay", List.of(torch)));
        assertTrue(failure.getMessage().contains("overlays"));
        assertEquals(legacy, Files.readString(original.resolve("pack.mcmeta")));
    }

    @Test
    void savingDoesNotRewriteOtherFormatRangesOrAdditionalFormatDeclarations() throws Exception {
        Path original = staging.resolve("totem-lumen-lighting-custom");
        var torch = new LightingRuleDraft(entry("torch", 3), 14, 8, 4, 14);
        ClientLightingPackManager.writePack(original, "custom", List.of(torch));
        String[] metadata = {
                "{\"pack\":{\"min_format\":120,\"max_format\":121,\"description\":\"Totem Lumen lighting: custom\"}}",
                "{\"pack\":{\"min_format\":130,\"max_format\":130,\"description\":\"Totem Lumen lighting: custom\"}}",
                "{\"pack\":{\"min_format\":121,\"max_format\":121,\"pack_format\":121,\"description\":\"Totem Lumen lighting: custom\"}}"
        };
        for (int i = 0; i < metadata.length; i++) {
            Files.writeString(original.resolve("pack.mcmeta"), metadata[i]);
            Path edited = staging.resolve("custom-" + i);
            ClientLightingPackManager.copyPackForEdit(original, edited, "custom", List.of(torch));
            assertEquals(metadata[i], Files.readString(edited.resolve("pack.mcmeta")));
        }
    }

    @Test
    void onlyOwnedPackIdsAndMetadataCanBeUpdated() throws Exception {
        assertTrue(ClientLightingPackManager.canEditExisting("file/totem-lumen-lighting-my-pack"));
        assertTrue(ClientLightingPackManager.canEditExisting("file:totem-lumen-lighting-my-pack"));
        assertFalse(ClientLightingPackManager.canEditExisting("totem-lumen:default_lighting"));
        assertFalse(ClientLightingPackManager.canEditExisting("file/totem-lumen-lighting-../foreign"));

        Path foreign = staging.resolve("foreign");
        var torch = new LightingRuleDraft(entry("torch", 3), 14, 8, 4, 14);
        ClientLightingPackManager.writePack(foreign, "foreign", List.of(torch));
        assertThrows(IOException.class, () -> ClientLightingPackManager.copyPackForEdit(
                foreign, staging.resolve("rejected"), "expected", List.of(torch)));
    }
}
