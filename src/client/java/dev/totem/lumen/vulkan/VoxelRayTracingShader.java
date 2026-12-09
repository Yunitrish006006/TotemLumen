package dev.totem.lumen.vulkan;

import dev.totem.lumen.gameplay.light.RgbLightAttenuation;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

/** Source shared by the voxel traversal, GI and split reflection pipelines. */
final class VoxelRayTracingShader {
    private static final String RESOURCE = "/assets/totem-lumen/shaders/compute/voxel_ray_tracing.comp";
    static final String SOURCE = loadSource();

    private VoxelRayTracingShader() {}

    private static String loadSource() {
        return loadBundledSource(RESOURCE).replace("RGB_RADIAL_DISTANCE_SCALE_VALUE",
                Float.toString(RgbLightAttenuation.RADIAL_DISTANCE_SCALE));
    }

    static String loadBundledSource(String resource) {
        try (var stream = VoxelRayTracingShader.class.getResourceAsStream(resource)) {
            if (stream == null) throw new IllegalStateException("Missing bundled shader " + resource);
            // Shader patches and the SPIR-V cache use the canonical LF source on every platform.
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8)
                    .replace("\r\n", "\n");
        } catch (IOException failure) {
            throw new UncheckedIOException("Failed to read bundled shader " + resource, failure);
        }
    }

    static String applySurfaceLighting(String source) {
        // 這些步驟依序改寫同一份 GLSL；後面的幾何、品質與材質處理會尋找前一步產生的函式。主光照與反射共用這個順序。
        source = P12GiShaderPatch.apply(source);
        source = P13EndBrightnessPatch.apply(source);
        source = P14GeometryShaderPatch.apply(source);
        source = P14CommonGeometryPatch.apply(source);
        source = P14GeometryCorrectionPatch.apply(source);
        source = P13SkyOcclusionPatch.apply(source);
        source = RendererQualityShaderPatch.apply(source);
        return P18LabPbrShadingPatch.apply(source);
    }
}
