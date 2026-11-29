package dev.totem.lumen.render;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.WallSide;

/** Compact outline descriptor shared with the Lumia voxel ray tracer. */
public final class LumiaVoxelShape {
    private LumiaVoxelShape() {}

    /** These vanilla models share the 16 by 15 by 16 indented cube. */
    public static boolean hasLoweredTop(BlockState state) {
        return state.is(Blocks.FARMLAND) || state.is(Blocks.DIRT_PATH);
    }

    public static int code(BlockState state) {
        if (state.getBlock() instanceof FenceBlock) {
            int arms = (state.getValue(FenceBlock.NORTH) ? 1 : 0) | (state.getValue(FenceBlock.EAST) ? 2 : 0)
                    | (state.getValue(FenceBlock.SOUTH) ? 4 : 0) | (state.getValue(FenceBlock.WEST) ? 8 : 0);
            return 1 + arms;
        }
        if (state.getBlock() instanceof StairBlock) {
            int facing = switch (state.getValue(StairBlock.FACING)) {
                case NORTH -> 0;
                case EAST -> 1;
                case SOUTH -> 2;
                case WEST -> 3;
                default -> throw new IllegalStateException("Stair facing must be horizontal");
            };
            int shape = switch (state.getValue(StairBlock.SHAPE)) {
                case STRAIGHT -> 0;
                case INNER_LEFT -> 1;
                case INNER_RIGHT -> 2;
                case OUTER_LEFT -> 3;
                case OUTER_RIGHT -> 4;
            };
            return 17 + facing + (state.getValue(StairBlock.HALF) == Half.TOP ? 4 : 0) + 8 * shape;
        }
        if (state.getBlock() instanceof SlabBlock) {
            return switch (state.getValue(SlabBlock.TYPE)) {
                case BOTTOM -> 57;
                case TOP -> 58;
                case DOUBLE -> 0;
            };
        }
        if (state.getBlock() instanceof WallBlock) {
            // IDs 59..220 fit the descriptor byte. N/E/S/W are base-three digits.
            return 59 + wallDigit(state.getValue(WallBlock.NORTH)) + 3 * wallDigit(state.getValue(WallBlock.EAST))
                    + 9 * wallDigit(state.getValue(WallBlock.SOUTH)) + 27 * wallDigit(state.getValue(WallBlock.WEST))
                    + (state.getValue(WallBlock.UP) ? 81 : 0);
        }
        return 0;
    }

    private static int wallDigit(WallSide side) {
        return switch (side) {
            case NONE -> 0;
            case LOW -> 1;
            case TALL -> 2;
        };
    }
}
