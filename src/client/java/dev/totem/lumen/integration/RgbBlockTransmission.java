package dev.totem.lumen.integration;

import com.mojang.blaze3d.platform.NativeImage;
import dev.totem.lumen.TotemLumenClient;
import dev.totem.lumen.mixin.LumiaSpritePixelsAccessor;
import dev.totem.lumen.render.RendererSettings;
import net.fabricmc.fabric.api.client.renderer.v1.Renderer;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadView;
import net.fabricmc.fabric.api.client.renderer.v1.model.FabricBlockStateModel;
import net.fabricmc.fabric.api.client.renderer.v1.sprite.FabricTextureAtlas;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.BlockStateModelSet;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.IdentityHashMap;

/** One isotropic RGB transmission level per baked block state, measured on first use on the client tick. */
public final class RgbBlockTransmission {
    public static final int NATIVE = -1;
    private static final int GRID = 8;
    private static final Direction.Axis[] AXES = Direction.Axis.values();
    private static final IdentityHashMap<BlockState, Integer> levels = new IdentityHashMap<>();
    private static BlockStateModelSet models;
    private static boolean warned;

    /** A pack swap replaces both meshes and sprite alpha. Call before advancing client light floods. */
    public static boolean refresh() {
        var client = Minecraft.getInstance();
        var next = client == null || client.getModelManager() == null ? null : client.getModelManager().getBlockStateModelSet();
        if (models == next) return false;
        models = next;
        levels.clear();
        warned = false;
        return true;
    }

    /** Returns 0 for a solid cell, 15 for a clear one, or NATIVE for Minecraft's ordinary attenuation. */
    public static int level(BlockState state) {
        if (models == null || !RendererSettings.rgbMaterialTransmission() || state.isAir()
                || state.liquid() || state.getRenderShape() != RenderShape.MODEL
                || (state.isSolidRender() && state.getLightDampening() >= 15) || state.is(Blocks.TINTED_GLASS)) {
            return NATIVE;
        }
        return levels.computeIfAbsent(state, RgbBlockTransmission::measure);
    }

    private static int measure(BlockState state) {
        var model = models.get(state);
        if (model == null || model == models.missingModel()) return NATIVE;
        var coverage = new Coverage();
        Direction.Axis axis = apertureAxis(state);
        try {
            var emitter = Renderer.get().quadEmitter(quad -> coverage.add(quad, axis));
            // One representative variant per state. An empty neighborhood keeps the scalar
            // independent of which world position first reached the propagation queue.
            ((FabricBlockStateModel) model).emitQuads(emitter, BlockAndTintGetter.EMPTY, BlockPos.ZERO,
                    state, RandomSource.create(0), direction -> false);
        } catch (RuntimeException failure) {
            if (!warned) {
                TotemLumenClient.LOGGER.warn("RGB transmission could not sample the isolated model for {}; using native attenuation", state, failure);
                warned = true;
            }
            return NATIVE;
        }
        // A block entity may draw its entire model outside the terrain pipeline.
        if (state.hasBlockEntity() && !coverage.hasQuads) return NATIVE;
        return coverage.level(axis);
    }

    // Measure doors and gates in the plane of the doorway, which remains fixed as the panel swings.
    // The resulting number applies equally to light entering from every direction.
    static Direction.Axis apertureAxis(BlockState state) {
        if (state.getBlock() instanceof DoorBlock) return state.getValue(DoorBlock.FACING).getAxis();
        if (state.getBlock() instanceof TrapDoorBlock) return Direction.Axis.Y;
        if (state.getBlock() instanceof FenceGateBlock) return state.getValue(FenceGateBlock.FACING).getAxis();
        return null;
    }

    static final class Coverage {
        private final int[][] opacity = new int[AXES.length][GRID * GRID];
        private boolean hasQuads;

        private boolean missingSprite;

        private void add(QuadView view, Direction.Axis aperture) {
            hasQuads = true;
            var texture = Minecraft.getInstance().getTextureManager().getTexture(view.atlas().getTextureLocation());
            var sprite = texture instanceof TextureAtlas atlas
                    ? ((FabricTextureAtlas)(Object)atlas).spriteFinder().find(view) : null;
            if (sprite == null) {
                missingSprite = true;
                return;
            }
            var quad = view.toBakedQuad(sprite);
            var contents = sprite.contents();
            var image = ((LumiaSpritePixelsAccessor)(Object)contents).lumia$originalImage();
            int width = contents.width(), height = contents.height();
            int frame = contents.isAnimated() ? contents.getUniqueFrames().getInt(0) : 0;
            int across = image.getWidth() / width;
            int left = (frame % across) * width, top = (frame / across) * height;
            int opacitySum = 0;
            for (int vertex = 0; vertex < 4; vertex++) opacitySum += view.color(vertex) >>> 24;
            int vertexAlpha = (opacitySum + 2) / 4;
            for (var axis : AXES) {
                if (aperture != null && axis != aperture) continue;
                LumiaPanelMasks.projectTriangles(axis, quad,
                        tri -> sample(axis, tri, image, width, height, left, top, vertexAlpha));
            }
        }

        void sample(Direction.Axis axis, LumiaPanelMasks.Triangle triangle, NativeImage image,
                    int width, int height, int left, int top, int vertexAlpha) {
            hasQuads = true;
            var samples = opacity[axis.ordinal()];
            for (int row = 0; row < GRID; row++) {
                for (int col = 0; col < GRID; col++) {
                    int index = row * GRID + col;
                    if (samples[index] == 255) continue;
                    int texel = triangle.pixel((col + .5) / GRID, (row + .5) / GRID, width, height);
                    if (texel >= 0) {
                        int alpha = image.getPixel(left + texel % width, top + texel / width) >>> 24;
                        // Count front and back faces of the same opening only once.
                        samples[index] = Math.max(samples[index], (alpha * vertexAlpha + 127) / 255);
                    }
                }
            }
        }

        int level(Direction.Axis aperture) {
            if (missingSprite) return NATIVE;
            int open = 0, total = 0;
            for (var axis : AXES) {
                if (aperture != null && aperture != axis) continue;
                for (int alpha : opacity[axis.ordinal()]) open += 255 - alpha;
                total += GRID * GRID * 255;
            }
            float fraction = (float) open / total;
            // Allow up to two extra levels, tapering the lift at both ends of the range.
            float lift = Math.min(2f, Math.min(15f * fraction, 4f * (1f - fraction)));
            return Math.round(15f * fraction + lift);
        }
    }

    private RgbBlockTransmission() {}
}
