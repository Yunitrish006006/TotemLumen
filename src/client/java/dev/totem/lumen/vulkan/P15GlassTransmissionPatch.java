package dev.totem.lumen.vulkan;

import dev.totem.lumen.TotemLumenClient;

/**
 * P15A glass transmission baseline layered after P13/P14 correctness patches.
 *
 * <p>Clear/stained glass metadata is encoded in spare geometry bits. This patch filters camera,
 * sun, moon, sky, local-light and GI rays through up to eight transmissive voxels, accumulating RGB
 * tint and attenuation without growing the 32-bit voxel ABI. Refraction/Fresnel remain future work.</p>
 */
final class P15GlassTransmissionPatch {
    private P15GlassTransmissionPatch() {
    }

    static String apply(String source) {
        // 光線穿過玻璃時累積透光顏色，再沿原方向找後面的表面。因此玻璃會同時改變遮蔽強度和穿透光的色調。
        String skyVisibilityMarker = "float p13SkyVisibility(vec3 hitPoint, vec3 normal) {";
        if (!source.contains(skyVisibilityMarker)) {
            throw new IllegalStateException("P15 glass patch marker missing: P13 sky visibility");
        }

        String helpers = VoxelRayTracingShader.loadBundledSource(
                "/assets/totem-lumen/shaders/include/p15_glass_transmission.glsl") + "\n";
        source = source.replace(skyVisibilityMarker, helpers + skyVisibilityMarker);

        String oldSkyVisibility = """
                float p13SkyVisibility(vec3 hitPoint, vec3 normal) {
                    // A single world-up ray is a deliberately conservative baseline: sealed rooms
                    // become sky-dark, while exposed horizontal/vertical surfaces still receive sky.
                    vec3 skyDirection = vec3(0.0, 1.0, 0.0);
                    vec3 skyOrigin = hitPoint + normal * 0.035;
                    HitResult skyBlocker = traceRay(skyOrigin, skyDirection);
                    return skyBlocker.hit == 0u ? 1.0 : 0.0;
                }
                """;
        String newSkyVisibility = """
                vec3 p13SkyVisibility(vec3 hitPoint, vec3 normal) {
                    vec3 skyDirection = vec3(0.0, 1.0, 0.0);
                    vec3 skyOrigin = hitPoint + normal * 0.035;
                    return p15RayTransmission(
                        skyOrigin,
                        skyDirection,
                        uintBitsToFloat(scene.data[7])
                    );
                }
                """;
        source = replaceRequiredOnce(source, oldSkyVisibility, newSkyVisibility, "colored sky transmission");

        String oldCelestialVisibility = """
                        float visibility = 0.0;
                        if (nDotL > 0.0 && sunStrength > 0.0001) {
                            vec3 shadowOrigin = hitPoint + normal * 0.025 + sunDirection * 0.01;
                            HitResult blocker = traceRay(shadowOrigin, sunDirection);
                            visibility = blocker.hit == 0u ? 1.0 : 0.0;
                        }

                        vec3 moonDirection = p13MoonDirection();
                        float moonNDotL = max(dot(normal, moonDirection), 0.0);
                        float moonStrength = p13MoonStrength(moonDirection);
                        float moonVisibility = 0.0;
                        if (moonNDotL > 0.0 && moonStrength > 0.0001) {
                            vec3 moonShadowOrigin = hitPoint + normal * 0.025 + moonDirection * 0.01;
                            HitResult moonBlocker = traceRay(moonShadowOrigin, moonDirection);
                            moonVisibility = moonBlocker.hit == 0u ? 1.0 : 0.0;
                        }

                        vec3 skyAmbient = p13SkyRadiance(normal) * (0.62 * p13SkyVisibility(hitPoint, normal));
                        vec3 sun = p13SunColor(sunDirection)
                                * (0.92 * nDotL * visibility * sunStrength);
                        vec3 moon = p13MoonColor()
                                * (0.20 * moonNDotL * moonVisibility * moonStrength);
                """;
        String newCelestialVisibility = """
                        vec3 sunTransmission = vec3(0.0);
                        if (nDotL > 0.0 && sunStrength > 0.0001) {
                            vec3 shadowOrigin = hitPoint + normal * 0.025 + sunDirection * 0.01;
                            sunTransmission = p15RayTransmission(
                                shadowOrigin,
                                sunDirection,
                                uintBitsToFloat(scene.data[7])
                            );
                        }

                        vec3 moonDirection = p13MoonDirection();
                        float moonNDotL = max(dot(normal, moonDirection), 0.0);
                        float moonStrength = p13MoonStrength(moonDirection);
                        vec3 moonTransmission = vec3(0.0);
                        if (moonNDotL > 0.0 && moonStrength > 0.0001) {
                            vec3 moonShadowOrigin = hitPoint + normal * 0.025 + moonDirection * 0.01;
                            moonTransmission = p15RayTransmission(
                                moonShadowOrigin,
                                moonDirection,
                                uintBitsToFloat(scene.data[7])
                            );
                        }

                        vec3 skyAmbient = p13SkyRadiance(normal) * (0.62 * p13SkyVisibility(hitPoint, normal));
                        vec3 sun = p13SunColor(sunDirection)
                                * sunTransmission
                                * (0.92 * nDotL * sunStrength);
                        vec3 moon = p13MoonColor()
                                * moonTransmission
                                * (0.08 * moonNDotL * moonStrength);
                """;
        source = replaceRequiredOnce(
                source,
                oldCelestialVisibility,
                newCelestialVisibility,
                "sun/moon transmission"
        );

        String oldBounce = """
                    HitResult bounceHit = traceRayLimited(bounceOrigin, bounceDirection, GI_MAX_DISTANCE);

                    vec3 incomingRadiance;
                    if (bounceHit.hit == 0u) {
                        incomingRadiance = p13SkyRadiance(bounceDirection);
                    } else {
                        incomingRadiance = p13EnvironmentSurfaceRadiance(
                            bounceHit,
                            bounceOrigin,
                            bounceDirection
                        );
                    }
                """;
        String newBounce = """
                    P15TraceResult bounceTrace = p15TraceFiltered(
                        bounceOrigin,
                        bounceDirection,
                        GI_MAX_DISTANCE
                    );
                    HitResult bounceHit = bounceTrace.hit;

                    vec3 incomingRadiance;
                    if (bounceHit.hit == 0u) {
                        incomingRadiance = p13SkyRadiance(bounceDirection) * bounceTrace.transmission;
                    } else {
                        incomingRadiance = p13EnvironmentSurfaceRadiance(
                            bounceHit,
                            bounceOrigin,
                            bounceDirection
                        ) * bounceTrace.transmission;
                    }
                """;
        source = replaceRequiredOnce(source, oldBounce, newBounce, "GI bounce transmission");

        source = patchLocalLightFunction(source);

        source = replaceRequiredOnce(
                source,
                "HitResult primaryHit = traceRay(origin, direction);",
                "P15TraceResult p15PrimaryTrace = p15TraceFiltered(\n"
                        + "        origin, direction, uintBitsToFloat(scene.data[7])\n"
                        + "    );\n"
                        + "    HitResult primaryHit = p15PrimaryTrace.hit;\n"
                        + "    vec3 p15PrimaryTransmission = p15PrimaryTrace.transmission;",
                "primary filtered trace"
        );

        source = replaceRequiredOnce(
                source,
                "color = packRgba(p13SkyRadiance(direction), 255u);",
                "color = packRgba(p13SkyRadiance(direction) * p15PrimaryTransmission, 255u);",
                "primary sky transmission"
        );
        source = replaceRequiredOnce(
                source,
                "color = packRgba(unpackRgb(indirectColor) * uintBitsToFloat(scene.data[84]), 255u);",
                "color = packRgba(unpackRgb(indirectColor) * uintBitsToFloat(scene.data[84])"
                        + " * p15PrimaryTransmission, 255u);",
                "indirect debug transmission"
        );
        source = patchGiCompositeCall(source);

        TotemLumenClient.LOGGER.info(
                "P15 transmission active: materialTable=true, runtimeLayers=true, runtimeAttenuation=true, panes=true, sun+moon+sky+local+GI=true, refraction=false"
        );
        return source;
    }

    private static String patchLocalLightFunction(String source) {
        String localStartMarker = "uint localLightColor(";
        String localEndMarker = "uint giCurrentColor(";
        int localStart = source.indexOf(localStartMarker);
        int localEnd = source.indexOf(localEndMarker, localStart);
        if (localStart < 0 || localEnd < 0 || localEnd <= localStart) {
            throw new IllegalStateException("P15 glass patch marker missing: localLightColor span");
        }

        String local = source.substring(localStart, localEnd);
        local = replaceRequiredOnce(
                local,
                "float sampleLighting = 0.0;",
                "vec3 sampleLighting = vec3(0.0);",
                "area light sample accumulator"
        );
        local = replaceRequiredOnce(
                local,
                "float visibility = 1.0;",
                "vec3 lightTransmission = vec3(1.0);",
                "local area light visibility declaration"
        );
        local = replaceRequiredOnce(
                local,
                "HitResult blocker = traceRayLimited(shadowOrigin, lightDirection, shadowMaxDistance);",
                "lightTransmission = p15RayTransmission(shadowOrigin, lightDirection, shadowMaxDistance);",
                "local area light blocker trace"
        );
        local = replaceRequiredOnce(
                local,
                "visibility = blocker.hit == 0u ? 1.0 : 0.0;",
                "// P15 RGB transmission already includes visibility and stained-glass tint.",
                "local area light blocker result"
        );
        local = replaceRequiredOnce(
                local,
                "sampleLighting += nDotL * emitterCosine * attenuation * visibility;",
                "sampleLighting += lightTransmission * (nDotL * emitterCosine * attenuation);",
                "local area light sample accumulation"
        );
        return source.substring(0, localStart) + local + source.substring(localEnd);
    }

    private static String patchGiCompositeCall(String source) {
        String marker = "color = giCompositeFromIndirect(";
        int start = source.indexOf(marker);
        if (start < 0) {
            marker = "color = giCurrentColor(";
            start = source.indexOf(marker);
            if (start < 0) {
                throw new IllegalStateException("P15 glass patch marker missing: current GI composite call");
            }
        }
        int end = source.indexOf(");", start);
        if (end < 0) {
            throw new IllegalStateException("P15 glass patch marker missing: GI composite call end");
        }
        end += 2;
        String call = source.substring(start, end);
        if (!call.contains("primaryHit")
                || (marker.contains("giCompositeFromIndirect") && !call.contains("indirectColor"))) {
            throw new IllegalStateException("P15 glass patch GI composite call did not match expected arguments");
        }
        String replacement = "color = packRgba(unpackRgb(" + call.substring("color = ".length(), call.length() - 1)
                + ") * p15PrimaryTransmission, 255u);";
        return source.substring(0, start) + replacement + source.substring(end);
    }

    private static String replaceRequiredOnce(String source, String oldText, String newText, String label) {
        int first = source.indexOf(oldText);
        if (first < 0) {
            throw new IllegalStateException("P15 glass patch marker missing: " + label);
        }
        int second = source.indexOf(oldText, first + oldText.length());
        if (second >= 0) {
            throw new IllegalStateException("P15 glass patch marker is ambiguous: " + label);
        }
        return source.substring(0, first) + newText + source.substring(first + oldText.length());
    }
}
