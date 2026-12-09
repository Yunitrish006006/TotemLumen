package dev.totem.lumen.world;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class DefaultLightingDataPackTest {
    @Test
    void magmaBlockRuleUsesWarmBrownAtLevelFive() throws Exception {
        String path = "resourcepacks/default_lighting/data/minecraft/totem_lumen/lighting/magma_block.json";
        try (var stream = getClass().getClassLoader().getResourceAsStream(path)) {
            assertNotNull(stream);
            var rule = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
            var rgb = rule.getAsJsonArray("emission_color");
            assertEquals(4, rgb.size());
            assertEquals(15, rgb.get(0).getAsInt());
            assertEquals(8, rgb.get(1).getAsInt());
            assertEquals(3, rgb.get(2).getAsInt());
            assertEquals(5, rgb.get(3).getAsInt());
        }
    }

    @Test
    void defaultDimensionFloorsPreserveRgb444AndPercent() throws Exception {
        var defaults = Map.of("overworld", RgbAmbient.NONE, "the_nether", new RgbAmbient(0xfb8, 8),
                "the_end", new RgbAmbient(0xcaf, 4));
        for (var entry : defaults.entrySet()) {
            String path = "resourcepacks/default_lighting/data/minecraft/" + RgbAmbient.DIRECTORY
                    + "/" + entry.getKey() + ".json";
            try (var stream = getClass().getClassLoader().getResourceAsStream(path)) {
                assertNotNull(stream);
                var ambient = RgbAmbient.fromJson(JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)));
                assertEquals(entry.getValue(), ambient);
                assertEquals(ambient, RgbAmbient.fromJson(ambient.toJson()));
            }
        }
    }

    @Test
    void bundledPackContainsMetadataPaletteAndBrightnessTuning() throws Exception {
        String root = "resourcepacks/default_lighting/";
        try (var metadataStream = getClass().getClassLoader().getResourceAsStream(root + "pack.mcmeta")) {
            assertNotNull(metadataStream);
            var metadata = JsonParser.parseReader(new InputStreamReader(metadataStream,
                    StandardCharsets.UTF_8)).getAsJsonObject();
            assertEquals(121, metadata.getAsJsonObject("pack").get("min_format").getAsInt());
            assertEquals(121, metadata.getAsJsonObject("pack").get("max_format").getAsInt());
        }
        try (var paletteStream = getClass().getClassLoader().getResourceAsStream(
                root + "data/totem-lumen/totem_lumen/default_lighting.json")) {
            assertNotNull(paletteStream);
            var palette = JsonParser.parseReader(new InputStreamReader(paletteStream,
                    StandardCharsets.UTF_8)).getAsJsonObject();
            assertEquals("texture_average", palette.get("fallback").getAsString());
            assertTrue(palette.getAsJsonArray("matchers").size() > 10);
        }
        try (var tuningStream = getClass().getClassLoader().getResourceAsStream(
                root + "data/totem-lumen/totem_lumen/light_tuning.json")) {
            assertNotNull(tuningStream);
            var tuning = JsonParser.parseReader(new InputStreamReader(tuningStream,
                    StandardCharsets.UTF_8)).getAsJsonObject();
            assertEquals(1.0f, tuning.get("brightness_multiplier").getAsFloat());
            assertEquals(1.0f, tuning.get("attenuation_multiplier").getAsFloat());
        }
        try (var spawnStream = getClass().getClassLoader().getResourceAsStream(
                root + "data/totem-lumen/totem_lumen/spawn_light/nether_mobs.json")) {
            assertNotNull(spawnStream);
        }
        try (var tagStream = getClass().getClassLoader().getResourceAsStream(
                root + "data/totem-lumen/tags/entity_type/nether_mobs.json")) {
            assertNotNull(tagStream);
        }
    }
}
