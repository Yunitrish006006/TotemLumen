#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:fog.glsl>
#include <minecraft:globals.glsl>
#include <minecraft:projection.glsl>
#include <minecraft:terrainglobals.glsl>
#ifndef MULTIDRAW_TERRAIN
    #include <minecraft:chunksection.glsl>
#endif

#ifdef MULTIDRAW_TERRAIN
layout(location = 0) in ivec3 ChunkPosition;
layout(location = 1) in float ChunkVisibility;
layout(location = 2) in ivec2 BufferStartOffsets;
#endif

uniform usamplerBuffer TerrainVertexBuffer;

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

vec3 unpackPosition(uint packed) {
    return vec3(int(packed & 0xFFu) - 7, int((packed >> 8u) & 0xFFu) - 7,
            int((packed >> 16u) & 0xFFu) - 7) / 15.0;
}

vec4 unpackUnorm(uint packed) {
    return vec4(packed & 0xFFu, (packed >> 8u) & 0xFFu,
            (packed >> 16u) & 0xFFu, (packed >> 24u) & 0xFFu) / 255.0;
}

// 26.4's packed face data keeps one byte for Lumia tags in the high position byte.
// Java must initialize that byte for every vanilla and Fabric face before this shader is used.
// Values 127/255 represent water without/with the planar flag; other values retain the
// previous material byte. Water's native directional shade remains in the brightness byte.
struct VertexData {
    vec3 position;
    vec4 color;
    vec2 uv0;
    vec2 uv2;
    int tag;
    float brightness;
};

VertexData decodeVertex(int vertexID) {
    int faceID = vertexID >> 2;
    int cornerID = vertexID & 3;
    int startOffset = BufferStartOffsets.x + faceID * PER_FACE_INCREMENT;
    uvec4 face1 = texelFetch(TerrainVertexBuffer, startOffset);
    uvec4 face2 = texelFetch(TerrainVertexBuffer, startOffset + 1);
    int tag = int(face1.x >> 24u);
    bool water = tag == 127 || tag == 255;
    float brightness = float((face1.z >> (8u * uint(cornerID))) & 0xFFu) / 255.0;
    uint lightPair = cornerID >= 2 ? face2.x : face1.w;
    uint light = (lightPair >> (16u * uint(cornerID & 1))) & 0xFFFFu;
    vec2 uv2 = unpackUnorm(light).xy;
    int bakedOffset = BufferStartOffsets.y + int(face2.y) * PER_BAKED_FACE_INCREMENT
            + cornerID * PER_BAKED_FACE_VERTEX_INCREMENT;
    vec4 baked1 = uintBitsToFloat(texelFetch(TerrainVertexBuffer, bakedOffset));
    uvec4 baked2 = texelFetch(TerrainVertexBuffer, bakedOffset + 1);
    vec3 position = unpackPosition(face1.x) + baked1.xyz;
    vec4 faceColor = unpackUnorm(face1.y);
    // Native water shade is restored only when the native-light fallback is selected.
    float colorShade = water ? 1.0 : brightness;
    #ifdef C_EXTENDED_TERRAIN_VERTEX_COLORS
    vec4 color = vec4(faceColor.yzw * colorShade, faceColor.x) * unpackUnorm(baked2.y);
    #else
    vec4 color = vec4(faceColor.yzw * colorShade, 1.0);
    #endif
    return VertexData(position, color, vec2(baked1.w, uintBitsToFloat(baked2.x)), uv2, tag, brightness);
}

void main() {
    VertexData vertex = decodeVertex(gl_VertexIndex);
    vec3 pos = vertex.position + (ChunkPosition - CameraBlockPos) + CameraOffset;
    gl_Position = ProjMat * ModelViewMat * vec4(pos, 1.0);

    sphericalVertexDistance = fog_spherical_distance(pos);
    cylindricalVertexDistance = fog_cylindrical_distance(pos);
    bool water = vertex.tag == 127 || vertex.tag == 255;
    vertexColor = vertex.color;
    #ifdef LUMIA_NATIVE_LIGHT
    if (water) vertexColor.rgb *= vertex.brightness;
    vertexColor *= sample_lightmap(Sampler2, vertex.uv2);
    #else
    surfacePosition = pos;
    terrainMaterial = water ? (256 | (vertex.tag == 255 ? 128 : 0)) : vertex.tag;
    surfaceLight = clamp(vertex.uv2 * (255.0 / 240.0), 0.0, 1.0);
    #if defined(LUMIA_TRANSLUCENT) && !defined(OIT_ALPHA_ONLY)
    #ifdef LUMIA_PROBE_READ
    if ((terrainMaterial & 384) == 384) {
        // Cancel the fractional camera translation before adding the mesh height.
        // This matches the collector's section-local float addition exactly.
        int sectionY = ChunkPosition.y - CameraBlockPos.y + int(round(LumiaCameraInVolume.y + CameraOffset.y));
        float key = (float(sectionY) + vertex.position.y) + 1.0;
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
    bool nativeWater = water && !lumiaWaterLighting();
    bool nativeGlass = (terrainMaterial & 1) != 0 && !lumiaGlassRefraction();
    if (nativeWater) vertexColor.rgb *= vertex.brightness;
    if (nativeWater || nativeGlass) vertexColor.rgb *= sample_lightmap(Sampler2, vertex.uv2).rgb;
    #endif
    #endif
    texCoord0 = vertex.uv0;

    const float chunkFullyVisibleRange = 16.0;
    float dist = length(pos);
    chunkVisibility = mix(1.0, ChunkVisibility, clamp((dist - chunkFullyVisibleRange) / chunkFullyVisibleRange, 0.0, 1.0));
}
