#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:fog.glsl>
#include <minecraft:globals.glsl>
#include <minecraft:projection.glsl>
#include <minecraft:terrainglobals.glsl>
#ifndef MULTIDRAW_TERRAIN
    #include <minecraft:chunksection.glsl>
#endif

layout(location = 0) in vec3 Position;
layout(location = 1) in vec4 Color;
layout(location = 2) in vec2 UV0;
layout(location = 3) in ivec2 UV2;
#ifdef MULTIDRAW_TERRAIN
layout(location = 4) in ivec3 ChunkPosition;
layout(location = 5) in float ChunkVisibility;
#endif

#ifndef LUMIA_NATIVE_LIGHT
layout(location = 7) flat out int terrainMaterial;
#endif
#if defined(LUMIA_TRANSLUCENT) && !defined(OIT_ALPHA_ONLY)
#include <totem-lumen:lumia_optics.glsl>
#endif
#if defined(LUMIA_NATIVE_LIGHT) || (defined(LUMIA_TRANSLUCENT) && !defined(OIT_ALPHA_ONLY))
#include <minecraft:sample_lightmap.glsl>
uniform sampler2D Sampler2;
#endif
#ifndef LUMIA_NATIVE_LIGHT
layout(location = 5) out vec3 surfacePosition;
layout(location = 6) out vec2 surfaceLight;
#endif

layout(location = 0) out float sphericalVertexDistance;
layout(location = 1) out float cylindricalVertexDistance;
layout(location = 2) out vec4 vertexColor;
layout(location = 3) out vec2 texCoord0;
layout(location = 4) out float chunkVisibility;

void main() {
    vec3 pos = Position + (ChunkPosition - CameraBlockPos) + CameraOffset;
    gl_Position = ProjMat * ModelViewMat * vec4(pos, 1.0);

    sphericalVertexDistance = fog_spherical_distance(pos);
    cylindricalVertexDistance = fog_cylindrical_distance(pos);
    // UV2 同時攜帶 Minecraft 亮度與 Lumia 的材質標記。先遮掉高位元才可取樣原生 lightmap，否則材質編號會改變亮度。
    ivec2 nativeLight = UV2 & ivec2(255);
    int waterShade = (UV2.y >> 8) & 255;
    vertexColor = Color;
    #ifdef LUMIA_NATIVE_LIGHT
    if (waterShade != 0) vertexColor.rgb *= float(waterShade - 1) / 254.0;
    vertexColor *= sample_lightmap(Sampler2, nativeLight);
    #else
    surfacePosition = pos;
    terrainMaterial = ((UV2.x >> 8) & 255) | (waterShade != 0 ? 256 : 0);
    surfaceLight = clamp(vec2(nativeLight) / 240.0, 0.0, 1.0);
    #if defined(LUMIA_TRANSLUCENT) && !defined(OIT_ALPHA_ONLY)
    #ifdef LUMIA_PROBE_READ
    if ((terrainMaterial & 384) == 384) {
        // Cancel the fractional camera translation before adding the mesh height.
        // This matches the collector's section-local float addition exactly.
        int sectionY = ChunkPosition.y - CameraBlockPos.y + int(round(LumiaCameraInVolume.y + CameraOffset.y));
        float key = (float(sectionY) + Position.y) + 1.0;
        if (key >= 1.0 && key <= 97.0) {
            for (int i = 0; i < 4; ++i) {
                if (key == LumiaDirections[1][i]) {
                    terrainMaterial |= (i + 1) << 9;
                    break;
                }
            }
        }
    }
    #endif
    bool nativeWater = waterShade != 0 && !lumiaWaterLighting();
    bool nativeGlass = (terrainMaterial & 1) != 0 && !lumiaGlassRefraction();
    if (nativeWater) vertexColor.rgb *= float(waterShade - 1) / 254.0;
    if (nativeWater || nativeGlass) vertexColor.rgb *= sample_lightmap(Sampler2, nativeLight).rgb;
    #endif
    #endif
    texCoord0 = UV0;

    const float chunkFullyVisibleRange = 16.0;
    float dist = length(pos);
    chunkVisibility = mix(1.0, ChunkVisibility, clamp((dist - chunkFullyVisibleRange) / chunkFullyVisibleRange, 0.0, 1.0));
}
