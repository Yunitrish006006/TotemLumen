#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:fog.glsl>
#include <minecraft:globals.glsl>
#include <minecraft:projection.glsl>
#include <minecraft:sample_lightmap.glsl>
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

#ifndef OIT_ALPHA_ONLY
uniform sampler2D Sampler2;
uniform sampler2D RgbFieldAtlas;
uniform sampler2D RgbFieldIndex;
#endif

layout(location = 0) out float sphericalVertexDistance;
layout(location = 1) out float cylindricalVertexDistance;
layout(location = 2) out vec4 vertexColor;
layout(location = 3) out vec2 texCoord0;
layout(location = 4) out float chunkVisibility;

#ifndef OIT_ALPHA_ONLY
uint indexWord(ivec2 position) {
    uvec4 bytes = uvec4(round(texelFetch(RgbFieldIndex, position, 0) * 255.0));
    return bytes.r | (bytes.g << 8u) | (bytes.b << 16u) | (bytes.a << 24u);
}

vec3 lightAt(ivec3 block) {
    ivec3 section = block >> 4;
    uint hash = uint(section.x) * 0x8da6b343u ^ uint(section.y) * 0xd8163841u
            ^ uint(section.z) * 0xcb1ab31fu;
    uint bucket = hash & 2047u;
    for (int probe = 0; probe < 2048; probe++) {
        uint slotPlusOne = indexWord(ivec2(int(bucket), 3));
        if (slotPlusOne == 0u) return vec3(0.0);
        ivec3 stored = ivec3(indexWord(ivec2(int(bucket), 0)),
                indexWord(ivec2(int(bucket), 1)), indexWord(ivec2(int(bucket), 2)));
        if (all(equal(section, stored))) {
            uint slot = slotPlusOne - 1u;
            ivec3 local = block & 15;
            ivec2 at = ivec2(int(slot % 64u) * 8 + local.x / 2,
                    int(slot / 64u) * 256 + local.y * 16 + local.z);
            uvec4 bytes = uvec4(round(texelFetch(RgbFieldAtlas, at, 0) * 255.0));
            uint packed = (local.x & 1) == 0 ? bytes.r | (bytes.g << 8u) : bytes.b | (bytes.a << 8u);
            uvec3 hue = uvec3(packed & 15u, (packed >> 4u) & 15u, (packed >> 8u) & 15u);
            uint alpha = (packed >> 12u) & 15u;
            // Preserve the exact integer product until converting to the rendering range.
            return vec3(hue * alpha) / 225.0;
        }
        bucket = (bucket + 1u) & 2047u;
    }
    return vec3(0.0);
}

vec3 smoothLight(ivec3 chunk, vec3 local) {
    vec3 samplePosition = local - vec3(0.5);
    ivec3 base = chunk + ivec3(floor(samplePosition));
    vec3 fraction = fract(samplePosition);
    vec3 result = vec3(0.0);
    for (int y = 0; y <= 1; y++) {
        for (int z = 0; z <= 1; z++) {
            for (int x = 0; x <= 1; x++) {
                vec3 w = mix(vec3(1.0) - fraction, fraction, vec3(x, y, z));
                result += w.x * w.y * w.z * lightAt(base + ivec3(x, y, z));
            }
        }
    }
    return result;
}
#endif

void main() {
    vec3 pos = Position + (ChunkPosition - CameraBlockPos) + CameraOffset;
    gl_Position = ProjMat * ModelViewMat * vec4(pos, 1.0);
    sphericalVertexDistance = fog_spherical_distance(pos);
    cylindricalVertexDistance = fog_cylindrical_distance(pos);
#ifndef OIT_ALPHA_ONLY
    // Keep the sky lightmap contribution while the RGBA field supplies block light.
    vec4 nativeLight = sample_lightmap(Sampler2, ivec2(0, UV2.y));
    vec3 rgb = smoothLight(ChunkPosition, Position);
    vertexColor = Color * vec4(max(nativeLight.rgb, rgb), nativeLight.a);
#else
    vertexColor = Color;
#endif
    texCoord0 = UV0;
    const float chunkFullyVisibleRange = 16.0;
    float dist = length(pos);
    chunkVisibility = mix(1.0, ChunkVisibility, clamp((dist - chunkFullyVisibleRange) / chunkFullyVisibleRange, 0.0, 1.0));
}
