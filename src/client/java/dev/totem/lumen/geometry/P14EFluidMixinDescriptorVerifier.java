package dev.totem.lumen.geometry;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.blaze3d.vertex.QuadInstance;
import com.mojang.blaze3d.vertex.SectionBufferBuilder;
import dev.totem.lumen.mixin.FluidRendererCaptureMixin;
import dev.totem.lumen.mixin.LumiaTerrainTagWriterMixin;
import dev.totem.lumen.profile.lumia.LumiaTerrainMaterials;
import dev.totem.lumen.scene.FluidGeometrySnapshot;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadView;
import net.minecraft.client.color.block.BlockTintSource;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.FluidRenderer;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import org.joml.Vector3fc;

import java.lang.reflect.Method;
import java.util.Arrays;

/** Build-time ABI gate for Minecraft 26.4 fluid capture and terrain face writers. */
public final class P14EFluidMixinDescriptorVerifier {
    private static final Class<?>[] TESSELATE = {
            BlockAndTintGetter.class, BlockPos.class, FluidRenderer.Output.class,
            BlockState.class, FluidState.class
    };
    private static final Class<?>[] ADD_FACE = {
            ChunkSectionLayer.class, FluidRenderer.Output.class, float.class, float.class, float.class,
            Vector3fc.class, float.class, float.class, Vector3fc.class, float.class, float.class,
            Vector3fc.class, float.class, float.class, Vector3fc.class, float.class, float.class,
            int.class, int.class, int.class, Direction.class, boolean.class
    };

    private P14EFluidMixinDescriptorVerifier() {}

    public static void main(String[] args) throws Exception {
        verifyWrapped(FluidRenderer.class, "tesselate", TESSELATE, FluidRendererCaptureMixin.class,
                "totemLumen$captureFluid");
        verifyWrapped(FluidRenderer.class, "addFace", ADD_FACE, FluidRendererCaptureMixin.class,
                "totemLumen$captureFace");
        Method tint = BlockTintSource.class.getDeclaredMethod("colorInWorld",
                BlockState.class, BlockAndTintGetter.class, BlockPos.class);
        if (tint.getReturnType() != int.class || FluidRendererCaptureMixin.class
                .getDeclaredMethod("totemLumen$captureFluidTint", int.class).getReturnType() != int.class)
            throw new IllegalStateException("Fluid tint source descriptor changed");
        var output = FluidRenderer.Output.class.getDeclaredMethod("put", ChunkSectionLayer.class,
                float.class, float.class, float.class, BakedQuad.class, int.class, int.class, int.class);
        if (output.getReturnType() != void.class) throw new IllegalStateException("Fluid output descriptor changed");
        verifyWrapped(SectionBufferBuilder.class, "addFluidQuad", new Class<?>[]{
                float.class, float.class, float.class, BakedQuad.class, int.class, int.class, int.class
        }, LumiaTerrainTagWriterMixin.class, "totemLumen$tagFluid");
        Class<?> fabricWriter = Class.forName(
                "net.fabricmc.fabric.impl.client.indigo.renderer.render.SectionBufferBuilderExtension");
        verifyWrapped(fabricWriter, "addQuad", new Class<?>[]{
                float.class, float.class, float.class, QuadView.class, QuadInstance.class
        }, LumiaTerrainTagWriterMixin.class, "totemLumen$tagFabric");
        verifyMaterialTags();
        verifySectionLocalCapture();
        System.out.println("P14E fluid descriptor verification PASS: minecraft=26.4, fluidOutput=packedQuad, "
                + "nativeAndFabricFaceWriters=true, waterTag=127/255, nativeBrightness=true");
    }

    private static void verifyWrapped(Class<?> target, String methodName, Class<?>[] parameters,
                                      Class<?> mixin, String handlerName) throws Exception {
        if (target.getDeclaredMethod(methodName, parameters).getReturnType() != void.class)
            throw new IllegalStateException(target.getName() + "." + methodName + " return type changed");
        Class<?>[] handlerParameters = Arrays.copyOf(parameters, parameters.length + 1);
        handlerParameters[parameters.length] = Operation.class;
        if (mixin.getDeclaredMethod(handlerName, handlerParameters).getReturnType() != void.class)
            throw new IllegalStateException(handlerName + " wrapper descriptor changed");
    }

    private static void verifyMaterialTags() {
        float y = 2.887889f;
        if (LumiaTerrainMaterials.waterFaceTag(y, y, y, y) != 255)
            throw new AssertionError("Flat water tag changed");
        for (int i = 0; i < 4; i++) {
            float[] ys = {y, y, y, y};
            ys[i] = Math.nextUp(y);
            if (LumiaTerrainMaterials.waterFaceTag(ys[0], ys[1], ys[2], ys[3]) != 127)
                throw new AssertionError("Sloped water was certified at corner " + i);
        }
        int position = 0x0056a43e;
        for (int tag : new int[]{0, 1, 126, 127, 128, 254, 255}) {
            int packed = LumiaTerrainMaterials.packedPositionTag(position, tag);
            if ((packed & 0x00ffffff) != position || (packed >>> 24) != tag)
                throw new AssertionError("Tag overwrote terrain position: " + tag);
        }
        try {
            LumiaTerrainMaterials.packedPositionTag(0x01000000, 1);
            throw new AssertionError("An occupied tag byte was accepted");
        } catch (IllegalArgumentException expected) {
            // Refuse to corrupt a future Minecraft/Fabric layout.
        }
    }

    private static void verifySectionLocalCapture() throws Exception {
        Method coordinate = FluidRendererCaptureMixin.class.getDeclaredMethod(
                "totemLumen$sectionCoordinate", float.class, float.class);
        coordinate.setAccessible(true);
        float x = (float) coordinate.invoke(null, 3f, 0.25f);
        float y = (float) coordinate.invoke(null, 9f, 0.875f);
        float z = (float) coordinate.invoke(null, 15f, 0.5f);
        var snapshot = new FluidGeometrySnapshot("test", "water", -13, 73, 31, true, -1,
                new float[]{x, y, z, x, y, z, x, y, z, x, y, z}, new float[8], new int[]{-1},
                new boolean[]{false});
        if (snapshot.worldVertexX(0, 0) != -12.75 || snapshot.worldVertexY(0, 0) != 73.875
                || snapshot.worldVertexZ(0, 0) != 31.5) {
            throw new AssertionError("Fluid capture lost section-local block offset");
        }
    }

}
