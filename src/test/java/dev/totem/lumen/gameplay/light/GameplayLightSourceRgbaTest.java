package dev.totem.lumen.gameplay.light;

import dev.totem.lumen.world.LightingWorldRule;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GameplayLightSourceRgbaTest {
    @Test
    void blockRuleIsPackedWithoutNormalizingItsColor() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var torch = Blocks.TORCH.defaultBlockState();
        assertEquals(PackedRgbLight.packRgba(5, 2, 1, 11),
                GameplayLightSource.packedFor(torch, new LightingWorldRule(5, 2, 1, 11)));
        assertEquals(0, GameplayLightSource.packedFor(torch, new LightingWorldRule(15, 2, 1, 0)));
        assertEquals(0, GameplayLightSource.packedFor(Blocks.STONE.defaultBlockState(),
                new LightingWorldRule(15, 2, 1, 11)));
    }
}
