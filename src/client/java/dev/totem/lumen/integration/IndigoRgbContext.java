package dev.totem.lumen.integration;

import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

/** Context owned by Indigo's renderer during a block mesh build. */
public interface IndigoRgbContext {
    BlockAndTintGetter totemLumen$level();
    BlockPos totemLumen$pos();
    BlockState totemLumen$state();
}
