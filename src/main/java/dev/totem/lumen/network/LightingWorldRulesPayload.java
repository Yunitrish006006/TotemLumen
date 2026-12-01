package dev.totem.lumen.network;

import dev.totem.lumen.world.LightingWorldRule;
import dev.totem.lumen.world.LightingWorldRuleSet;
import dev.totem.lumen.world.LightingTuning;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Server-to-client snapshot of the current world's authoritative lighting rules. */
public record LightingWorldRulesPayload(LightingWorldRuleSet rules, LightingTuning tuning)
        implements CustomPacketPayload {
    private static final int MAX_RULES = 8192;

    public static final Type<LightingWorldRulesPayload> TYPE = new Type<>(
            Identifier.fromNamespaceAndPath("totem-lumen", "lighting_world_rules")
    );
    public static final StreamCodec<RegistryFriendlyByteBuf, LightingWorldRulesPayload> CODEC =
            CustomPacketPayload.codec(LightingWorldRulesPayload::write, LightingWorldRulesPayload::new);

    public LightingWorldRulesPayload {
        if (rules == null || tuning == null) {
            throw new IllegalArgumentException("rules and tuning must not be null");
        }
        if (rules.size() > MAX_RULES) {
            throw new IllegalArgumentException("too many lighting world rules: " + rules.size());
        }
    }

    private LightingWorldRulesPayload(RegistryFriendlyByteBuf buffer) {
        this(readRules(buffer), new LightingTuning(buffer.readFloat(), buffer.readFloat()));
    }

    private void write(RegistryFriendlyByteBuf buffer) {
        List<Map.Entry<Identifier, LightingWorldRule>> entries = new ArrayList<>(rules.rules().entrySet());
        // 固定依方塊 ID 排列，讓同一組規則每次都寫成相同順序，隨包附上控制亮度與衰減的倍率。
        entries.sort(Comparator.comparing(entry -> entry.getKey().toString()));

        buffer.writeVarInt(entries.size());
        for (Map.Entry<Identifier, LightingWorldRule> entry : entries) {
            buffer.writeIdentifier(entry.getKey());
            LightingWorldRule rule = entry.getValue();
            buffer.writeFloat(rule.emissionR() / 15.0f);
            buffer.writeFloat(rule.emissionG() / 15.0f);
            buffer.writeFloat(rule.emissionB() / 15.0f);
            buffer.writeVarInt(rule.gameplayStrength());
        }
        buffer.writeFloat(tuning.brightnessMultiplier());
        buffer.writeFloat(tuning.attenuationMultiplier());
    }

    private static LightingWorldRuleSet readRules(RegistryFriendlyByteBuf buffer) {
        int count = buffer.readVarInt();
        if (count < 0 || count > MAX_RULES) {
            throw new IllegalArgumentException("invalid lighting world rule count: " + count);
        }

        Map<Identifier, LightingWorldRule> rules = new LinkedHashMap<>();
        for (int i = 0; i < count; i++) {
            Identifier blockId = buffer.readIdentifier();
            LightingWorldRule rule = new LightingWorldRule(
                    Math.round(buffer.readFloat() * 15.0f),
                    Math.round(buffer.readFloat() * 15.0f),
                    Math.round(buffer.readFloat() * 15.0f),
                    buffer.readVarInt()
            );
            if (rules.put(blockId, rule) != null) {
                throw new IllegalArgumentException("duplicate lighting world rule for " + blockId);
            }
        }
        return LightingWorldRuleSet.of(rules);
    }

    @Override
    public Type<LightingWorldRulesPayload> type() {
        return TYPE;
    }
}
