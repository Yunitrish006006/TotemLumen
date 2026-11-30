package dev.totem.lumen.render;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.EnderChestBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.WallSide;

/** Compact outline descriptor shared with the Lumia voxel ray tracer. */
public final class LumiaVoxelShape {
    private LumiaVoxelShape() {}

    /** These vanilla models share the 16 by 15 by 16 indented cube. */
    public static boolean hasLoweredTop(BlockState state) {
        return state.is(Blocks.FARMLAND) || state.is(Blocks.DIRT_PATH);
    }

    public static int code(BlockState state, boolean detailed) {
        // ChestRenderer animates the lid and lock. Only the fixed base belongs in the static volume.
        if (state.getBlock() instanceof ChestBlock) {
            return state.getValue(ChestBlock.TYPE) == ChestType.SINGLE ? 243
                    : 244 + horizontalIndex(ChestBlock.getConnectedDirection(state));
        }
        if (state.getBlock() instanceof EnderChestBlock) return 243;
        // The six panel IDs name the occupied face. Both tracing modes follow moving blocks.
        if (state.getBlock() instanceof DoorBlock) {
            Direction facing = state.getValue(DoorBlock.FACING);
            if (state.getValue(DoorBlock.OPEN)) {
                facing = state.getValue(DoorBlock.HINGE) == DoorHingeSide.RIGHT
                        ? facing.getCounterClockWise() : facing.getClockWise();
            }
            return 221 + horizontalIndex(facing.getOpposite());
        }
        if (state.getBlock() instanceof TrapDoorBlock) {
            if (state.getValue(TrapDoorBlock.OPEN))
                return 221 + horizontalIndex(state.getValue(TrapDoorBlock.FACING).getOpposite());
            return state.getValue(TrapDoorBlock.HALF) == Half.TOP ? 226 : 225;
        }
        if (state.getBlock() instanceof FenceGateBlock) {
            return 227 + horizontalIndex(state.getValue(FenceGateBlock.FACING))
                    + (state.getValue(FenceGateBlock.OPEN) ? 4 : 0)
                    + (state.getValue(FenceGateBlock.IN_WALL) ? 8 : 0);
        }
        if (!detailed) return 0;
        if (state.getBlock() instanceof FenceBlock) {
            int arms = (state.getValue(FenceBlock.NORTH) ? 1 : 0) | (state.getValue(FenceBlock.EAST) ? 2 : 0)
                    | (state.getValue(FenceBlock.SOUTH) ? 4 : 0) | (state.getValue(FenceBlock.WEST) ? 8 : 0);
            return 1 + arms;
        }
        if (state.getBlock() instanceof StairBlock) {
            int facing = horizontalIndex(state.getValue(StairBlock.FACING));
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

    private static int horizontalIndex(Direction facing) {
        return switch (facing) {
            case NORTH -> 0;
            case EAST -> 1;
            case SOUTH -> 2;
            case WEST -> 3;
            default -> throw new IllegalArgumentException("Expected horizontal facing");
        };
    }

    private static int wallDigit(WallSide side) {
        return switch (side) {
            case NONE -> 0;
            case LOW -> 1;
            case TALL -> 2;
        };
    }
}
