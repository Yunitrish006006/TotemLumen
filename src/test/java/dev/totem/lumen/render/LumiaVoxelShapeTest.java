package dev.totem.lumen.render;

import net.minecraft.SharedConstants;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.block.state.properties.StairsShape;
import net.minecraft.world.level.block.state.properties.WallSide;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LumiaVoxelShapeTest {
    @Test void statePropertiesSelectEveryShaderShape() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        for (int mask = 0; mask < 16; mask++) {
            var fence = Blocks.OAK_FENCE.defaultBlockState().setValue(FenceBlock.NORTH, (mask & 1) != 0)
                    .setValue(FenceBlock.EAST, (mask & 2) != 0).setValue(FenceBlock.SOUTH, (mask & 4) != 0)
                    .setValue(FenceBlock.WEST, (mask & 8) != 0);
            assertEquals(1 + mask, LumiaVoxelShape.code(fence));
        }
        int code = 17;
        for (var shape : new StairsShape[]{StairsShape.STRAIGHT, StairsShape.INNER_LEFT, StairsShape.INNER_RIGHT,
                StairsShape.OUTER_LEFT, StairsShape.OUTER_RIGHT}) {
            for (var half : new Half[]{Half.BOTTOM, Half.TOP}) {
                for (var facing : new Direction[]{Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST}) {
                    var state = Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.SHAPE, shape)
                            .setValue(StairBlock.FACING, facing).setValue(StairBlock.HALF, half);
                    assertEquals(code++, LumiaVoxelShape.code(state));
                }
            }
        }
        for (var state : Blocks.FARMLAND.getStateDefinition().getPossibleStates()) {
            assertTrue(LumiaVoxelShape.hasLoweredTop(state));
        }
        assertTrue(LumiaVoxelShape.hasLoweredTop(Blocks.DIRT_PATH.defaultBlockState()));
        assertFalse(LumiaVoxelShape.hasLoweredTop(Blocks.DIRT.defaultBlockState()));
        var slab = Blocks.OAK_SLAB.defaultBlockState();
        assertEquals(57, LumiaVoxelShape.code(slab.setValue(SlabBlock.TYPE, SlabType.BOTTOM)));
        assertEquals(58, LumiaVoxelShape.code(slab.setValue(SlabBlock.TYPE, SlabType.TOP)));
        assertEquals(0, LumiaVoxelShape.code(slab.setValue(SlabBlock.TYPE, SlabType.DOUBLE)));
        assertEquals(0, LumiaVoxelShape.code(Blocks.GLASS_PANE.defaultBlockState()));
        assertEquals(0, LumiaVoxelShape.code(Blocks.OAK_FENCE_GATE.defaultBlockState()));
    }

    @Test void wallMultipartStatesFitTheShapeByteWithMapColorIntact() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var wall = Blocks.COBBLESTONE_WALL.defaultBlockState();
        WallSide[] sides = {WallSide.NONE, WallSide.LOW, WallSide.TALL};
        int[] cells = new int[4096];
        short[] shapes = new short[4096];
        int expected = 59;
        for (boolean post : new boolean[]{false, true}) {
            for (WallSide west : sides) for (WallSide south : sides)
                for (WallSide east : sides) for (WallSide north : sides) {
                    var state = wall.setValue(WallBlock.UP, post).setValue(WallBlock.WEST, west)
                            .setValue(WallBlock.SOUTH, south).setValue(WallBlock.EAST, east)
                            .setValue(WallBlock.NORTH, north);
                    int code = LumiaVoxelShape.code(state);
                    assertEquals(expected, code);
                    assertEquals(code, LumiaVoxelShape.code(state.setValue(WallBlock.WATERLOGGED, true)));
                    cells[expected] = RasterLightingVolume.LUMIA_SHAPED_TAG << 24;
                    shapes[expected++] = (short) ((63 << 8) | code);
                }
        }
        assertEquals(221, expected);
        var section = new RasterLightingVolume.Section(cells, false, shapes);
        for (int code = 59; code <= 220; code++) assertEquals((63 << 8) | code, section.shapeTexel(code));
    }

    @Test void shapeChangesRepublishWithoutChangingEmission() {
        int[] cells = new int[4096];
        short[] shapes = new short[4096];
        cells[0] = (RasterLightingVolume.LUMIA_SHAPED_TAG << 24) | 0x129bca;
        cells[8] = ((RasterLightingVolume.LUMIA_LOWERED_TAG_BASE + 63) << 24) | 0xffffff;
        cells[1] = RasterLightingVolume.LUMIA_SHAPED_TAG << 24;
        shapes[0] = (42 << 8) | 1;
        shapes[1] = (12 << 8) | 58;
        var section = new RasterLightingVolume.Section(cells, true, shapes);
        assertTrue(section.hasShapes());
        assertTrue(section.matches(cells, shapes));
        assertEquals(0, section.emitter(0));
        assertEquals(8, section.emitter(1));
        assertEquals(0x40ffffff, section.voxel(8));
        assertEquals(0xa3129bca, section.voxel(0));
        shapes[0]++;
        assertEquals(0x2a01, section.shapeTexel(0));
        assertFalse(section.matches(cells, shapes));
        assertFalse(section.matches(cells, null));
        assertFalse(new RasterLightingVolume.Section(cells).hasShapes());
    }
}
