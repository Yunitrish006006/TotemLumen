#version 330
#extension GL_ARB_separate_shader_objects : require
#define LUMIA_PROBE_WRITE
#include <totem-lumen:lumia_scene.glsl>

layout(location = 0) out vec4 fragColor;

// All placement segments lie in this axis-aligned surface-grid square. Certify its
// entire footprint once, including the positive boundary cell visited by a seam ray.
bool clearPlacement(vec3 low, vec3 u, vec3 v, float spacing) {
    // An endpoint on an integer seam can round one tiny DDA step past the minimum
    // in the negative direction. Include that neighbor before certifying the square.
    ivec3 first = ivec3(floor(low - (u + v) * .0001));
    ivec3 span = ivec3(floor(low + (u + v) * spacing)) - first;
    ivec2 size = ivec2(dot(vec3(span), u), dot(vec3(span), v));
    for (int j = 0; j <= size.y; ++j) {
        for (int i = 0; i <= size.x; ++i) {
            ivec3 cell = first + i * ivec3(u) + j * ivec3(v);
            int tag = int(round(255.0 * lumiaVoxel(cell, lumiaTile(cell >> 4)).a));
            if (tag != 0 && tag != 128 && (tag < 164 || tag > 167)) return false;
        }
    }
    return true;
}

void main() {
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    int layer = pixel.y / 130;
    bool direct = pixel.x < 130;
    ivec2 index = pixel - ivec2(direct ? 0 : 130, 130 * layer);
    float key = LumiaDirections[1][layer];
    if (key == 0.0 || any(greaterThan(index, ivec2(direct ? 128 : 8)))) {
        fragColor = vec4(0);
        return;
    }
    vec2 base = vec2(LumiaDirections[2][layer], LumiaDirections[3][layer]);
    // 直接日照用密集的格點保留陰影邊緣，環境光用較疏的格點。讀取端重建世界位置時也要使用相同間距。
    float spacing = direct ? .25 : 4.0;
    vec2 horizontal = base + vec2(index) * spacing;
    float axisOffset = 128.0 * floor(abs(key) / 128.0);
    vec3 axis = axisOffset == 0.0 ? vec3(0,1,0) : (axisOffset == 128.0 ? vec3(1,0,0) : vec3(0,0,1));
    vec3 n = axis * sign(key);
    vec3 u = axis.x > .5 ? vec3(0,1,0) : vec3(1,0,0);
    vec3 v = abs(cross(axis, u));
    vec3 low = axis * (abs(key) - axisOffset - 1.0) + n * .03 + u * horizontal.x + v * horizontal.y;
    vec3 probe = low + lumiaProbeBias;
    vec2 sampleSide = mod(base / spacing + vec2(index), 2.0) * 2.0 - 1.0;
    fragColor = vec4(lumiaDaylightProbe(probe, n, LumiaDirections[0].xyz, -1, direct, sampleSide), clearPlacement(low, u, v, spacing) ? 1.0 : 0.0);
}
