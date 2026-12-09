package dev.totem.lumen.vulkan;

import dev.totem.lumen.TotemLumenClient;
import dev.totem.lumen.gpu.GpuPbrTextureScene;

/**
 * P18C shared LabPBR surface evaluation layered after P15 + runtime shadow transforms.
 *
 * <p>The ray-hit ABI remains unchanged. Textured surface identity is reconstructed only for accepted
 * hits, keeping P14E/P17 tracing contracts stable while giving camera/GI/local-light/P16 shading one
 * canonical material sample.</p>
 */
final class P18LabPbrShadingPatch {
    private P18LabPbrShadingPatch() {
    }

    static String apply(String source) {
        // 命中確定後再依 UV 取樣材質包的法線、粗糙度與發光等資料，讓光照和反射對同一表面使用一致的材質。
        String environmentMarker = "vec3 p13EnvironmentSurfaceRadiance(\n";
        if (!source.contains(environmentMarker)) {
            throw new IllegalStateException("P18C shader marker missing: environment surface radiance");
        }

        String declarationMarker = "vec3 directionalSampleDirection(uint sampleIndex) {";
        if (!source.contains(declarationMarker)) {
            throw new IllegalStateException("P18C shader marker missing: material declaration anchor");
        }

        String declarations = ("""
                const uint P18_TEXTURE_FLAG_HAS_NORMAL = %du;
                const uint P18_TEXTURE_FLAG_HAS_SPECULAR = %du;

                struct P18SurfaceSample {
                    uint textured;
                    uint textureHandle;
                    vec2 uv;
                    vec3 albedo;
                    vec3 geometricNormal;
                    vec3 normal;
                    float ao;
                    float roughness;
                    float metallic;
                    float reflectionScale;
                    vec3 f0;
                    vec3 emission;
                };

                P18SurfaceSample p18ResolveSurface(
                        HitResult hit,
                        vec3 rayOrigin,
                        vec3 rayDirection
                );

                """).formatted(
                GpuPbrTextureScene.FLAG_HAS_NORMAL,
                GpuPbrTextureScene.FLAG_HAS_SPECULAR
        );
        source = source.replace(declarationMarker, declarations + declarationMarker);

        String helpers = VoxelRayTracingShader.loadBundledSource(
                "/assets/totem-lumen/shaders/include/p18_lab_pbr_shading.glsl") + "\n";
        source = source.replace(environmentMarker, helpers + environmentMarker);

        source = replaceRequiredOnce(
                source,
                """
                    vec3 normal = resolvedSurfaceNormal(hit, rayDirection);
                    vec3 albedo = materialColor(hit.materialId);
                    vec4 emission = materialEmission(hit.materialId);
                    vec3 emitted = emission.rgb * emission.a * uintBitsToFloat(scene.data[83]);
                """,
                """
                    P18SurfaceSample p18Surface = p18ResolveSurface(hit, rayOrigin, rayDirection);
                    vec3 normal = p18Surface.normal;
                    vec3 albedo = p18Surface.albedo * (1.0 - p18Surface.metallic * float(scene.data[46]));
                    vec3 emitted = p18Surface.emission;
                """,
                "environment material sample"
        );

        source = replaceRequiredOnce(
                source,
                "vec3 skyAmbient = p13SkyRadiance(normal) * (0.62 * p13SkyVisibility(hitPoint, normal));",
                "vec3 skyAmbient = p13SkyRadiance(normal) * (0.62 * p18Surface.ao) "
                        + "* p13SkyVisibility(hitPoint, normal);",
                "environment AO"
        );
        source = patchEnvironmentAmbientAo(source);

        source = patchGiIndirect(source);
        source = patchLocalLight(source);
        source = patchGiComposite(source);

        TotemLumenClient.LOGGER.info(
                "P18C LabPBR shading active: albedo=true, normal=true, ao=true, roughness=true, "
                        + "dielectricF0=true, hardcodedMetals=230..237, customMetalFallback=true, "
                        + "emission=true, stableRuntimeMaterialScalars=true, perTexelEmissionAuthoritative=true"
        );
        return source;
    }

    private static String patchGiIndirect(String source) {
        String startMarker = "vec3 p13OneBounceIndirectRgb(\n";
        String endMarker = "vec3 giIndirectCurrentRgb(\n";
        int start = source.indexOf(startMarker);
        int end = source.indexOf(endMarker, start);
        if (start < 0 || end < 0 || end <= start) {
            throw new IllegalStateException("P18C shader marker missing: P13 GI span");
        }

        String gi = source.substring(start, end);
        gi = replaceRequiredOnce(
                gi,
                "vec3 primaryNormal = resolvedSurfaceNormal(primaryHit, primaryDirection);",
                "P18SurfaceSample p18PrimarySurface = p18ResolveSurface(\n"
                        + "        primaryHit, primaryOrigin, primaryDirection\n"
                        + "    );\n"
                        + "    vec3 primaryNormal = p18PrimarySurface.normal;",
                "P13 GI primary normal"
        );
        gi = replaceRequiredOnce(
                gi,
                "return materialColor(primaryHit.materialId) * incomingRadiance * GI_STRENGTH;",
                "return p18PrimarySurface.albedo\n"
                        + "            * (1.0 - p18PrimarySurface.metallic * float(scene.data[46]))\n"
                        + "            * p18PrimarySurface.ao\n"
                        + "            * incomingRadiance\n"
                        + "            * GI_STRENGTH;",
                "P13 GI primary material"
        );
        return source.substring(0, start) + gi + source.substring(end);
    }

    private static String patchEnvironmentAmbientAo(String source) {
        String startMarker = "vec3 p13EnvironmentSurfaceRadiance(\n";
        String endMarker = "vec3 p13OneBounceIndirectRgb(\n";
        int start = source.indexOf(startMarker);
        int end = source.indexOf(endMarker, start);
        if (start < 0 || end < 0 || end <= start) {
            throw new IllegalStateException("P18C shader marker missing: environment span for AO");
        }

        String environment = source.substring(start, end);
        String facingNeedle = " * facing + emitted;";
        int firstFacing = environment.indexOf(facingNeedle);
        int secondFacing = firstFacing < 0
                ? -1
                : environment.indexOf(facingNeedle, firstFacing + facingNeedle.length());
        int thirdFacing = secondFacing < 0
                ? -1
                : environment.indexOf(facingNeedle, secondFacing + facingNeedle.length());
        if (firstFacing < 0 || secondFacing < 0 || thirdFacing >= 0) {
            throw new IllegalStateException(
                    "P18C shader marker missing/ambiguous: dimension ambient facing returns"
            );
        }

        environment = environment.substring(0, firstFacing)
                + " * (facing * p18Surface.ao) + emitted;"
                + environment.substring(firstFacing + facingNeedle.length());
        secondFacing = environment.indexOf(
                facingNeedle,
                firstFacing + " * (facing * p18Surface.ao) + emitted;".length()
        );
        if (secondFacing < 0) {
            throw new IllegalStateException("P18C shader marker missing: second ambient facing return");
        }
        environment = environment.substring(0, secondFacing)
                + " * (facing * p18Surface.ao) + emitted;"
                + environment.substring(secondFacing + facingNeedle.length());

        String fallbackNeedle = "return albedo * vec3(0.060, 0.070, 0.090) + emitted;";
        int fallback = environment.indexOf(fallbackNeedle);
        if (fallback < 0) {
            throw new IllegalStateException("P18C shader marker missing: fallback ambient return");
        }
        environment = environment.substring(0, fallback)
                + "return albedo * vec3(0.060, 0.070, 0.090) * p18Surface.ao + emitted;"
                + environment.substring(fallback + fallbackNeedle.length());

        return source.substring(0, start) + environment + source.substring(end);
    }

    private static String patchLocalLight(String source) {
        String startMarker = "uint localLightColor(";
        String endMarker = "uint giCurrentColor(";
        int start = source.indexOf(startMarker);
        int end = source.indexOf(endMarker, start);
        if (start < 0 || end < 0 || end <= start) {
            throw new IllegalStateException("P18C shader marker missing: localLightColor span");
        }

        String local = source.substring(start, end);
        local = replaceRequiredOnce(
                local,
                """
                    int slot = sectionSlotForVoxel(hit.voxel);
                    vec4 surfaceEmission = emissiveMode ? materialEmission(hit.materialId) : vec4(0.0);
                    vec3 emitted = surfaceEmission.rgb * surfaceEmission.a * uintBitsToFloat(scene.data[83]);
                """,
                """
                    int slot = sectionSlotForVoxel(hit.voxel);
                    P18SurfaceSample p18Surface = p18ResolveSurface(
                        hit, primaryOrigin, primaryDirection
                    );
                    vec3 p18Diffuse = p18Surface.albedo * (1.0 - p18Surface.metallic * float(scene.data[46]));
                    vec3 emitted = emissiveMode ? p18Surface.emission : vec3(0.0);
                    if (scene.data[92] == 0u) {
                        vec3 held = heldLightRgb(
                            primaryOrigin + primaryDirection * hit.distance,
                            p18Surface.normal
                        );
                        return packRgba(
                            p18Diffuse * (uintBitsToFloat(scene.data[82]) * p18Surface.ao + held) + emitted,
                            255u
                        );
                    }
                """,
                "local light material"
        );
        local = replaceRequiredOnce(
                local,
                "return packRgba(materialColor(hit.materialId) * uintBitsToFloat(scene.data[82]) + emitted, 255u);",
                "return packRgba(p18Diffuse * (uintBitsToFloat(scene.data[82]) * p18Surface.ao) + emitted, 255u);",
                "local light no-section fallback"
        );
        local = replaceRequiredOnce(
                local,
                "vec3 surfaceNormal = resolvedSurfaceNormal(hit, primaryDirection);",
                "vec3 surfaceNormal = p18Surface.normal;",
                "local light normal"
        );
        local = replaceRequiredOnce(
                local,
                "vec3 lighting = vec3(uintBitsToFloat(scene.data[82]));",
                "vec3 lighting = vec3(uintBitsToFloat(scene.data[82]) * p18Surface.ao);",
                "local light ambient AO"
        );
        local = replaceRequiredOnce(
                local,
                "return packRgba(materialColor(hit.materialId) * lighting + emitted, 255u);",
                "return packRgba(p18Diffuse * lighting + emitted, 255u);",
                "local light output"
        );
        return source.substring(0, start) + local + source.substring(end);
    }

    private static String patchGiComposite(String source) {
        String startMarker = "uint giCompositeFromIndirect(";
        int start = source.indexOf(startMarker);
        if (start < 0) {
            throw new IllegalStateException("P18C shader marker missing: GI composite");
        }
        int end = source.indexOf("void main() {", start);
        if (end < 0) {
            throw new IllegalStateException("P18C shader marker missing: main after GI composite");
        }

        String composite = source.substring(start, end);
        composite = replaceRequiredOnce(
                composite,
                """
                    vec4 emission = materialEmission(hit.materialId);
                    vec3 emitted = emission.rgb * emission.a * uintBitsToFloat(scene.data[83]);
                    vec3 localBase = materialColor(hit.materialId) * uintBitsToFloat(scene.data[82]) + emitted;
                """,
                """
                    P18SurfaceSample p18Surface = p18ResolveSurface(
                        hit, primaryOrigin, primaryDirection
                    );
                    vec3 emitted = p18Surface.emission;
                    vec3 localBase = p18Surface.albedo
                            * (1.0 - p18Surface.metallic * float(scene.data[46]))
                            * (uintBitsToFloat(scene.data[82]) * p18Surface.ao)
                            + emitted;
                """,
                "GI composite local base"
        );
        return source.substring(0, start) + composite + source.substring(end);
    }

    private static String replaceRequiredOnce(
            String source,
            String oldText,
            String newText,
            String label
    ) {
        int first = source.indexOf(oldText);
        if (first < 0) {
            throw new IllegalStateException("P18C shader marker missing: " + label);
        }
        int second = source.indexOf(oldText, first + oldText.length());
        if (second >= 0) {
            throw new IllegalStateException("P18C shader marker is ambiguous: " + label);
        }
        return source.substring(0, first) + newText + source.substring(first + oldText.length());
    }
}
