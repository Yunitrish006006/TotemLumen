package dev.totem.lumen.world;

import net.minecraft.resources.Identifier;
import com.google.gson.JsonParser;
import java.lang.reflect.InvocationTargetException;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

final class LightingWorldRuleTest {
    @Test
    void validatesRgbaEmissionColor() {
        assertThrows(IllegalArgumentException.class, () -> new LightingWorldRule(-1, 8, 8, 15));
        assertThrows(IllegalArgumentException.class, () -> new LightingWorldRule(8, 16, 8, 15));
        assertThrows(IllegalArgumentException.class, () -> new LightingWorldRule(8, 8, -1, 15));
    }

    @Test
    void validatesGameplayStrengthAndFallsBackToBlockStateEmission() {
        LightingWorldRule fallback = new LightingWorldRule(15, 8, 4, LightingWorldRule.USE_BLOCK_STATE);
        assertEquals(LightingWorldRule.USE_BLOCK_STATE, fallback.gameplayStrength());
        assertEquals(11, fallback.gameplayStrengthOr(11));

        LightingWorldRule fixed = new LightingWorldRule(15, 8, 4, 7);
        assertEquals(7, fixed.gameplayStrengthOr(11));
        assertThrows(IllegalArgumentException.class, () -> new LightingWorldRule(15, 15, 15, -2));
        assertThrows(IllegalArgumentException.class, () -> new LightingWorldRule(15, 15, 15, 16));
    }

    @Test
    void dataPackRuleRequiresFourIntegerChannels() throws Exception {
        var method = LightingWorldRulesReloadListener.class.getDeclaredMethod(
                "parseRule", Identifier.class, com.google.gson.JsonElement.class);
        method.setAccessible(true);
        var id = Identifier.fromNamespaceAndPath("minecraft", "torch");
        var valid = JsonParser.parseString("{\"emission_color\":[15,8,3,12]}");
        assertEquals(new LightingWorldRule(15, 8, 3, 12), method.invoke(null, id, valid));
        for (String json : new String[]{
                "{\"emission_color\":[15,8,3]}",
                "{\"emission_color\":[15,8,3,16]}",
                "{\"emission_color\":[15,8,3,2.5]}"}) {
            assertThrows(InvocationTargetException.class,
                    () -> method.invoke(null, id, JsonParser.parseString(json)));
        }
    }

    @Test
    void ruleSetCopiesInputAndUsesEmptySingleton() {
        assertSame(LightingWorldRuleSet.EMPTY, LightingWorldRuleSet.of(Map.of()));

        Identifier torch = Identifier.fromNamespaceAndPath("minecraft", "torch");
        LightingWorldRule rule = new LightingWorldRule(15, 8, 3, 14);
        Map<Identifier, LightingWorldRule> mutable = new LinkedHashMap<>();
        mutable.put(torch, rule);

        LightingWorldRuleSet snapshot = LightingWorldRuleSet.of(mutable);
        mutable.clear();

        assertEquals(1, snapshot.size());
        assertEquals(rule, snapshot.ruleFor(torch));
        assertThrows(UnsupportedOperationException.class, () -> snapshot.rules().clear());
    }
}
