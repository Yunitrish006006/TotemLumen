package dev.totem.lumen.vulkan;

import dev.totem.lumen.TotemLumenClient;

/**
 * P12/P13 correctness patch applied to the monolithic validation shader before shaderc compilation.
 *
 * <p>P12 keeps direct/local light outside the stochastic GI history and progressively accumulates
 * only indirect radiance. P13 layers dimension-aware environment lighting on that stable path:
 * Overworld gets a time-of-day sun/moon/sky model, Nether and End get distinct ambient
 * environments, primary sky misses expose environment radiance, and GI bounce misses can sample
 * the environment. The transform is intentionally strict and fails fast if the expected source
 * markers change.</p>
 */
final class P12GiShaderPatch {
    static final int SAMPLES_PER_FRAME = 2;
    static final int HISTORY_MAX_SAMPLES = 64;
    static final float SAMPLE_PEAK_CLAMP = 0.90f;

    private P12GiShaderPatch() {
    }

    static String apply(String source) {
        // 把維度與日夜環境帶入著色，分開本幀的直接光與要跨幀累積的間接光，避免直接光也被歷史平均。
        String marker = "uint currentTemporalSampleColor(";
        if (!source.contains(marker)) {
            throw new IllegalStateException("P12/P13 shader patch marker missing: currentTemporalSampleColor");
        }

        String helpers = VoxelRayTracingShader.loadBundledSource(
                "/assets/totem-lumen/shaders/include/p12_environment_gi.glsl") + "\n";
        source = source.replace(marker, helpers + marker);

        String branchStart = "    if (mode == 8u || mode == 9u || mode == 10u || mode == 11u) {";
        String branchEnd = "    uint pixelBase = scene.data[3];";
        int startIndex = source.indexOf(branchStart);
        int endIndex = source.indexOf(branchEnd, startIndex);
        if (startIndex < 0 || endIndex < 0 || endIndex <= startIndex) {
            throw new IllegalStateException("P12/P13 shader patch marker missing: temporal main branch");
        }

        String newMainBranch = """
                if (mode == 10u) {
                    uint giHistorySamples = 1u;
                    if (primaryHit.hit == 0u) {
                        color = packRgba(vec3(0.0), 255u);
                        writeHistory(pixel, width, primaryHit, packRgba(vec3(0.0), 255u), giHistorySamples);
                    } else {
                        uint indirectColor = giTemporalIndirectColor(
                            primaryHit, origin, direction, pixel, width, height, giHistorySamples
                        );
                        writeHistory(pixel, width, primaryHit, indirectColor, giHistorySamples);
                        color = packRgba(unpackRgb(indirectColor) * uintBitsToFloat(scene.data[84]), 255u);
                    }
                } else if (mode == 11u) {
                    // Mode 11 transfers one current linear-radiance sample plus current
                    // identity metadata. The split post-lighting pass owns all accumulation,
                    // optional reflection composition and the single gamma application.
                    uint finalHistorySamples = 1u;
                    if (primaryHit.hit == 0u) {
                        color = packRgba(p13SkyRadiance(direction), 255u);
                    } else {
                        color = giCurrentColor(
                            primaryHit, origin, direction, pixel, p13FrameSeed(), false
                        );
                    }
                    writeHistory(pixel, width, primaryHit, color, finalHistorySamples);
                } else if (mode == 8u || mode == 9u) {
                    uint directHistorySamples = 1u;
                    if (primaryHit.hit == 0u) {
                        color = packRgba(vec3(0.03, 0.05, 0.08), 255u);
                    } else {
                        color = temporalHistoryColor(
                            primaryHit, origin, direction, pixel, width, height, directHistorySamples
                        );
                    }
                    writeHistory(pixel, width, primaryHit, color, directHistorySamples);
                } else {
                    color = debugColor(primaryHit, origin, direction);
                }
                if (mode == 11u && scene.data[94] == 0u) {
                    color = packRgba(applyVanillaGamma(unpackRgb(color)), 255u);
                }
                """.indent(4);

        source = source.substring(0, startIndex) + newMainBranch + source.substring(endIndex);

        TotemLumenClient.LOGGER.info(
                "P12 GI shader correctness patch active: samplesPerFrame=runtime(1/2/4), progressiveHistory=runtime(off/16/64), peakClamp={}, history=indirect-only",
                SAMPLE_PEAK_CLAMP
        );
        TotemLumenClient.LOGGER.info(
                "P13 environment lighting patch active: dynamicOverworldSun=true, dynamicOverworldMoon=true, moonPhase=true, moonPhaseSteps=8, skyMissRadiance=true, dimensions=overworld+nether+end+fallback"
        );
        TotemLumenClient.LOGGER.info(
                "P13 celestial environment lighting active: sun=true, moon=true, moonSurfaceEnergy=0.20, stellarAmbient=starfield-patched"
        );
        return source;
    }
}
