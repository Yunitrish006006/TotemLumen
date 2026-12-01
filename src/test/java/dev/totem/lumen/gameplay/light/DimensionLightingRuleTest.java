package dev.totem.lumen.gameplay.light;

import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DimensionLightingRuleTest {
    private static final Identifier DIMENSION = Identifier.parse("minecraft:overworld");

    @Test
    void usesConfiguredRgbaDirectly() {
        DimensionLightingRule rule = DimensionLightingRulesReloadListener.parse(DIMENSION,
                JsonParser.parseString("""
                        {"environment_color":[5, 8, 12, 7], "affects_spawning":true}
                        """));
        assertEquals(PackedRgbLight.packRgba(5, 8, 12, 7), rule.packedEnvironment());
        assertEquals(true, rule.affectsSpawning());
    }

    @Test
    void requiresFourIntegerChannelsInRange() {
        for (String color : new String[]{"[1,2,3]", "[1,2,3,16]", "[1,2,3,-1]", "[1,2,3,1.5]", "[1,2,3,\"4\"]"}) {
            assertThrows(JsonParseException.class, () -> DimensionLightingRulesReloadListener.parse(DIMENSION,
                    JsonParser.parseString("{\"environment_color\":" + color + "}")));
        }
    }
}
