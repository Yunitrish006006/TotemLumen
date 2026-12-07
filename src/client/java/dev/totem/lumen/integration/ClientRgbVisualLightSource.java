package dev.totem.lumen.integration;

import dev.totem.lumen.gameplay.light.GameplayLightSource;
import dev.totem.lumen.gameplay.light.PackedRgbLight;
import dev.totem.lumen.gameplay.light.RgbLightAttenuation;
import dev.totem.lumen.world.LightingWorldRule;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** Stateless source rules shared by Minecraft RGB and Lumia; server gameplay light is unchanged. */
public final class ClientRgbVisualLightSource {
    private ClientRgbVisualLightSource() {
    }

    public static boolean isFire(BlockState state) {
        return state.is(Blocks.FIRE) || state.is(Blocks.SOUL_FIRE);
    }

    public static char packedFor(BlockState state) {
        String sourceId = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
        LightingWorldRule rule = ClientLightingWorldRules.ruleFor(sourceId);
        // 從同步規則算出光源色，再調亮客戶端顯示用的強度。這個值只送往畫面，生怪仍由伺服器的光場判定。
        return brighten(GameplayLightSource.packedFor(state, rule));
    }

    static char brighten(int packed) {
        if (packed == 0) return 0;
        return PackedRgbLight.packRgba(
                PackedRgbLight.hueRed(packed),
                PackedRgbLight.hueGreen(packed),
                PackedRgbLight.hueBlue(packed),
                Math.min(PackedRgbLight.MAX_CHANNEL, PackedRgbLight.alpha(packed) + 1)
        );
    }

    /** Slightly steeper visual falloff; gameplay and the source cell keep their own strengths. */
    static char attenuate(int packed, BlockState destination, Direction travel) {
        return RgbLightAttenuation.enter(packed, destination, travel,
                ClientLightingWorldRules.tuning().attenuationMultiplier());
    }

    static char attenuateRounded(
            int packed,
            float previousDistance,
            float nextDistance
    ) {
        return RgbLightAttenuation.attenuateRounded(packed, previousDistance, nextDistance,
                ClientLightingWorldRules.tuning().attenuationMultiplier());
    }

    static int attenuationLoss(int alpha, int dampening) {
        return RgbLightAttenuation.attenuationLoss(alpha, dampening);
    }

    static int roundedAttenuationLoss(int alpha, float previousDistance, float nextDistance) {
        return RgbLightAttenuation.roundedAttenuationLoss(alpha, previousDistance, nextDistance);
    }
}
