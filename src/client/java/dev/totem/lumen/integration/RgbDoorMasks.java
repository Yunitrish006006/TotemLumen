package dev.totem.lumen.integration;

import com.mojang.blaze3d.platform.NativeImage;
import dev.totem.lumen.mixin.LumiaSpritePixelsAccessor;
import dev.totem.lumen.world.DoorPanel;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.BlockStateModelSet;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.Map;

/** Native-resolution alpha masks for RGB. Only the extracting client thread reads the stitched sprites. */
public final class RgbDoorMasks {
    private static WeakReference<BlockStateModelSet> lastModels = new WeakReference<>(null);
    private static volatile Map<BlockState, Panel> panels = Map.of();

    record Frame(int width, int height, BitSet opaque) {
        static Frame copy(NativeImage image, int width, int height, int frame) {
            int columns = image.getWidth() / width;
            int left = frame % columns * width, top = frame / columns * height;
            BitSet pixels = new BitSet();
            for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) {
                if ((image.getPixel(left + x, top + y) >>> 24) >= 128) pixels.set(y * width + x);
            }
            return new Frame(width, height, pixels);
        }

        static Frame copy(SpriteContents sprite) {
            var image = ((LumiaSpritePixelsAccessor)(Object)sprite).lumia$originalImage();
            int frame = sprite.isAnimated() ? sprite.getUniqueFrames().getInt(0) : 0;
            return copy(image, sprite.width(), sprite.height(), frame);
        }
    }

    record Face(LumiaPanelMasks.Triangle triangle, Frame frame) {}

    record Panel(Direction.Axis axis, Face[] faces) {
        boolean blocks(double x, double y, double z) {
            double u = axis == Direction.Axis.X ? z : x;
            double v = axis == Direction.Axis.Y ? z : y;
            for (Face face : faces) {
                Frame frame = face.frame;
                int pixel = face.triangle.pixel(u, v, frame.width, frame.height);
                if (pixel >= 0 && frame.opaque.get(pixel)) return true;
            }
            return false;
        }

        static Panel copy(BlockStateModel model, Direction.Axis axis, Map<SpriteContents, Frame> sprites) {
            var faces = new ArrayList<Face>();
            LumiaPanelMasks.visitPanelQuads(model, axis, quad -> {
                Frame frame = sprites.computeIfAbsent(quad.materialInfo().sprite().contents(), Frame::copy);
                LumiaPanelMasks.projectTriangles(axis, quad, triangle -> faces.add(new Face(triangle, frame)));
            });
            return faces.isEmpty() ? null : new Panel(axis, faces.toArray(Face[]::new));
        }
    }

    private RgbDoorMasks() {}

    /** Publish before RGB extraction. A new model set changes the visual lighting even in an unchanged world. */
    public static boolean refresh() {
        var models = Minecraft.getInstance().getModelManager().getBlockStateModelSet();
        if (models == null || models == lastModels.get()) return false;
        var next = new IdentityHashMap<BlockState, Panel>();
        var sprites = new IdentityHashMap<SpriteContents, Frame>();
        var axes = new EnumMap<Direction.Axis, Map<BlockStateModel, Panel>>(Direction.Axis.class);
        for (var block : BuiltInRegistries.BLOCK) {
            if (!(block instanceof DoorBlock || block instanceof TrapDoorBlock)) continue;
            for (var state : block.getStateDefinition().getPossibleStates()) {
                var axis = DoorPanel.face(state).getAxis();
                var byModel = axes.computeIfAbsent(axis, unused -> new IdentityHashMap<>());
                var model = models.get(state);
                if (model == null) continue;
                var panel = byModel.computeIfAbsent(model, key -> Panel.copy(key, axis, sprites));
                if (panel != null) next.put(state, panel);
            }
        }
        panels = next;
        lastModels = new WeakReference<>(models);
        return true;
    }

    static Panel panel(BlockState state) {
        return panels.get(state);
    }

    /** The caller supplies the hit in block-local coordinates. Unknown panel geometry blocks light. */
    public static boolean blocks(BlockState state, double x, double y, double z) {
        Panel panel = panel(state);
        return panel == null || panel.blocks(x, y, z);
    }
}
