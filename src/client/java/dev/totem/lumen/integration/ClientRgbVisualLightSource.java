package dev.totem.lumen.integration;

import dev.totem.lumen.gameplay.light.GameplayLightSource;
import dev.totem.lumen.gameplay.light.PackedRgbLight;
import dev.totem.lumen.gameplay.light.RgbLightAttenuation;
import dev.totem.lumen.world.LightingWorldRule;
import dev.totem.lumen.world.DoorPanel;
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
        return brighten(ruleEmission(state));
    }

    static char ruleEmission(BlockState state) {
        String sourceId = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
        LightingWorldRule rule = ClientLightingWorldRules.ruleFor(sourceId);
        return GameplayLightSource.packedFor(state, rule);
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

    static Direction blockedFace(BlockState state) {
        var face = DoorPanel.face(state);
        return face != null && RgbBlockTransmission.level(state) < 0 ? face : null;
    }

    static char enter(int packed, BlockState state, Direction travel, float tuning, int transmission) {
        if (transmission < 0) return RgbLightAttenuation.enter(packed, state, travel, tuning);
        if (transmission == 0) return 0;
        var fluid = state.getFluidState();
        int dampening = fluid.isEmpty() ? 0 : fluid.createLegacyBlock().getLightDampening();
        char step = RgbLightAttenuation.attenuate(packed, dampening, tuning);
        int alpha = (PackedRgbLight.alpha(step) * transmission + 7) / 15;
        return alpha == 0 ? 0 : (char)((step & 0xfff) | (alpha << 12));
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
