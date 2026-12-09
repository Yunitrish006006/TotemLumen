package dev.totem.lumen.world;

import dev.totem.lumen.config.ServerLightingConfig;
import dev.totem.lumen.config.ServerLightingConfigStore;
import dev.totem.lumen.gameplay.light.EmissionColor;
import dev.totem.lumen.gameplay.light.DefaultEmissionColors;
import dev.totem.lumen.gameplay.light.BlockTextureColor;
import net.minecraft.resources.Identifier;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Block;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** One server-owned, immutable composition used for gameplay, held lights and client snapshots. */
public final class EffectiveLightingRules {
    private static volatile Snapshot snapshot = new Snapshot(LightingWorldRuleSet.EMPTY, Map.of(), 0L);

    public enum Origin { DEFAULT_DATA_PACK, DATA_PACK, SERVER_CONFIG }

    public record Snapshot(LightingWorldRuleSet rules, Map<Identifier, Origin> origins, long revision) {
        public Snapshot {
            origins = Map.copyOf(origins);
        }
    }

    private EffectiveLightingRules() {
    }

    public static Snapshot current() {
        return snapshot;
    }

    public static LightingWorldRule ruleFor(Identifier id) {
        return snapshot.rules().ruleFor(id);
    }

    /** Editor baseline for an emitting block before temporary wrench previews are composed. */
    public static LightingWorldRule packRuleFor(Identifier id) {
        var rule = LightingWorldRulesReloadListener.currentRules().ruleFor(id);
        if (rule != null || LightingWorldRulesReloadListener.defaultPackActive()) return rule;
        return textureRule(id);
    }

    private static LightingWorldRule textureRule(Identifier id) {
        var color = BlockTextureColor.forBlock(id.toString());
        return new LightingWorldRule(Math.round(color.red() * 15), Math.round(color.green() * 15),
                Math.round(color.blue() * 15), LightingWorldRule.USE_BLOCK_STATE);
    }

    public static Snapshot compose(LightingWorldRuleSet worldRules, ServerLightingConfig config) {
        return compose(worldRules, config, Set.of());
    }

    public static Snapshot compose(LightingWorldRuleSet worldRules, ServerLightingConfig config,
                                   Set<Identifier> defaultIds) {
        return compose(worldRules, config, defaultIds, true);
    }

    public static Snapshot compose(LightingWorldRuleSet worldRules, ServerLightingConfig config,
                                   Set<Identifier> defaultIds, boolean defaultPackActive) {
        Map<Identifier, LightingWorldRule> merged = new HashMap<>(worldRules.rules());
        Map<Identifier, Origin> origins = new HashMap<>();
        merged.keySet().forEach(id -> origins.put(id,
                defaultIds.contains(id) ? Origin.DEFAULT_DATA_PACK : Origin.DATA_PACK));
        if (!defaultPackActive) {
            for (Block block : BuiltInRegistries.BLOCK) {
                boolean emits = block.getStateDefinition().getPossibleStates().stream()
                        .anyMatch(state -> state.getLightEmission() > 0);
                if (emits) {
                    Identifier id = BuiltInRegistries.BLOCK.getKey(block);
                    merged.computeIfAbsent(id, EffectiveLightingRules::textureRule);
                }
            }
        }
        WrenchLightingPacks.overlay().forEach((id, rule) -> {
            merged.put(id, rule);
            origins.put(id, Origin.DATA_PACK);
        });
        // 管理員可以只改顏色或只改強度。未指定的欄位繼承既有規則，並記下這筆覆寫的來源供預覽查詢。
        for (Map.Entry<Identifier, ServerLightingConfig.BlockOverride> entry
                : config.blockOverrides().entrySet()) {
            Identifier id = entry.getKey();
            ServerLightingConfig.BlockOverride override = entry.getValue();
            LightingWorldRule base = merged.get(id);
            LightingWorldRule color = override.color();
            if (color == null && base == null) {
                EmissionColor fallback = defaultPackActive
                        ? DefaultEmissionColors.forBlock(id.toString(), 15)
                        : BlockTextureColor.forBlock(id.toString());
                color = new LightingWorldRule(Math.round(fallback.red() * 15),
                        Math.round(fallback.green() * 15), Math.round(fallback.blue() * 15),
                        LightingWorldRule.USE_BLOCK_STATE);
            }
            LightingWorldRule chosen = color == null ? base : color;
            int strength = override.gameplayStrength() == null
                    ? chosen.gameplayStrength() : override.gameplayStrength();
            merged.put(id, new LightingWorldRule(chosen.emissionR(), chosen.emissionG(),
                    chosen.emissionB(), strength));
            origins.put(id, Origin.SERVER_CONFIG);
        }
        if (merged.size() > 8_192) throw new IllegalArgumentException("too many effective lighting rules");
        return new Snapshot(LightingWorldRuleSet.of(merged), origins, snapshot.revision() + 1L);
    }

    public static void install(Snapshot next) {
        snapshot = next;
    }

    public static void rebuild() {
        install(compose(LightingWorldRulesReloadListener.currentRules(),
                ServerLightingConfigStore.current(), LightingWorldRulesReloadListener.currentDefaultIds(),
                LightingWorldRulesReloadListener.defaultPackActive()));
    }

    public static void reset() {
        WrenchLightingPacks.reset();
        snapshot = new Snapshot(LightingWorldRuleSet.EMPTY, Map.of(), 0L);
    }
}
