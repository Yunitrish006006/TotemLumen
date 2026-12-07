package dev.totem.lumen.world;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.Half;

/** Cell face occupied by a hinged panel, shared by RGB propagation and Lumia geometry. */
public final class DoorPanel {
    private DoorPanel() {}

    public static Direction face(BlockState state) {
        if (state.getBlock() instanceof DoorBlock) {
            Direction facing = state.getValue(DoorBlock.FACING);
            if (state.getValue(DoorBlock.OPEN)) {
                facing = state.getValue(DoorBlock.HINGE) == DoorHingeSide.RIGHT
                        ? facing.getCounterClockWise() : facing.getClockWise();
            }
            return facing.getOpposite();
        }
        if (state.getBlock() instanceof TrapDoorBlock) {
            if (state.getValue(TrapDoorBlock.OPEN)) return state.getValue(TrapDoorBlock.FACING).getOpposite();
            return state.getValue(TrapDoorBlock.HALF) == Half.TOP ? Direction.UP : Direction.DOWN;
        }
        return null;
    }
}
