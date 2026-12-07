package dev.totem.lumen.integration;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.piston.PistonHeadBlock;
import net.minecraft.world.level.block.piston.PistonMovingBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.PistonType;

/** Verifies moving material ownership, seed, and origin at a section boundary in all six directions. */
final class RgbMovingMaterialsVerifier {
    static void verify() {
        verifyCandidates();
        var pos = new BlockPos(16, 80, -16);
        for (Direction direction : Direction.values()) {
            var head = Blocks.PISTON_HEAD.defaultBlockState().setValue(PistonHeadBlock.FACING, direction);
            var sticky = Blocks.STICKY_PISTON.defaultBlockState().setValue(PistonBaseBlock.FACING, direction);
            for (float progress : new float[]{0, .25f, .5f, .75f, 1}) {
                var extending = RgbMovingMaterials.pistonParts(piston(pos, head, direction, true, true, progress));
                if (extending.size() != 1 || !extending.getFirst().state().is(Blocks.PISTON_HEAD)
                        || extending.getFirst().state().getValue(PistonHeadBlock.SHORT) != (progress <= .5))
                    throw new AssertionError("Incorrect extending piston head");
                checkOrigin(extending.getFirst(), pos, direction, progress - 1, pos.relative(direction.getOpposite()));

                var retracting = RgbMovingMaterials.pistonParts(piston(pos, sticky, direction, false, true, progress));
                if (retracting.size() != 2 || !retracting.getFirst().state().is(Blocks.STICKY_PISTON)
                        || !retracting.getFirst().state().getValue(PistonBaseBlock.EXTENDED))
                    throw new AssertionError("Retracting stationary base missing");
                checkOrigin(retracting.getFirst(), pos, direction, 0, pos);
                var moving = retracting.getLast();
                if (!moving.state().is(Blocks.PISTON_HEAD) || moving.state().getValue(PistonHeadBlock.TYPE) != PistonType.STICKY
                        || moving.state().getValue(PistonHeadBlock.FACING) != direction
                        || moving.state().getValue(PistonHeadBlock.SHORT) != (progress >= .5))
                    throw new AssertionError("Retracting sticky head has incorrect state");
                checkOrigin(moving, pos, direction, 1-progress, pos.relative(direction));

                // A payload has independently oriented state and need not be a mechanism itself.
                var payload = Blocks.OAK_STAIRS.defaultBlockState();
                for (boolean push : new boolean[]{false, true}) {
                    var payloads = RgbMovingMaterials.pistonParts(piston(pos, payload, direction, push, false, progress));
                    if (payloads.size() != 1 || payloads.getFirst().state() != payload)
                        throw new AssertionError("Piston payload was replaced with a head or cube");
                    checkOrigin(payloads.getFirst(), pos, direction, push ? progress - 1 : 1-progress,
                            pos.relative(push ? direction.getOpposite() : direction));
                }
            }
        }
    }

    private static void verifyCandidates() {
        // A common Fabric multipart emitter serves every open/closed state with the same model.
        Object multipart = new Object();
        for (var block : new net.minecraft.world.level.block.Block[]{Blocks.OAK_FENCE_GATE, Blocks.OAK_TRAPDOOR,
                Blocks.PISTON, Blocks.PISTON_HEAD, Blocks.STONE_BUTTON, Blocks.LEVER}) {
            if (!RgbMovingMaterials.hasChangingModel(block, ignored -> multipart))
                throw new AssertionError("Skipped a state-driven mechanism: " + block);
        }
        // Distinct model objects for every state still do not put ordinary biomes on the ray path.
        for (var block : new net.minecraft.world.level.block.Block[]{Blocks.GRASS_BLOCK, Blocks.OAK_LEAVES,
                Blocks.TALL_GRASS, Blocks.WALL_TORCH, Blocks.OAK_LOG, Blocks.WHEAT}) {
            if (RgbMovingMaterials.hasChangingModel(block, state -> state))
                throw new AssertionError("Placement or environmental states selected as mechanisms: " + block);
        }
        var log = Blocks.OAK_LOG.defaultBlockState();
        if (!RgbMovingMaterials.reoriented(log, log.cycle(net.minecraft.world.level.block.RotatedPillarBlock.AXIS)))
            throw new AssertionError("An in-place orientation change did not activate the moved block");
    }

    private static void checkOrigin(RgbMovingMaterials.PistonPart part, BlockPos pos, Direction facing,
                                    double offset, BlockPos seed) {
        if (part.x() != pos.getX() + facing.getStepX() * offset
                || part.y() != pos.getY() + facing.getStepY() * offset
                || part.z() != pos.getZ() + facing.getStepZ() * offset || !part.seed().equals(seed))
            throw new AssertionError("Incorrect translated model or model seed: " + part);
    }

    private static PistonMovingBlockEntity piston(BlockPos pos, BlockState moved, Direction facing,
                                                  boolean extending, boolean source, float progress) {
        return new PistonMovingBlockEntity(pos, Blocks.MOVING_PISTON.defaultBlockState(),
                moved, facing, extending, source) {
            @Override public float getProgress(float partialTick) {
                if (partialTick != 1) throw new AssertionError("Expected current tick pose");
                return progress;
            }
        };
    }

    private RgbMovingMaterialsVerifier() {}
}
