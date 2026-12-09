package dev.totem.lumen.integration;

import dev.totem.lumen.world.LightingWorldRule;
import dev.totem.lumen.world.LightingWorldRuleSet;
import dev.totem.lumen.world.LightingTuning;
import dev.totem.lumen.world.RgbAmbient;
import net.minecraft.resources.Identifier;

import java.util.LinkedHashMap;
import java.util.Map;

/** Client-side string-keyed view of the currently connected server's lighting world rules. */
public final class ClientLightingWorldRules {
    private static volatile Map<String, LightingWorldRule> rules = Map.of();
    private static volatile Map<Identifier, RgbAmbient> ambient = Map.of();
    private static volatile LightingTuning tuning = LightingTuning.DEFAULT;

    private ClientLightingWorldRules() {
    }

    /**
     * Applies a complete authoritative snapshot. Returns true only when effective rules changed.
     * Identifier strings are materialized once here so section extraction does not parse identifiers
     * for every voxel.
     */
    public static boolean apply(LightingWorldRuleSet ruleSet, LightingTuning nextTuning) {
        Map<String, LightingWorldRule> mutable = new LinkedHashMap<>();
        ruleSet.rules().forEach((blockId, rule) -> mutable.put(blockId.toString(), rule));
        Map<String, LightingWorldRule> next = Map.copyOf(mutable);

        if (next.equals(rules) && nextTuning.equals(tuning)) {
            return false;
        }
        rules = next;
        tuning = nextTuning;
        return true;
    }

    public static void applyAmbient(Map<Identifier, RgbAmbient> next) {
        ambient = Map.copyOf(next);
    }

    public static RgbAmbient ambient(Identifier dimension) {
        return ambient.getOrDefault(dimension, RgbAmbient.NONE);
    }

    public static boolean reset() {
        if (rules.isEmpty() && ambient.isEmpty() && tuning.equals(LightingTuning.DEFAULT)) {
            return false;
        }
        rules = Map.of();
        ambient = Map.of();
        tuning = LightingTuning.DEFAULT;
        return true;
    }

    public static LightingWorldRule ruleFor(String sourceId) {
        return rules.get(sourceId);
    }

    public static LightingTuning tuning() {
        return tuning;
    }

    public static int size() {
        return rules.size();
    }
}
