#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:fog.glsl>
#include <minecraft:projection.glsl>
#include <minecraft:globals.glsl>
#include <minecraft:texture_sampling.glsl>
#include <minecraft:oit.glsl>
#include <minecraft:terrainglobals.glsl>
#ifndef MULTIDRAW_TERRAIN
    #include <minecraft:chunksection.glsl>
#endif

#include <totem-lumen:lumia_scene.glsl>

#ifdef LUMIA_TRANSLUCENT
#include <totem-lumen:lumia_glass.glsl>
#endif
layout(location = 7) flat in int terrainMaterial;
uniform sampler2D Sampler0;
#ifdef IMPROVED_FOG
uniform sampler2D SkySampler;
#ifdef CLOUDS_IN_FOG
uniform sampler2D CloudsSampler;
uniform sampler2D CloudsDepthSampler;
#endif
#endif
#ifdef CHECK_WATER_MASK
uniform sampler2D WaterMaskSampler;
#endif
layout(location = 5) in vec3 surfacePosition;
layout(location = 6) in vec2 surfaceLight;

layout(location = 0) in float sphericalVertexDistance;
layout(location = 1) in float cylindricalVertexDistance;
layout(location = 2) in vec4 vertexColor;
layout(location = 3) in vec2 texCoord0;
layout(location = 4) in float chunkVisibility;

#ifndef OIT_ALPHA_ONLY
layout(location = 0) out vec4 fragColor;
#endif

const float ENVIRONMENTAL_BACKGROUND_BLEND_START = 0.9;

#ifdef IMPROVED_FOG
vec3 sampleBackgroundColor(ivec2 pixelCoords) {
    vec3 skyColor = texelFetch(SkySampler, pixelCoords, 0).rgb;
    #ifdef CLOUDS_IN_FOG
    vec4 cloudColor = texelFetch(CloudsSampler, pixelCoords, 0);
    float cloudDepth = texelFetch(CloudsDepthSampler, pixelCoords, 0).r;
    float cloudsBehind = step(cloudDepth, gl_FragCoord.z);
    return mix(skyColor, cloudColor.rgb / (cloudColor.a > 0.0 ? cloudColor.a : 1.0), cloudColor.a * cloudsBehind);
    #else
    return skyColor;
    #endif
}
#endif

#ifndef OIT_ALPHA_ONLY
vec4 calculateFinalColor(vec4 color, bool applyAtmosphere) {
    if (applyAtmosphere) {
        float environmentalValue = linear_fog_value(sphericalVertexDistance, FogEnvironmentalStart, FogEnvironmentalEnd);
        float renderDistanceValue = linear_fog_value(cylindricalVertexDistance, FogRenderDistanceStart, FogRenderDistanceEnd);
        float backgroundFogValue = max(smoothstep(ENVIRONMENTAL_BACKGROUND_BLEND_START, 1.0, environmentalValue), renderDistanceValue);
        float fogValue = max(environmentalValue, renderDistanceValue);
        if (backgroundFogValue > 0.0 || chunkVisibility < 1.0) {
            #ifdef IMPROVED_FOG
            vec3 backgroundColor = sampleBackgroundColor(ivec2(gl_FragCoord.xy));
            vec3 targetColor = mix(FogColor.rgb, backgroundColor, backgroundFogValue);
            #else
            vec3 backgroundColor = FogColor.rgb;
            vec3 targetColor = backgroundColor;
            #endif
            vec3 foggedColor = mix(color.rgb, targetColor, fogValue);
            color.rgb = mix(backgroundColor, foggedColor, chunkVisibility);
        } else {
            color.rgb = mix(color.rgb, FogColor.rgb, fogValue);
        }
    } else {
        // Optical glass performs its own fog; preserve native section fade.
        color.rgb = mix(FogColor.rgb, color.rgb, chunkVisibility);
    }
    #ifdef OIT_ACCUMULATE
    color = sampleColorForAccumulation(color);
    #endif
    return color;
}
#endif

// Minecraft 已決定本像素屬於哪個地形面。從原生貼圖與頂點資料解出表面材質，再把光照送到目前的透明或不透明階段。
void main() {
    vec4 color = (UseRgss == 1 ? sampleRGSS(Sampler0, texCoord0, 1.0f / TextureSize) : sampleNearest(Sampler0, texCoord0, 1.0f / TextureSize)) * vertexColor;
    vec3 area = cross(dFdx(surfacePosition), dFdy(surfacePosition));
    vec3 normal = area * inversesqrt(max(dot(area, area), 1e-20));
    if (dot(normal, surfacePosition) > 0.0) normal = -normal;
#ifdef LUMIA_PROBE_READ
    lumiaMeshPlane = (terrainMaterial & 128) != 0;
    lumiaWaterReceiver = (terrainMaterial & 256) != 0;
    #if defined(LUMIA_TRANSLUCENT) && !defined(OIT_ALPHA_ONLY)
    lumiaWaterLayer = (terrainMaterial >> 9) - 1;
    #endif
#endif
    bool glassFace = false;
    #ifdef LUMIA_TRANSLUCENT
    glassFace = (terrainMaterial & 1) != 0;
    vec3 incident = surfacePosition * inversesqrt(max(dot(surfacePosition, surfacePosition), 1e-12));
    #ifndef OIT_ALPHA_ONLY
    // Use framebuffer derivatives to account for the backend viewport's Y convention.
    vec3 projected = lumiaGlassProjection(surfacePosition);
    vec2 orientation = sign(vec2(dFdx(projected.x), dFdy(projected.y)));
    #endif
    LumiaGlass glass;
    if (glassFace) {
        glass = lumiaGlassMaterial(terrainMaterial, color.a, incident, normal);
        color.a = glass.alpha;
    }
    #endif
    #ifdef ALPHA_CUTOUT
    if (color.a < ALPHA_CUTOUT) discard;
    #endif
    #ifdef CHECK_WATER_MASK
    float waterMaskDepth = texelFetch(WaterMaskSampler, ivec2(gl_FragCoord.xy), 0).r;
    if (gl_FragCoord.z <= waterMaskDepth) discard;
    #endif
    #ifdef OIT_ALPHA_ONLY
    executeAlphaOnlyPhase(gl_FragCoord.z, color.a);
    #else
    #ifdef LUMIA_TRANSLUCENT
    bool waterFace = (terrainMaterial & 256) != 0;
    bool nativeLit = waterFace && !lumiaWaterLighting();
    float reflectivity = waterFace && !lumiaWaterReflections() ? 0.0 : 0.12;
    #else
    const bool nativeLit = false;
    const float reflectivity = 0.025;
    #endif
    // Glass markings and ordinary translucent surfaces share the diffuse shader.
    // Unmarked glass has only its optical layer and skips diffuse lighting entirely.
    float metal = float((terrainMaterial >> 1) & 63) / 63.0;
    #ifdef LUMIA_TRANSLUCENT
    if (!glassFace || (lumiaGlassRefraction() && glass.markings > 0.0))
    #endif
        color.rgb = lumiaShade(color.rgb, surfacePosition, normal, surfaceLight,
                glassFace ? 0.0 : reflectivity, glassFace ? 0.0 : metal, nativeLit);
    #ifdef LUMIA_TRANSLUCENT
    bool opticalGlass = glassFace && (lumiaGlassRefraction() || glass.fresnel > 0.0);
    if (opticalGlass) {
        float fog = FogColor.a * total_fog_value(sphericalVertexDistance, cylindricalVertexDistance,
                FogEnvironmentalStart, FogEnvironmentalEnd, FogRenderDistanceStart, FogRenderDistanceEnd);
        color.rgb = lumiaGlassColor(glass, color.rgb, surfacePosition, normal, incident, projected, orientation, fog);
    }
    #else
    const bool opticalGlass = false;
    #endif
    fragColor = calculateFinalColor(color, !opticalGlass);
    #endif
}
