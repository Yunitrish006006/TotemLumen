package dev.totem.lumen.world;

import net.minecraft.SharedConstants;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

final class WrenchLightingPacksTest {
    private static final Identifier NETHER = Identifier.withDefaultNamespace("the_nether");
    private static final RgbAmbient AMBER = new RgbAmbient(0xfb8, 8);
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
        var red = new WrenchLightingPacks.Preview(first, Map.of(TORCH, RED), Map.of(NETHER, AMBER));
        var blue = new WrenchLightingPacks.Preview(second, Map.of(TORCH, BLUE, LANTERN, BLUE), Map.of(NETHER, RgbAmbient.NONE));
        try {
            assertTrue(WrenchLightingPacks.setPreview(first, red));
            assertTrue(WrenchLightingPacks.setPreview(second, blue));
            EffectiveLightingRules.rebuild();
            assertEquals(BLUE, EffectiveLightingRules.ruleFor(TORCH));
            assertEquals(RgbAmbient.NONE, WrenchLightingPacks.ambientOverlay().get(NETHER));
            assertFalse(WrenchLightingPacks.setPreview(second, blue));
            assertTrue(WrenchLightingPacks.setPreview(second, null));
            assertEquals(RED, EffectiveLightingRules.ruleFor(TORCH));
            assertEquals(AMBER, WrenchLightingPacks.ambientOverlay().get(NETHER));
            assertFalse(WrenchLightingPacks.overlay().containsKey(LANTERN));
            assertTrue(WrenchLightingPacks.setPreview(first, null));
            assertTrue(WrenchLightingPacks.overlay().isEmpty());
            assertTrue(WrenchLightingPacks.ambientOverlay().isEmpty());
            assertNotEquals(RED, EffectiveLightingRules.ruleFor(TORCH));
        } finally {
            EffectiveLightingRules.reset();
        }
    }

    @Test
    void resetReadsTheLatestPackWhilePreviewStaysActive() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var listener = new LightingWorldRulesReloadListener();
        var owner = UUID.randomUUID();
        try {
            WrenchLightingPacks.setPreview(owner, new WrenchLightingPacks.Preview(owner, Map.of(TORCH, BLUE), Map.of()));
            for (var packRule : java.util.List.of(RED, new LightingWorldRule(7, 10, 15, 0))) {
                listener.apply(new LightingWorldRulesReloadListener.Prepared(
                        LightingWorldRuleSet.of(Map.of(TORCH, packRule)), Map.of(), Map.of(), Set.of(),
                        true, LightingTuning.DEFAULT, Map.of(), Set.of()), null);
                assertEquals(BLUE, EffectiveLightingRules.ruleFor(TORCH));
                assertEquals(packRule, EffectiveLightingRules.packRuleFor(TORCH));
            }
            LightingWorldRulesReloadListener.reset();
            var fallback = EffectiveLightingRules.packRuleFor(TORCH);
            assertEquals(LightingWorldRule.USE_BLOCK_STATE, fallback.gameplayStrength());
            assertTrue(WrenchLightingPacks.setPreview(owner, null));
            assertEquals(fallback, EffectiveLightingRules.ruleFor(TORCH));
        } finally {
            LightingWorldRulesReloadListener.reset();
            EffectiveLightingRules.reset();
        }
    }

    @Test
    void ambientResetReadsReloadedDimensionDefaultsWithoutChangingThePreview() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var listener = new LightingWorldRulesReloadListener();
        var owner = UUID.randomUUID();
        var preview = new RgbAmbient(0xf00, 75);
        try {
            WrenchLightingPacks.setPreview(owner, new WrenchLightingPacks.Preview(owner, Map.of(), Map.of(NETHER, preview)));
            for (var baseline : java.util.List.of(AMBER, new RgbAmbient(0x08f, 0))) {
                listener.apply(new LightingWorldRulesReloadListener.Prepared(LightingWorldRuleSet.EMPTY, Map.of(),
                        Map.of(), Set.of(), true, LightingTuning.DEFAULT, Map.of(NETHER, baseline), Set.of()), null);
                assertEquals(baseline, LightingWorldRulesReloadListener.packAmbient(NETHER));
                assertEquals(preview, LightingWorldRulesReloadListener.ambient(NETHER));
            }
            LightingWorldRulesReloadListener.reset();
            assertEquals(RgbAmbient.NONE, LightingWorldRulesReloadListener.packAmbient(NETHER));
            assertEquals(preview, LightingWorldRulesReloadListener.ambient(NETHER));
        } finally {
            LightingWorldRulesReloadListener.reset();
            EffectiveLightingRules.reset();
        }
    }

    @Test
    void previewOwnershipChecksTheWholeInventoryAndTheCursor() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var stick = Items.STICK.builtInRegistryHolder();
        if (!stick.areComponentsBound()) stick.bindComponents(net.minecraft.core.component.DataComponents.COMMON_ITEM_COMPONENTS);
        var inventory = new SimpleContainer(41);
        var preview = new WrenchLightingPacks.Preview(UUID.randomUUID(), Map.of(), Map.of(),
                stack -> stack.is(Items.STICK));
        var wrench = new ItemStack(Items.STICK);
        inventory.setItem(40, wrench);
        assertTrue(preview.stillCarried(inventory, ItemStack.EMPTY));
        inventory.setItem(12, wrench.copy());
        inventory.removeItemNoUpdate(40);
        assertTrue(preview.stillCarried(inventory, ItemStack.EMPTY));
        var cursor = inventory.removeItemNoUpdate(12);
        assertTrue(preview.stillCarried(inventory, cursor));
        assertFalse(preview.stillCarried(inventory, ItemStack.EMPTY));
    }

    @Test
    void repeatedSaveAndRollbackRetainOnePackAndUnrelatedWorldFiles() throws Exception {
        var id = UUID.randomUUID();
        Path datapacks = world.resolve("datapacks");
        var first = WrenchLightingPacks.install(datapacks, id, Map.of(TORCH, RED, LANTERN, BLUE), Map.of(NETHER, AMBER));
        first.cleanup();
        Path pack = first.destination();
        Path ambient = pack.resolve("data/minecraft/totem_lumen/rgb_ambient/the_nether.json");
        assertEquals(AMBER, RgbAmbient.fromJson(com.google.gson.JsonParser.parseString(Files.readString(ambient))));
        assertTrue(WrenchLightingPacks.isWrenchPack("file/" + pack.getFileName()));
        var extra = Files.writeString(pack.resolve("author.txt"), "notes");
        var torch = pack.resolve("data/minecraft/totem_lumen/lighting/torch.json");
        var lantern = pack.resolve("data/minecraft/totem_lumen/lighting/lantern.json");
        var update = WrenchLightingPacks.install(datapacks, id, Map.of(TORCH, BLUE), Map.of());
        assertEquals(pack, update.destination());
        assertEquals("{\"emission_color\":[0,2,15,4]}", Files.readString(torch).trim());
        assertFalse(Files.exists(lantern));
        assertFalse(Files.exists(ambient));
        assertEquals("notes", Files.readString(extra));
        update.restore();
        assertEquals("{\"emission_color\":[15,0,1,12]}", Files.readString(torch).trim());
        assertTrue(Files.exists(lantern));
        assertTrue(Files.exists(ambient));
        var second = WrenchLightingPacks.install(datapacks, UUID.randomUUID(), Map.of(), Map.of(NETHER, AMBER));
        second.cleanup();
        assertNotEquals(pack, second.destination());
        Files.writeString(pack.resolve("pack.mcmeta"), "{}");
        assertThrows(IOException.class, () -> WrenchLightingPacks.install(datapacks, id, Map.of(TORCH, BLUE), Map.of()));
        assertEquals("{}", Files.readString(pack.resolve("pack.mcmeta")));
    }

    @Test
    void legacyPackMigratesOnSaveAndRollbackRestoresOriginalMetadata() throws Exception {
        UUID id = UUID.randomUUID();
        Path datapacks = world.resolve("datapacks");
        Path pack = Files.createDirectories(datapacks.resolve("totem-lumen-wrench-" + id));
        Path manifest = pack.resolve("pack.mcmeta");
        String oldMetadata = "{\"pack\":{\"min_format\":121,\"max_format\":121,\"description\":\"Totem Lumen lighting wrench "
                + id + "\"}}\n";
        String newMetadata = "{\"pack\":{\"min_format\":129,\"max_format\":129,\"description\":\"Totem Lumen lighting wrench "
                + id + "\"}}\n";
        Files.writeString(manifest, oldMetadata);
        Path extra = Files.writeString(pack.resolve("author.txt"), "owner notes");
        Path ambient = pack.resolve("data/minecraft/totem_lumen/rgb_ambient/the_nether.json");
        Files.createDirectories(ambient.getParent());
        Files.writeString(ambient, AMBER.toJson() + "\n");

        var first = WrenchLightingPacks.install(datapacks, id, Map.of(TORCH, RED), Map.of());
        assertEquals(newMetadata, Files.readString(manifest));
        assertEquals("owner notes", Files.readString(extra));
        assertEquals(AMBER, RgbAmbient.fromJson(com.google.gson.JsonParser.parseString(Files.readString(ambient))));
        assertTrue(Files.exists(pack.resolve("data/minecraft/totem_lumen/lighting/torch.json")));
        first.restore();
        assertEquals(oldMetadata, Files.readString(manifest));
        assertEquals("owner notes", Files.readString(extra));
        assertFalse(Files.exists(pack.resolve("data/minecraft/totem_lumen/lighting/torch.json")));

        var retry = WrenchLightingPacks.install(datapacks, id, Map.of(TORCH, BLUE), Map.of());
        retry.cleanup();
        assertEquals(newMetadata, Files.readString(manifest));
        assertEquals("owner notes", Files.readString(extra));
    }

    @Test
    void legacyMigrationRejectsUnrecognizedGameDataAndPreservesOriginal() throws Exception {
        UUID id = UUID.randomUUID();
        Path datapacks = world.resolve("datapacks");
        Path pack = Files.createDirectories(datapacks.resolve("totem-lumen-wrench-" + id));
        String metadata = "{\"pack\":{\"min_format\":121,\"max_format\":121,\"description\":\"Totem Lumen lighting wrench "
                + id + "\"}}\n";
        Files.writeString(pack.resolve("pack.mcmeta"), metadata);
        Path foreign = pack.resolve("data/minecraft/function/hello.mcfunction");
        Files.createDirectories(foreign.getParent());
        Files.writeString(foreign, "say hello");
        IOException failure = assertThrows(IOException.class,
                () -> WrenchLightingPacks.install(datapacks, id, Map.of(TORCH, RED), Map.of()));
        assertTrue(failure.getMessage().contains("data/minecraft/function/hello.mcfunction"));
        assertEquals(metadata, Files.readString(pack.resolve("pack.mcmeta")));
        assertEquals("say hello", Files.readString(foreign));
        assertFalse(Files.exists(pack.resolve("data/minecraft/totem_lumen/lighting/torch.json")));
    }

    @Test
    void legacyMigrationRejectsOverlaysAndPreservesOriginal() throws Exception {
        UUID id = UUID.randomUUID();
        Path datapacks = world.resolve("datapacks");
        Path pack = Files.createDirectories(datapacks.resolve("totem-lumen-wrench-" + id));
        String metadata = "{\"pack\":{\"min_format\":121,\"max_format\":121,\"description\":\"Totem Lumen lighting wrench "
                + id + "\"},\"overlays\":{\"entries\":[{\"directory\":\"old\",\"formats\":121}]}}\n";
        Files.writeString(pack.resolve("pack.mcmeta"), metadata);
        IOException failure = assertThrows(IOException.class,
                () -> WrenchLightingPacks.install(datapacks, id, Map.of(TORCH, RED), Map.of()));
        assertTrue(failure.getMessage().contains("overlays"));
        assertEquals(metadata, Files.readString(pack.resolve("pack.mcmeta")));
    }

    @Test
    void legacyMigrationRejectsSimilarOrForeignMetadataWithoutTouchingPack() throws Exception {
        UUID id = UUID.randomUUID();
        Path datapacks = world.resolve("datapacks");
        Path pack = Files.createDirectories(datapacks.resolve("totem-lumen-wrench-" + id));
        Path manifest = pack.resolve("pack.mcmeta");
        Path extra = Files.writeString(pack.resolve("author.txt"), "owner notes");
        String description = "Totem Lumen lighting wrench " + id;
        for (String metadata : java.util.List.of(
                "{\"pack\":{\"min_format\":128,\"max_format\":128,\"description\":\"" + description + "\"}}\n",
                "{\"pack\":{\"min_format\":121,\"max_format\":121,\"description\":\"Totem Lumen lighting wrench " + UUID.randomUUID() + "\"}}\n",
                "{\"pack\":{\"min_format\":121,\"max_format\":121,\"description\":\"" + description + "\",\"extra\":true}}\n")) {
            Files.writeString(manifest, metadata);
            assertThrows(IOException.class, () -> WrenchLightingPacks.install(datapacks, id, Map.of(TORCH, RED), Map.of()));
            assertEquals(metadata, Files.readString(manifest));
            assertEquals("owner notes", Files.readString(extra));
            assertFalse(Files.exists(pack.resolve("data/minecraft/totem_lumen/lighting/torch.json")));
        }
    }
}
