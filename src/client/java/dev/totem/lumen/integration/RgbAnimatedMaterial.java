package dev.totem.lumen.integration;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.totem.lumen.TotemLumenClient;
import it.unimi.dsi.fastutil.floats.FloatArrayList;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.geom.builders.UVPair;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.SubmitNodeCollection;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.phase.TranslucentFeatureRenderPhase;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.UvMapping;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.piston.PistonMovingBlockEntity;
import net.minecraft.world.level.block.piston.MovingPistonBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Samples renderer-owned moving parts at the client tick pose, including blocks outside the camera frustum. */
final class RgbAnimatedMaterial {
    private record Pose(BlockEntity entity, long tick, float[] xyz, float[] uv,
                        List<SpriteContents> sprites, RgbMaterialGeometry material) {}
    private static final Map<Long, Pose> poses = new HashMap<>();
    private static final Set<BlockEntityType<?>> warned = new HashSet<>();

    static boolean supports(BlockState state) {
        return state.hasBlockEntity() && !(state.getBlock() instanceof MovingPistonBlock);
    }

    static boolean needsTick(ClientLevel level, BlockPos pos, BlockState state) {
        if (!supports(state)) return false;
        var entity = level.getBlockEntity(pos);
        return entity == null || Minecraft.getInstance().getBlockEntityRenderDispatcher().getRenderer(entity) != null;
    }

    static void remove(BlockPos pos) { poses.remove(pos.asLong()); }

    static void releaseChunk(int cx, int cz) {
        poses.keySet().removeIf(key -> BlockPos.getX(key) >> 4 == cx && BlockPos.getZ(key) >> 4 == cz);
    }

    static void clear() {
        poses.clear();
        warned.clear();
    }

    static boolean capture(ClientLevel level, BlockPos pos, BlockState state, List<RgbDoorScene.Panel> result) {
        var entity = level.getBlockEntity(pos);
        if (entity == null || entity instanceof PistonMovingBlockEntity || entity.isRemoved()) return false;
        var client = Minecraft.getInstance();
        BlockEntityRenderer<BlockEntity, BlockEntityRenderState> renderer =
                client.getBlockEntityRenderDispatcher().getRenderer(entity);
        if (renderer == null) return false;
        long key = pos.asLong(), tick = level.getGameTime();
        Pose pose = poses.get(key);
        if (pose == null || pose.entity != entity || pose.tick != tick) {
            var camera = client.gameRenderer.gameRenderState().levelRenderState.cameraRenderState;
            if (camera == null || camera.pos == null) return false;
            try {
                var renderState = renderer.createRenderState();
                renderer.extractRenderState(entity, renderState, 1.0f, camera.pos, null);
                var collector = new MaterialCollector();
                renderer.submit(renderState, new PoseStack(), collector, camera);
                var vertices = collector.models.vertices;
                float[] xyz = vertices.xyz.toFloatArray(), uv = vertices.uv.toFloatArray();
                var sprites = vertices.sprites;
                boolean same = pose != null && pose.entity == entity && Arrays.equals(xyz, pose.xyz)
                        && Arrays.equals(uv, pose.uv) && sprites.equals(pose.sprites);
                var material = same ? pose.material : RgbMaterialGeometry.fromQuads(xyz, uv, sprites);
                pose = new Pose(entity, tick, xyz, uv, sprites, material);
                poses.put(key, pose);
            } catch (RuntimeException failure) {
                // Third-party renderers can require an active world pass. Use their available block model or shape.
                if (warned.add(entity.getType()))
                    TotemLumenClient.LOGGER.warn("RGB could not extract animated block model at {}", pos, failure);
                return false;
            }
        }
        if (pose.material == null) return false;
        result.add(new RgbDoorScene.Panel(pos.getX(), pos.getY(), pos.getZ(), state, pose.material));
        return true;
    }

    private RgbAnimatedMaterial() {}

    private static final class MaterialCollector extends SubmitNodeStorage {
        final ModelCollection models = new ModelCollection(seeThrough());
        @Override public SubmitNodeCollection order(int order) { return models; }
    }

    private static final class ModelCollection extends SubmitNodeCollection {
        final MaterialVertices vertices = new MaterialVertices();
        ModelCollection(TranslucentFeatureRenderPhase seeThrough) { super(false, seeThrough); }

        @Override
        public <S> void submitModel(Model<? super S> model, S state, PoseStack transform, RenderType type,
                                    int light, int overlay, int color, UvMapping mapping, int outlineColor) {
            if ((color >>> 24) == 0) return;
            model.resetPose();
            model.setupAnim(state);
            vertices.sprite = mapping instanceof TextureAtlasSprite sprite ? sprite.contents() : null;
            model.renderToBuffer(transform, vertices, light, overlay, color);
        }
        @Override
        public void submitBlockModel(PoseStack transform, RenderType type, List<BlockStateModelPart> parts,
                                     int[] tints, int light, int overlay, int outlineColor) {
            for (var part : parts) {
                addQuads(transform, part.getQuads(null));
                for (var face : Direction.values()) addQuads(transform, part.getQuads(face));
            }
        }

        private void addQuads(PoseStack transform, List<BakedQuad> quads) {
            for (var quad : quads) {
                var sprite = quad.materialInfo().sprite();
                vertices.sprite = sprite.contents();
                for (int i = 0; i < 4; i++) {
                    var xyz = quad.position(i);
                    long uv = quad.packedUV(i);
                    vertices.addVertex(transform.last(), xyz.x(), xyz.y(), xyz.z());
                    vertices.setUv((UVPair.unpackU(uv) - sprite.getU0()) / (sprite.getU1() - sprite.getU0()),
                            (UVPair.unpackV(uv) - sprite.getV0()) / (sprite.getV1() - sprite.getV0()));
                }
            }
        }

    }

    /** The vanilla model emitter applies transforms, visibility and UV mirroring before writing vertices. */
    private static final class MaterialVertices implements VertexConsumer {
        final FloatArrayList xyz = new FloatArrayList(), uv = new FloatArrayList();
        final List<SpriteContents> sprites = new ArrayList<>();
        SpriteContents sprite;

        @Override public VertexConsumer addVertex(float x, float y, float z) {
            if (xyz.size() % 12 == 0) sprites.add(sprite);
            xyz.add(x);
            xyz.add(y);
            xyz.add(z);
            return this;
        }
        @Override public VertexConsumer setUv(float u, float v) { uv.add(u); uv.add(v); return this; }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { return this; }
        @Override public VertexConsumer setUv3(float u, float v) { return this; }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) { return this; }
        @Override public VertexConsumer setColor(int color) { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
        @Override public VertexConsumer setLineWidth(float width) { return this; }
    }
}
