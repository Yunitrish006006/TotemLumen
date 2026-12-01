package dev.totem.lumen.network;

import dev.totem.lumen.world.LightingTuning;
import dev.totem.lumen.world.LightingWorldRule;
import dev.totem.lumen.world.LightingWorldRuleSet;
import io.netty.buffer.Unpooled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LightingWorldRulesPayloadTest {
    @Test
    void roundTripsIntegerRgbaRule() {
        Identifier id = Identifier.parse("minecraft:torch");
        LightingWorldRule rule = new LightingWorldRule(13, 2, 2, 11);
        LightingWorldRulesPayload payload = new LightingWorldRulesPayload(
                LightingWorldRuleSet.of(Map.of(id, rule)), new LightingTuning(1.0f, 1.0f));
        RegistryFriendlyByteBuf buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), null);
        try {
            LightingWorldRulesPayload.CODEC.encode(buffer, payload);
            LightingWorldRulesPayload decoded = LightingWorldRulesPayload.CODEC.decode(buffer);
            assertEquals(rule, decoded.rules().ruleFor(id));
        } finally {
            buffer.release();
        }
    }
}
