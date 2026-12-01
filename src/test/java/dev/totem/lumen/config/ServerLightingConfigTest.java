package dev.totem.lumen.config;

import dev.totem.lumen.world.EffectiveLightingRules;
import dev.totem.lumen.world.LightingWorldRule;
import dev.totem.lumen.world.LightingWorldRuleSet;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class ServerLightingConfigTest {
    @Test
    void defaultsAndOperatorOverrideAreParsed() {
        assertEquals(ServerLightingConfig.DEFAULT,
                ServerLightingConfig.parse(ServerLightingConfig.DEFAULT_JSON));
        ServerLightingConfig configured = ServerLightingConfig.parse("""
                {
                  "schema_version": 1,
                  "gameplay": {
                    "spawn_light_mode": "VANILLA",
                    "work_budget_per_tick": 12000,
                    "time_budget_ms": 1.5
                  },
                  "held_light": { "enabled": false },
                  "block_overrides": {
                    "minecraft:redstone_ore": {
                      "emission_color": [15, 2, 0, 6]
                    }
                  }
                }
                """);
        assertEquals(ServerLightingConfig.SpawnMode.VANILLA, configured.spawnMode());
        assertEquals(12_000, configured.workBudget());
        assertEquals(1_500_000L, configured.timeBudgetNanos());
        assertFalse(configured.heldLightEnabled());
        assertEquals(6, configured.blockOverrides().values().iterator().next().color().gameplayStrength());
    }

    @Test
    void rejectsBadOrAmbiguousSettings() {
        assertThrows(IllegalArgumentException.class,
                () -> ServerLightingConfig.parse(ServerLightingConfig.DEFAULT_JSON.replace("20000", "0")));
        assertThrows(IllegalArgumentException.class,
                () -> ServerLightingConfig.parse(ServerLightingConfig.DEFAULT_JSON.replace("2.0", "9.0")));
        assertThrows(IllegalArgumentException.class,
                () -> ServerLightingConfig.parse(ServerLightingConfig.DEFAULT_JSON.replace(
                        "\"block_overrides\": {}", "\"block_overrides\": {}, \"block_overrides\": {}")));
        assertThrows(IllegalArgumentException.class,
                () -> ServerLightingConfig.parse(ServerLightingConfig.DEFAULT_JSON.replace(
                        "\"block_overrides\": {}", "\"block_overrides\": {\"minecraft:torch\": {\"emission_color\": [15, -1, 0, 15]}}")));
    }

    @Test
    void configOverridesDataPackPerFieldAndPreservesFallback() {
        Identifier torch = Identifier.fromNamespaceAndPath("minecraft", "torch");
        Identifier ore = Identifier.fromNamespaceAndPath("minecraft", "redstone_ore");
        var config = new ServerLightingConfig(ServerLightingConfig.SpawnMode.RGB, 20_000,
                2_000_000L, true, Map.of(
                        torch, new ServerLightingConfig.BlockOverride(null, 7),
                        ore, new ServerLightingConfig.BlockOverride(null, 5)));
        var data = LightingWorldRuleSet.of(Map.of(torch, new LightingWorldRule(2, 11, 3, 11)));
        var composed = EffectiveLightingRules.compose(data, config);
        assertEquals(2, composed.rules().ruleFor(torch).emissionR());
        assertEquals(7, composed.rules().ruleFor(torch).gameplayStrength());
        assertEquals(15, composed.rules().ruleFor(ore).emissionR());
        assertEquals(5, composed.rules().ruleFor(ore).gameplayStrength());
        assertTrue(composed.rules().ruleFor(ore).emissionG() < 5);
        assertEquals(EffectiveLightingRules.Origin.SERVER_CONFIG, composed.origins().get(ore));
    }

    @Test
    void distinguishesDefaultPackFromWorldAndServerOverrides() {
        Identifier torch = Identifier.fromNamespaceAndPath("minecraft", "torch");
        Identifier ore = Identifier.fromNamespaceAndPath("minecraft", "redstone_ore");
        var defaults = LightingWorldRuleSet.of(Map.of(
                torch, new LightingWorldRule(15, 10, 5, -1),
                ore, new LightingWorldRule(15, 3, 1, -1)));
        var snapshot = EffectiveLightingRules.compose(defaults, ServerLightingConfig.DEFAULT, Set.of(torch));
        assertEquals(EffectiveLightingRules.Origin.DEFAULT_DATA_PACK, snapshot.origins().get(torch));
        assertEquals(EffectiveLightingRules.Origin.DATA_PACK, snapshot.origins().get(ore));
    }

    @Test
    void disablingDefaultPackUsesOriginalPixelsButKeepsWorldRules() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        Identifier torch = Identifier.fromNamespaceAndPath("minecraft", "torch");
        Identifier ore = Identifier.fromNamespaceAndPath("minecraft", "redstone_ore");
        var world = LightingWorldRuleSet.of(Map.of(
                ore, new LightingWorldRule(12, 2, 2, -1)));
        var snapshot = EffectiveLightingRules.compose(world, ServerLightingConfig.DEFAULT, Set.of(), false);
        assertEquals(15, snapshot.rules().ruleFor(torch).emissionR());
        assertEquals(Math.round(15f * 0x74 / 0x8e), snapshot.rules().ruleFor(torch).emissionG());
        assertEquals(Math.round(15f * 0x41 / 0x8e), snapshot.rules().ruleFor(torch).emissionB());
        assertEquals(2, snapshot.rules().ruleFor(ore).emissionG());
        assertEquals(EffectiveLightingRules.Origin.DATA_PACK, snapshot.origins().get(ore));
    }
}
