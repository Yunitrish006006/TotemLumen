package dev.totem.lumen.gameplay.light;

import dev.totem.lumen.world.LightingWorldRule;
import dev.totem.lumen.world.LightingWorldRulesReloadListener;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** Shared source and attenuation rules used by both server authority and client prediction. */
public final class GameplayLightSource {
    private GameplayLightSource() {
    }

    public static char packedFor(BlockState state, LightingWorldRule rule) {
        // 先看當前方塊狀態是否發光，再套用規則。熄滅的燈即使有自訂顏色也應輸出零。
        int vanillaEmission = state.getLightEmission();
        if (vanillaEmission <= 0) {
            return 0;
        }
        if (rule != null) {
            return PackedRgbLight.packRgba(
                    rule.emissionR(), rule.emissionG(), rule.emissionB(),
                    rule.gameplayStrengthOr(vanillaEmission)
            );
        }
        String sourceId = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
        EmissionColor color = DefaultEmissionColors.forBlock(sourceId, vanillaEmission);
        return PackedRgbLight.packRgba(
                Math.round(color.red() * 15),
                Math.round(color.green() * 15),
                Math.round(color.blue() * 15),
                state.is(Blocks.MAGMA_BLOCK) ? 5 : vanillaEmission
        );
    }

    public static char attenuate(int packed, BlockState state) {
        return RgbLightAttenuation.attenuate(packed, state,
                LightingWorldRulesReloadListener.currentTuning().attenuationMultiplier());
    }

    public static char attenuate(int packed, BlockState state, Direction travel) {
        return RgbLightAttenuation.enter(packed, state, travel,
                LightingWorldRulesReloadListener.currentTuning().attenuationMultiplier());
    }
}
