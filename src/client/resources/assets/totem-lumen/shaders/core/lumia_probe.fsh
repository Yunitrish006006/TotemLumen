#version 330
#extension GL_ARB_separate_shader_objects : require
#define LUMIA_PROBE_WRITE
#include <totem-lumen:lumia_scene.glsl>

layout(location = 0) out vec4 fragColor;

// Each unit cell holds four quarter-block rows. The red channel also certifies the ambient square.
bool clearPlacement(int layer, ivec2 index, bool direct) {
    ivec2 cell = direct ? (index >> 2) : index * 4;
    vec4 packedRows = texelFetch(LumiaLights, ivec2(96 + layer * 33, 13) + cell, 0);
    int row = int(round(255.0 * packedRows[direct ? (index.y & 3) : 0]));
    return (row & (direct ? (1 << (index.x & 3)) : 16)) != 0;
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
    float spacing = direct ? .25 : 4.0;
    vec2 horizontal = base + vec2(index) * spacing;
    float axisOffset = 128.0 * floor(abs(key) / 128.0);
    vec3 axis = axisOffset == 0.0 ? vec3(0,1,0) : (axisOffset == 128.0 ? vec3(1,0,0) : vec3(0,0,1));
    vec3 n = axis * sign(key);
    // Clipping can move the sample origin, but it cannot illuminate the back of
    // this plane. Allow for the receiver normal tolerance of lumiaProbePlane.
    if (direct && (LumiaSky.a <= 0.0 || dot(n, LumiaDirections[0].xyz) < -angularRadius - .005)) {
        fragColor = vec4(0, 0, 0, 1);
        return;
    }
    vec3 u = axis.x > .5 ? vec3(0,1,0) : vec3(1,0,0);
    vec3 v = abs(cross(axis, u));
    vec3 low = axis * (abs(key) - axisOffset - 1.0) + n * .03 + u * horizontal.x + v * horizontal.y;
    vec3 probe = low + lumiaProbeBias;
    vec2 sampleSide = mod(base / spacing + vec2(index), 2.0) * 2.0 - 1.0;
    fragColor = vec4(lumiaDaylightProbe(probe, n, LumiaDirections[0].xyz, 0, direct, sampleSide), clearPlacement(layer, index, direct) ? 1.0 : 0.0);
}
