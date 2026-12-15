package dev.totem.lumen.render;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.phys.AABB;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.block.state.properties.StairsShape;
import net.minecraft.world.level.block.state.properties.WallSide;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LumiaVoxelShapeTest {
    @Test void snowLayersUseTheirVanillaHeightInBothTracingModes() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        for (int layers = 1; layers <= 8; layers++) {
            var state = Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, layers);
            var bounds = state.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).bounds();
            int expected = layers == 8 ? 0 : 247 + layers;
            assertEquals(layers / 8.0, bounds.maxY, 0.000001);
            assertEquals(expected, LumiaVoxelShape.code(state, false));
            assertEquals(expected, LumiaVoxelShape.code(state, true));
        }
        assertEquals(0, LumiaVoxelShape.code(Blocks.SNOW_BLOCK.defaultBlockState(), false));
    }

    @Test void statePropertiesSelectEveryShaderShape() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        for (int mask = 0; mask < 16; mask++) {
            var fence = Blocks.OAK_FENCE.defaultBlockState().setValue(FenceBlock.NORTH, (mask & 1) != 0)
                    .setValue(FenceBlock.EAST, (mask & 2) != 0).setValue(FenceBlock.SOUTH, (mask & 4) != 0)
                    .setValue(FenceBlock.WEST, (mask & 8) != 0);
            assertEquals(1 + mask, LumiaVoxelShape.code(fence, true));
        }
        int code = 17;
        for (var shape : new StairsShape[]{StairsShape.STRAIGHT, StairsShape.INNER_LEFT, StairsShape.INNER_RIGHT,
                StairsShape.OUTER_LEFT, StairsShape.OUTER_RIGHT}) {
            for (var half : new Half[]{Half.BOTTOM, Half.TOP}) {
                for (var facing : new Direction[]{Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST}) {
                    var state = Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.SHAPE, shape)
                            .setValue(StairBlock.FACING, facing).setValue(StairBlock.HALF, half);
                    assertEquals(code++, LumiaVoxelShape.code(state, true));
                }
            }
        }
        for (var state : Blocks.FARMLAND.getStateDefinition().getPossibleStates()) {
            assertTrue(LumiaVoxelShape.hasLoweredTop(state));
        }
        assertTrue(LumiaVoxelShape.hasLoweredTop(Blocks.DIRT_PATH.defaultBlockState()));
        assertFalse(LumiaVoxelShape.hasLoweredTop(Blocks.DIRT.defaultBlockState()));
        var slab = Blocks.OAK_SLAB.defaultBlockState();
        assertEquals(57, LumiaVoxelShape.code(slab.setValue(SlabBlock.TYPE, SlabType.BOTTOM), true));
        assertEquals(58, LumiaVoxelShape.code(slab.setValue(SlabBlock.TYPE, SlabType.TOP), true));
        assertEquals(0, LumiaVoxelShape.code(slab.setValue(SlabBlock.TYPE, SlabType.DOUBLE), true));
        assertEquals(0, LumiaVoxelShape.code(Blocks.GLASS_PANE.defaultBlockState(), true));

    }

    @Test void movingPanelsMatchVanillaBoundsWithAndWithoutDetailedShapes() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        int i = 0;
        for (var block : new net.minecraft.world.level.block.Block[]{
                Blocks.OAK_DOOR, Blocks.IRON_DOOR, Blocks.OAK_TRAPDOOR, Blocks.IRON_TRAPDOOR}) {
            for (var state : block.getStateDefinition().getPossibleStates()) {
                var vanilla = state.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).bounds();
                for (boolean detailed : new boolean[]{false, true}) {
                    int shape = LumiaVoxelShape.code(state, detailed);
                    AABB panel = switch (shape) {
                        case 221 -> new AABB(0, 0, 0, 1, 1, 3 / 16.0);
                        case 222 -> new AABB(13 / 16.0, 0, 0, 1, 1, 1);
                        case 223 -> new AABB(0, 0, 13 / 16.0, 1, 1, 1);
                        case 224 -> new AABB(0, 0, 0, 3 / 16.0, 1, 1);
                        case 225 -> new AABB(0, 0, 0, 1, 3 / 16.0, 1);
                        case 226 -> new AABB(0, 13 / 16.0, 0, 1, 1, 1);
                        default -> fail("Missing panel for " + state);
                    };
                    assertEquals(vanilla, panel, state::toString);
                    i++;
                }
            }
        }
        assertTrue(i > 0);
    }

    @Test void gateDescriptorsRetainSwingDirectionAndWallHeightInBothModes() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var gate = Blocks.OAK_FENCE_GATE.defaultBlockState();
        int expected = 227;
        for (boolean wall : new boolean[]{false, true}) for (boolean open : new boolean[]{false, true}) {
            for (var facing : new Direction[]{Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST}) {
                var state = gate.setValue(FenceGateBlock.OPEN, open).setValue(FenceGateBlock.IN_WALL, wall)
                        .setValue(FenceGateBlock.FACING, facing);
                assertEquals(expected, LumiaVoxelShape.code(state, false));
                assertEquals(expected++, LumiaVoxelShape.code(state, true));
            }
        }
    }

    @Test void chestBaseFollowsTheVanillaFootprintInBothModes() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var chests = new java.util.ArrayList<>(Blocks.COPPER_CHEST.asList());
        chests.addAll(java.util.List.of(Blocks.CHEST, Blocks.TRAPPED_CHEST, Blocks.ENDER_CHEST));
        for (var block : chests) {
            for (var state : block.getStateDefinition().getPossibleStates()) {
                var bounds = state.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).bounds();
                // The native double model extends to the cell edge only on the joined side.
                int expected = bounds.minZ == 0 ? 244 : bounds.maxX == 1 ? 245
                        : bounds.maxZ == 1 ? 246 : bounds.minX == 0 ? 247 : 243;
                assertEquals(expected, LumiaVoxelShape.code(state, true), state::toString);
                assertEquals(expected, LumiaVoxelShape.code(state, false), state::toString);
            }
        }
    }

    @Test void wallMultipartStatesFitTheShapeByteWithMapColorIntact() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var wall = Blocks.COBBLESTONE_WALL.defaultBlockState();
        WallSide[] sides = {WallSide.NONE, WallSide.LOW, WallSide.TALL};
        int[] cells = new int[4096];
        int[] shapes = new int[4096];
        int expected = 59;
        for (boolean post : new boolean[]{false, true}) {
            for (WallSide west : sides) for (WallSide south : sides)
                for (WallSide east : sides) for (WallSide north : sides) {
                    var state = wall.setValue(WallBlock.UP, post).setValue(WallBlock.WEST, west)
                            .setValue(WallBlock.SOUTH, south).setValue(WallBlock.EAST, east)
                            .setValue(WallBlock.NORTH, north);
                    int code = LumiaVoxelShape.code(state, true);
                    assertEquals(expected, code);
                    assertEquals(code, LumiaVoxelShape.code(state.setValue(WallBlock.WATERLOGGED, true), true));
                    cells[expected] = RasterLightingVolume.LUMIA_SHAPED_TAG << 24;
                    shapes[expected++] = (63 << 8) | code;
                }
        }
        assertEquals(221, expected);
        var section = new RasterLightingVolume.Section(cells, false, shapes);
        for (int code = 59; code <= 220; code++) assertEquals((63 << 8) | code, section.shapeTexel(code));
    }

    @Test void shapeChangesRepublishWithoutChangingEmission() {
        int[] cells = new int[4096];
        int[] shapes = new int[4096];
        cells[0] = (RasterLightingVolume.LUMIA_SHAPED_TAG << 24) | 0x129bca;
        cells[8] = ((RasterLightingVolume.LUMIA_LOWERED_TAG_BASE + 63) << 24) | 0xffffff;
        cells[1] = RasterLightingVolume.LUMIA_SHAPED_TAG << 24;
        shapes[0] = (42 << 8) | 1;
        shapes[1] = (0xa31 << 16) | (12 << 8) | 221;
        var section = new RasterLightingVolume.Section(cells, true, shapes);
        assertTrue(section.hasShapes());
        assertTrue(section.matches(cells, shapes));
        assertEquals(0, section.emitter(0));
        assertEquals(8, section.emitter(1));
        assertEquals(0x40ffffff, section.voxel(8));
        assertEquals(0xa3129bca, section.voxel(0));
        // Two otherwise identical panels can have different cutouts after a state change.
        shapes[1] ^= 1 << 24;
        assertEquals(0x0a310cdd, section.shapeTexel(1));
        assertEquals(0x2a01, section.shapeTexel(0));
        assertFalse(section.matches(cells, shapes));
        assertFalse(section.matches(cells, null));
        assertFalse(new RasterLightingVolume.Section(cells).hasShapes());
    }
}
