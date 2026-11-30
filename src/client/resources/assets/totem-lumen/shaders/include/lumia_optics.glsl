#ifndef TOTEM_LUMIA_OPTICS
#define TOTEM_LUMIA_OPTICS
layout(std140) uniform LumiaEnvironment {
    mat4 LumiaHeldLights;
    mat4 LumiaDirections;
    vec4 LumiaSky;
    vec3 LumiaCameraInVolume;
};
// The first held light's RGB descriptor has a spare W component even with two lights.
bool lumiaGlassRefraction() { return (int(LumiaHeldLights[1].w) & 1) == 0; }
bool lumiaGlassReflections() { return (int(LumiaHeldLights[1].w) & 2) == 0; }
bool lumiaWaterLighting() { return (int(LumiaHeldLights[1].w) & 4) == 0; }
bool lumiaWaterReflections() { return (int(LumiaHeldLights[1].w) & 8) == 0; }
#endif
