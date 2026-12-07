package dev.totem.lumen.integration;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.piston.PistonHeadBlock;
import net.minecraft.world.level.block.piston.PistonMovingBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.PistonType;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/** Select state-driven models from the active pack, and place the pieces of moving pistons. */
final class RgbMovingMaterials {
    private static final Map<Block, Boolean> stateful = new IdentityHashMap<>();
    private static final Set<String> ORIENTATION = Set.of("axis", "facing", "half", "hinge", "rotation", "horizontal_facing");

    // Hydration, growth and snowy grass do not represent a moving part. Ignoring these common
    // metadata-only transitions also keeps entire forests and grasslands off the material ray path.
    private static final Set<String> ENVIRONMENT = Set.of("waterlogged", "persistent", "distance", "snowy",
            "moisture", "age", "stage");
    record PistonPart(BlockPos seed, BlockState state, double x, double y, double z) {}

    static void clear() {
        stateful.clear();
    }

    static boolean supports(BlockState state) {
        if (state.isAir() || state.liquid()) return false;
        if (state.hasBlockEntity()) return true;
        return stateful.computeIfAbsent(state.getBlock(), RgbMovingMaterials::hasChangingModel);
    }

    private static boolean hasChangingModel(Block block) {
        return hasChangingModel(block, Minecraft.getInstance().getModelManager().getBlockStateModelSet()::get);
    }

    static boolean hasChangingModel(Block block, Function<BlockState, ?> model) {
        var states = block.getStateDefinition().getPossibleStates();
        if (states.size() < 2) return false;
        // A placement-only choice alone does not make every wall torch or tall plant a mechanism.
        boolean solid = states.stream().allMatch(BlockState::isSolidRender);
        for (var property : block.getStateDefinition().getProperties()) {
            String name = property.getName();
            if (ENVIRONMENT.contains(name) || ORIENTATION.contains(name)) continue;
            // A procedural or multipart model can share the same Java object across properties and
            // apply its transform in emitQuads. Partial blocks with such properties remain eligible.
            if (!solid) return true;
            for (var state : states) {
                if (model.apply(state) != model.apply(state.cycle(property))) return true;
            }
        }
        return false;
    }

    static boolean reoriented(BlockState before, BlockState after) {
        if (before.getBlock() != after.getBlock()) return false;
        for (var property : before.getProperties()) {
            if (ORIENTATION.contains(property.getName()) && !before.getValue(property).equals(after.getValue(property)))
                return true;
        }
        return false;
    }

    static void capture(ClientLevel level, BlockPos pos, BlockState state, List<RgbDoorScene.Panel> result) {
        if (state.is(Blocks.MOVING_PISTON)) {
            if (level.getBlockEntity(pos) instanceof PistonMovingBlockEntity piston) {
                for (var part : pistonParts(piston)) {
                    var geometry = RgbMaterialGeometry.capture(part.state, part.seed);
                    if (geometry == null) geometry = RgbMaterialGeometry.boxes(part.state.getShape(level, part.seed));
                    if (geometry != null) result.add(new RgbDoorScene.Panel(part.x, part.y, part.z, part.state, geometry));
                }
            }
            return;
        }
        var model = RgbMaterialGeometry.capture(state, pos);
        if (model != null) result.add(new RgbDoorScene.Panel(pos.getX(), pos.getY(), pos.getZ(), state, model));
        boolean animated = RgbAnimatedMaterial.supports(state) && RgbAnimatedMaterial.capture(level, pos, state, result);
        if (!animated && model == null) {
            var bounds = RgbMaterialGeometry.boxes(state.getShape(level, pos));
            if (bounds != null) result.add(new RgbDoorScene.Panel(pos.getX(), pos.getY(), pos.getZ(), state, bounds));
        }
    }

    static List<PistonPart> pistonParts(PistonMovingBlockEntity piston) {
        var moved = piston.getMovedState();
        if (moved.isAir()) return List.of();
        var pos = piston.getBlockPos();
        PistonPart fixed = null;
        // Use the current simulation pose for the RGB terrain mesh. Vanilla seeds the moving model
        // from its source position, even when the payload crosses a chunk boundary.
        var source = pos.relative(piston.getMovementDirection().getOpposite());
        float progress = piston.getProgress(1);
        if (moved.is(Blocks.PISTON_HEAD)) {
            moved = moved.setValue(PistonHeadBlock.SHORT, progress <= .5F);
        } else if (piston.isSourcePiston() && !piston.isExtending()) {
            var base = moved.setValue(PistonBaseBlock.EXTENDED, true);
            fixed = new PistonPart(pos, base, pos.getX(), pos.getY(), pos.getZ());
            moved = Blocks.PISTON_HEAD.defaultBlockState()
                    .setValue(PistonHeadBlock.TYPE, moved.is(Blocks.STICKY_PISTON) ? PistonType.STICKY : PistonType.DEFAULT)
                    .setValue(PistonHeadBlock.FACING, moved.getValue(PistonBaseBlock.FACING))
                    .setValue(PistonHeadBlock.SHORT, progress >= .5F);
        }
        var moving = new PistonPart(source, moved, pos.getX() + (double)piston.getXOff(1),
                pos.getY() + (double)piston.getYOff(1), pos.getZ() + (double)piston.getZOff(1));
        return fixed == null ? List.of(moving) : List.of(fixed, moving);
    }

    private RgbMovingMaterials() {}
}
