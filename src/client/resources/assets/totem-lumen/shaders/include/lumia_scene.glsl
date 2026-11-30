#ifndef TOTEM_LUMIA_SCENE
#define TOTEM_LUMIA_SCENE
#include <totem-lumen:lumia_optics.glsl>
layout(std140) uniform LumiaSolarDisc {
    mat4 LumiaOrbit;
};
bool lumiaSoftLighting() { return LumiaOrbit[3].z > .5; }
float lumiaAngularRadius() { return LumiaOrbit[3].w; }
layout(std140) uniform LumiaMovingActors {
    mat4 LumiaCenters; // Camera-window space, RGB24 tint in w.
    mat4 LumiaInvRadii; // Inverse AABB half-extents in xyz, exclusive end quad in w.
    vec4 LumiaActorCount; // Actor count in x, static scene top in y.
    vec3 LumiaActorPadding;
};
#ifdef LUMIA_NO_ACTORS
#define LUMIA_ACTOR_COUNT 0.0
#else
#define LUMIA_ACTOR_COUNT LumiaActorCount.x
#endif
uniform sampler2D LumiaActorQuads;
uniform sampler2D LumiaVoxels;
uniform sampler2D LumiaLights;
#if defined(LUMIA_PROBE_READ) && !defined(LUMIA_PROBE_WRITE)
uniform sampler2D LumiaProbes;
#endif

// The CPU publishes a tile entry only once that immutable section is resident.
int lumiaTile(ivec3 section) {
    if (any(lessThan(section, ivec3(0))) || any(greaterThanEqual(section, ivec3(6)))) return -1;
    int slot = (section.y * 6 + section.z) * 6 + section.x;
    return int(round(texelFetch(LumiaLights, ivec2(128 + slot, 0), 0).r * 255.0)) - 1;
}

ivec2 lumiaVoxelCoord(ivec3 p, int tile) {
    ivec3 local = p & ivec3(15);
    return ivec2((tile % 16) * 16 + local.x, (tile / 16) * 256 + local.y * 16 + local.z);
}

vec4 lumiaVoxel(ivec3 p, int tile) {
    if (tile < 0) return vec4(0);
    return texelFetch(LumiaVoxels, lumiaVoxelCoord(p, tile), 0);
}

int lumiaContainingActors(vec3 point, float padding) {
    int mask = 0;
    for (int i = 0; i < int(LUMIA_ACTOR_COUNT); ++i) {
        vec3 invR = LumiaInvRadii[i].xyz;
        if (all(lessThanEqual(abs(point - LumiaCenters[i].xyz) * invR, vec3(1.0) + padding * invR)))
            mask |= 1 << i;
    }
    return mask;
}

// Length inside a pane arm, clipped to the portion of this DDA step inside the voxel.
float lumiaSlabLength(vec2 start, vec2 dir, vec2 lo, vec2 hi, float extent) {
    vec2 inv = 1.0 / mix(vec2(1e-8), dir, greaterThan(abs(dir), vec2(1e-8)));
    vec2 a = (lo - start) * inv;
    vec2 b = (hi - start) * inv;
    vec2 enter = min(a, b), leave = max(a, b);
    return max(0.0, min(extent, min(leave.x, leave.y)) - max(0.0, max(enter.x, enter.y)));
}

vec3 lumiaGlassFilter(vec4 voxel, int tag, vec3 localStart, vec3 ray, float extent) {
    bool shaped = tag >= 80 && tag <= 96;
    int material = shaped ? 17 + tag - 80 : tag - 129;
    float thickness = extent;
    if (shaped) {
        int arms = int(round(voxel.r * 255.0));
        const float a = 7.0 / 16.0, b = 9.0 / 16.0;
        float west = (arms & 1) != 0 ? 0.0 : a;
        float east = (arms & 2) != 0 ? 1.0 : b;
        float north = (arms & 4) != 0 ? 0.0 : a;
        float south = (arms & 8) != 0 ? 1.0 : b;
        thickness = lumiaSlabLength(localStart.xz, ray.xz, vec2(west,a), vec2(east,b), extent);
        if (north < a) thickness += lumiaSlabLength(localStart.xz, ray.xz, vec2(a,north), vec2(b,a), extent);
        if (south > b) thickness += lumiaSlabLength(localStart.xz, ray.xz, vec2(a,b), vec2(b,south), extent);
    } else if (material >= 17) {
        // Server-defined emitting panes retain full RGB in the payload.
        thickness *= 0.125;
    }
    vec4 optical = texelFetch(LumiaLights, ivec2(344 + 2 * material, 0), 0);
    return pow(clamp(optical.rgb * (1.0 - optical.a), vec3(0.001), vec3(1)), vec3(thickness));
}

// Intersect model-space bounds (sixteenths) with the current cell interval.
bool lumiaBoxHit(vec3 lo, vec3 hi, vec3 start, vec3 direction, vec3 invDir,
        float entered, inout vec3 face, inout float hit) {
    lo *= 1.0 / 16.0;
    hi *= 1.0 / 16.0;
    bvec3 parallel = equal(direction, vec3(0));
    if (any(bvec3(parallel.x && (start.x < lo.x || start.x > hi.x),
                  parallel.y && (start.y < lo.y || start.y > hi.y),
                  parallel.z && (start.z < lo.z || start.z > hi.z)))) return false;
    vec3 a = (lo - start) * invDir, b = (hi - start) * invDir;
    vec3 near = mix(min(a, b), vec3(-1e30), parallel);
    vec3 far = mix(max(a, b), vec3(1e30), parallel);
    float entry = max(near.x, max(near.y, near.z));
    float clipped = max(entered, entry);
    if (clipped >= hit || min(far.x, min(far.y, far.z)) <= clipped) return false;
    hit = clipped;
    // A ray starting inside is immediately occluded, like an opaque cell.
    if (entry < 0.0) face = -direction;
    else if (entry == near.x) face = vec3(-sign(direction.x), 0, 0);
    else if (entry == near.y) face = vec3(0, -sign(direction.y), 0);
    else face = vec3(0, 0, -sign(direction.z));
    return true;
}

// IDs 221..226 are 3/16 panels on N/E/S/W/bottom/top. Gates use the
// vanilla model boxes in their south-facing pose, rotated into the voxel.
void lumiaMovingBox(int shape, int part, out vec3 lo, out vec3 hi) {
    lo = vec3(0);
    hi = vec3(16);
    if (shape >= 243) {
        // ChestModel.bottom is 14x10x14; each double half reaches the shared face.
        lo = vec3(1, 0, 1);
        hi = vec3(15, 10, 15);
        if (shape == 244) lo.z = 0;
        else if (shape == 245) hi.x = 16;
        else if (shape == 246) hi.z = 16;
        else if (shape == 247) lo.x = 0;
        return;
    }
    if (shape <= 226) {
        if (shape == 221) hi.z = 3;
        else if (shape == 222) lo.x = 13;
        else if (shape == 223) lo.z = 13;
        else if (shape == 224) hi.x = 3;
        else if (shape == 225) hi.y = 3;
        else lo.y = 13;
        return;
    }
    int gate = shape - 227;
    bool open = (gate & 4) != 0;
    float yOffset = (gate & 8) != 0 ? -3.0 : 0.0;
    if (part < 2) {
        float x = part == 0 ? 0.0 : 14.0;
        lo = vec3(x, 5, 7);
        hi = vec3(x + 2, 16, 9);
    } else if (open) {
        float x = (part & 1) == 0 ? 0.0 : 14.0;
        if (part < 4) {
            lo = vec3(x, 6, 13);
            hi = vec3(x + 2, 15, 15);
        } else {
            float y = part < 6 ? 6.0 : 12.0;
            lo = vec3(x, y, 9);
            hi = vec3(x + 2, y + 3, 13);
        }
    } else if (part == 2) {
        lo = vec3(6, 6, 7);
        hi = vec3(10, 15, 9);
    } else {
        // The continuous rails overlap the centre stile.
        float y = part == 3 ? 6.0 : 12.0;
        lo = vec3(2, y, 7);
        hi = vec3(14, y + 3, 9);
    }
    lo.y += yOffset;
    hi.y += yOffset;
    int facing = gate & 3;
    vec2 a = lo.xz, b = hi.xz;
    if (facing == 0) { lo.xz = 16.0 - b; hi.xz = 16.0 - a; }
    if (facing == 1) { lo.xz = vec2(a.y, 16.0 - b.x); hi.xz = vec2(b.y, 16.0 - a.x); }
    if (facing == 3) { lo.xz = vec2(16.0 - b.y, a.x); hi.xz = vec2(16.0 - a.y, b.x); }
}

// Panel masks are baked in world-axis order. Each occupied texel is a 1/16
// square column through the panel, so oblique rays can hit the side of a cutout.
vec2 lumiaPanelAxes(int shape, vec3 p) {
    if (shape == 221 || shape == 223) return p.xy;
    if (shape == 222 || shape == 224) return p.zy;
    return p.xz;
}

bool lumiaPanelHit(int shape, int maskId, vec3 start, vec3 direction, vec3 invDir,
        float entered, float end, inout vec3 face, out float hit) {
    vec3 lo, hi, normal = -direction;
    lumiaMovingBox(shape, 0, lo, hi);
    hit = end;
    if (!lumiaBoxHit(lo, hi, start, direction, invDir, entered, normal, hit)) return false;
    int axis = shape >= 225 ? 1 : (shape == 221 || shape == 223 ? 2 : 0);
    if (direction[axis] != 0.0) {
        float back = direction[axis] > 0.0 ? hi[axis] : lo[axis];
        end = min(end, (back / 16.0 - start[axis]) * invDir[axis]);
    }

    vec2 origin = 16.0 * lumiaPanelAxes(shape, start);
    vec2 velocity = 16.0 * lumiaPanelAxes(shape, direction);
    vec2 position = origin + hit * velocity;
    ivec2 stride = ivec2(sign(velocity));
    ivec2 pixel = clamp(ivec2(mix(floor(position), ceil(position) - 1.0,
            lessThan(velocity, vec2(0)))), ivec2(0), ivec2(15));
    vec2 inverse = lumiaPanelAxes(shape, invDir) / 16.0;
    ivec2 firstEdge = pixel + max(stride, ivec2(0));
    vec2 next = mix((vec2(firstEdge) - origin) * inverse, vec2(1e30), equal(stride, ivec2(0)));
    // At most 15 interior crossings on either axis, plus the entry square.
    for (int i = 0; i < 31; ++i) {
        float edge = min(next.x, next.y);
        if (min(edge, end) > hit) {
            ivec2 address = ivec2((maskId & 127) * 8 + (pixel.y >> 1), 97 + (maskId >> 7));
            ivec4 rows = ivec4(round(texelFetch(LumiaLights, address, 0) * 255.0));
            ivec2 bytes = (pixel.y & 1) == 0 ? rows.rg : rows.ba;
            if (((bytes.x | (bytes.y << 8)) & (1 << pixel.x)) != 0) {
                face = normal;
                return true;
            }
        }
        if (edge >= end) break;
        ivec2 crossed = ivec2(lessThanEqual(next, vec2(edge)));
        pixel += crossed * stride;
        if (any(lessThan(pixel, ivec2(0))) || any(greaterThan(pixel, ivec2(15)))) break;
        hit = max(hit, edge);
        next += vec2(crossed) * abs(inverse);
        vec2 n = -vec2(crossed * stride);
        normal = normalize(axis == 2 ? vec3(n, 0) : axis == 0 ? vec3(0, n.y, n.x) : vec3(n.x, 0, n.y));
    }
    return false;
}

bool lumiaMovingShapeHit(int shape, vec3 start, vec3 direction, vec3 invDir,
        float entered, float end, bool anyHit, inout vec3 face, out float hit) {
    hit = end;
    int count = shape <= 226 || shape >= 243 ? 1 : (((shape - 227) & 4) == 0 ? 5 : 8);
    for (int part = 0; part < count; ++part) {
        vec3 lo, hi;
        lumiaMovingBox(shape, part, lo, hi);
        if (lumiaBoxHit(lo, hi, start, direction, invDir, entered, face, hit) && anyHit) return true;
    }
    return hit < end;
}

// Simple shapes retain the original trace signature and DDA in the compiled shader.
#ifdef LUMIA_SIMPLE_BLOCK_SHAPES
#define LUMIA_TRACE_MODE(mode)
#else
#define LUMIA_TRACE_MODE(mode) mode,
// Vanilla multipart wall model in sixteenths. Consume one N/E/S/W digit per arm.
bool lumiaWallBox(int part, bool post, inout int sides, out vec3 lo, out vec3 hi) {
    if (part == 0) {
        lo = vec3(4, 0, 4);
        hi = vec3(12, 16, 12);
        return post;
    }
    int side = sides % 3;
    sides /= 3;
    if (side == 0) return false;
    lo = vec3(5, 0, 5);
    hi = vec3(11, side == 1 ? 14 : 16, 11);
    if (part == 1) { lo.z = 0; hi.z = 8; }
    else if (part == 2) { lo.x = 8; hi.x = 16; }
    else if (part == 3) { lo.z = 8; hi.z = 16; }
    else { lo.x = 0; hi.x = 8; }
    return true;
}

// All boxes use vanilla model coordinates (sixteenths). A fence needs at most
// five boxes: the post and two rails on each horizontal axis. Opposite rails
// can meet inside the solid post. Stairs need at most three half/quarter boxes.
bool lumiaShapeHit(int shape, vec3 start, vec3 direction, vec3 invDir,
        float entered, float end, inout vec3 face, out float hit) {
    hit = end;
    int mask = shape - 1;
    int stair = shape - 17;
    int variant = stair >> 3;
    bool fence = shape >= 1 && shape <= 16;
    bool stairs = shape >= 17 && shape <= 56;
    bool wall = shape >= 59 && shape <= 220;
    if (!fence && !stairs && !wall && shape != 57 && shape != 58) return false;
    int sides = shape - (shape >= 140 ? 140 : 59);

    const vec2 facings[4] = vec2[4](vec2(0,-1), vec2(1,0), vec2(0,1), vec2(-1,0));
    int count = fence || wall ? 5 : (stairs ? (variant == 1 || variant == 2 ? 3 : 2) : 1);
    for (int part = 0; part < count; ++part) {
        vec3 lo = vec3(0), hi = vec3(16);
        if (wall) {
            if (!lumiaWallBox(part, shape >= 140, sides, lo, hi)) continue;
        } else if (fence) {
            if (part == 0) {
                lo.xz = vec2(6);
                hi.xz = vec2(10);
            } else {
                bool alongX = part <= 2;
                if ((mask & (alongX ? 10 : 5)) == 0) continue;
                lo = vec3(7, (part & 1) == 1 ? 6 : 12, 7);
                hi = vec3(9, lo.y + 3, 9);
                if (alongX) {
                    lo.x = (mask & 8) != 0 ? 0 : 8;
                    hi.x = (mask & 2) != 0 ? 16 : 8;
                } else {
                    lo.z = (mask & 1) != 0 ? 0 : 8;
                    hi.z = (mask & 4) != 0 ? 16 : 8;
                }
            }
        } else {
            bool top = stairs ? (stair & 4) != 0 : shape == 58;
            if (top == (part == 0)) lo.y = 8;
            else hi.y = 8;
            if (part > 0) {
                vec2 forward = facings[stair & 3];
                vec2 left = vec2(forward.y, -forward.x);
                vec2 side = (variant == 1 || variant == 3) ? left : -left;
                // Inner corners add a second half, outer corners keep one quarter.
                vec2 halfSpace = part == 2 ? side : forward;
                if (variant >= 3) halfSpace += side;
                lo.xz += 8.0 * max(halfSpace, vec2(0));
                hi.xz += 8.0 * min(halfSpace, vec2(0));
            }
        }

        lumiaBoxHit(lo, hi, start, direction, invDir, entered, face, hit);
    }
    return hit < end;
}

// Occlusion rays already have a DDA interval inside the cell. Intersect only
// the internal planes, and return as soon as any solid part overlaps that interval.
vec2 lumiaShapeSpan(float start, float inv, float lo, float hi) {
    if (inv == 0.0) return (start >= lo && start <= hi) ? vec2(-1e30, 1e30) : vec2(1e30, -1e30);
    vec2 t = (vec2(lo, hi) - start) * inv;
    return inv > 0.0 ? t : t.yx;
}

vec2 lumiaOverlap(vec2 a, vec2 b) {
    return vec2(max(a.x, b.x), min(a.y, b.y));
}

bool lumiaOverlaps(vec2 a, vec2 b) {
    return max(a.x, b.x) < min(a.y, b.y);
}

bool lumiaOccludesShape(int shape, vec3 start, vec3 inv, vec2 span) {
    if (shape >= 17 && shape <= 58) {
        int stair = shape - 17;
        bool top = shape >= 57 ? shape == 58 : (stair & 4) != 0;
        if (lumiaOverlaps(span, lumiaShapeSpan(start.y, inv.y, top ? .5 : 0.0, top ? 1.0 : .5))) return true;
        if (shape >= 57) return false;

        // The base occupies its entire half, so the remaining sweep can
        // test the horizontal footprint of the step independently of height.
        int facing = stair & 3, variant = stair >> 3;
        bool alongX = (facing & 1) != 0;
        bool positive = facing == 1 || facing == 2;
        vec2 forward = lumiaShapeSpan(alongX ? start.x : start.z, alongX ? inv.x : inv.z,
                positive ? .5 : 0.0, positive ? 1.0 : .5);
        bool frontHit = lumiaOverlaps(span, forward);
        if (variant == 0) return frontHit;
        bool inner = variant <= 2;
        if (frontHit == inner) return inner;
        bool leftPositive = facing >= 2;
        bool sidePositive = (variant == 1 || variant == 3) == leftPositive;
        vec2 side = lumiaShapeSpan(alongX ? start.z : start.x, alongX ? inv.z : inv.x,
                sidePositive ? .5 : 0.0, sidePositive ? 1.0 : .5);
        return lumiaOverlaps(inner ? span : lumiaOverlap(span, forward), side);
    }

    if (shape >= 59 && shape <= 220) {
        bool post = shape >= 140;
        int sides = shape - (post ? 140 : 59);
        for (int part = 0; part < 5; ++part) {
            vec3 lo, hi;
            if (!lumiaWallBox(part, post, sides, lo, hi)) continue;
            lo *= 1.0 / 16.0;
            hi *= 1.0 / 16.0;
            vec2 footprint = lumiaOverlap(lumiaShapeSpan(start.x, inv.x, lo.x, hi.x),
                    lumiaShapeSpan(start.z, inv.z, lo.z, hi.z));
            if (lumiaOverlaps(lumiaOverlap(span, footprint), lumiaShapeSpan(start.y, inv.y, lo.y, hi.y))) return true;
        }
        return false;
    }
    if (shape < 1 || shape > 16) return false;
    vec2 postX = lumiaShapeSpan(start.x, inv.x, .375, .625);
    vec2 postZ = lumiaShapeSpan(start.z, inv.z, .375, .625);
    if (lumiaOverlaps(span, lumiaOverlap(postX, postZ))) return true;
    int mask = shape - 1;
    if (mask == 0) return false;
    vec2 lowRail = lumiaOverlap(span, lumiaShapeSpan(start.y, inv.y, .375, .5625));
    vec2 highRail = lumiaOverlap(span, lumiaShapeSpan(start.y, inv.y, .75, .9375));
    if (lowRail.x >= lowRail.y && highRail.x >= highRail.y) return false;
    if ((mask & 10) != 0) {
        vec2 shaft = lumiaShapeSpan(start.z, inv.z, .4375, .5625);
        if ((mask & 10) != 10) shaft = lumiaOverlap(shaft, lumiaShapeSpan(start.x, inv.x,
                (mask & 8) != 0 ? 0.0 : .5, (mask & 2) != 0 ? 1.0 : .5));
        if (lumiaOverlaps(lowRail, shaft) || lumiaOverlaps(highRail, shaft)) return true;
    }
    if ((mask & 5) != 0) {
        vec2 shaft = lumiaShapeSpan(start.x, inv.x, .4375, .5625);
        if ((mask & 5) != 5) shaft = lumiaOverlap(shaft, lumiaShapeSpan(start.z, inv.z,
                (mask & 1) != 0 ? 0.0 : .5, (mask & 4) != 0 ? 1.0 : .5));
        if (lumiaOverlaps(lowRail, shaft) || lumiaOverlaps(highRail, shaft)) return true;
    }
    return false;
}
#endif

// Slab intersection rejects whole posed models before fetching their faces.
bool lumiaActorBounds(int actor, vec3 origin, vec3 ray, float limit, vec3 padding) {
    vec3 p = origin - LumiaCenters[actor].xyz;
    vec3 radius = 1.0 / LumiaInvRadii[actor].xyz + padding;
    bvec3 parallel = equal(ray, vec3(0));
    if (any(bvec3(parallel.x && abs(p.x) > radius.x, parallel.y && abs(p.y) > radius.y,
                  parallel.z && abs(p.z) > radius.z))) return false;
    vec3 safeRay = mix(ray, vec3(1), parallel);
    vec3 a = (-radius - p) / safeRay, b = (radius - p) / safeRay;
    vec3 near = mix(min(a, b), vec3(-1e30), parallel);
    vec3 far = mix(max(a, b), vec3(1e30), parallel);
    return max(0.0, max(near.x, max(near.y, near.z))) <= min(limit, min(far.x, min(far.y, far.z)));
}

// Double-sided Möller–Trumbore. Orient the reflection normal toward the incident ray.
bool lumiaActorTriangle(vec3 origin, vec3 ray, vec3 a, vec3 b, vec3 c, inout float limit, inout vec3 normal) {
    vec3 ab = b - a, ac = c - a;
    vec3 p = cross(ray, ac);
    float det = dot(ab, p);
    if (abs(det) < 1e-9) return false;
    vec3 fromA = origin - a;
    float u = dot(fromA, p) / det;
    if (u < 0.0 || u > 1.0) return false;
    vec3 q = cross(fromA, ab);
    float v = dot(ray, q) / det;
    if (v < 0.0 || u + v > 1.0) return false;
    float distance = dot(ac, q) / det;
    if (distance <= .0001 || distance >= limit) return false;
    limit = distance;
    normal = sign(det) * cross(ab, ac);
    return true;
}

#ifdef LUMIA_NO_ACTORS
int lumiaTraceActors(vec3 origin, vec3 direction, inout float limit, int skipActors, bool anyHit, out vec3 nearestNormal) {
    nearestNormal = vec3(0);
    return -1;
}
#elif defined(LUMIA_DENSE_ACTORS)
bool lumiaTraceQuadRange(vec3 origin, vec3 direction, int first, int end, bool anyHit,
                         inout float limit, inout vec3 nearestNormal) {
    bool found = false;
    for (int quad = first; quad < end; ++quad) {
        ivec2 texel = ivec2(4 * (quad % 128), quad / 128);
        vec3 a = texelFetch(LumiaActorQuads, texel, 0).xyz;
        vec3 b = texelFetch(LumiaActorQuads, texel + ivec2(1,0), 0).xyz;
        vec3 c = texelFetch(LumiaActorQuads, texel + ivec2(2,0), 0).xyz;
        vec3 d = texelFetch(LumiaActorQuads, texel + ivec2(3,0), 0).xyz;
        bool hit = lumiaActorTriangle(origin, direction, a, b, c, limit, nearestNormal);
        if (lumiaActorTriangle(origin, direction, a, c, d, limit, nearestNormal) || hit) {
            if (anyHit) return true;
            found = true;
        }
    }
    return found;
}

vec4 lumiaActorNodeTexel(int index) {
    return texelFetch(LumiaActorQuads, ivec2(index % 512, index / 512), 0);
}

bool lumiaNextActorLeaf(vec3 origin, vec3 divisor, bvec3 parallel, float limit,
                        int stop, inout int node, out int leaf) {
    while (node < stop) {
        vec4 low = lumiaActorNodeTexel(node);
        vec4 high = lumiaActorNodeTexel(node + 1);
        vec3 a = (low.xyz - origin) / divisor, b = (high.xyz - origin) / divisor;
        vec3 entry = mix(min(a, b), vec3(-1e30), parallel);
        vec3 exitAt = mix(max(a, b), vec3(1e30), parallel);
        bool outside = (parallel.x && (origin.x < low.x || origin.x > high.x))
                    || (parallel.y && (origin.y < low.y || origin.y > high.y))
                    || (parallel.z && (origin.z < low.z || origin.z > high.z));
        if (outside || max(0.0, max(entry.x, max(entry.y, entry.z)))
                        > min(limit, min(exitAt.x, min(exitAt.y, exitAt.z)))) {
            node = int(low.w);
            continue;
        }
        node += 2;
        if (high.w >= 0.0) {
            leaf = int(high.w);
            return true;
        }
    }
    return false;
}

int lumiaTraceActors(vec3 origin, vec3 direction, inout float limit, int skipActors, bool anyHit, out vec3 nearestNormal) {
    int nearest = -1;
    nearestNormal = vec3(0);
    for (int i = 0; i < int(LUMIA_ACTOR_COUNT); ++i) {
        if ((skipActors & (1 << i)) != 0 || !lumiaActorBounds(i, origin, direction, limit, vec3(0))) continue;
        int first = i == 0 ? 0 : int(LumiaInvRadii[i - 1].w);
        int end = int(LumiaInvRadii[i].w);
        int node = 0, stop = 0;
        bvec3 parallel;
        vec3 divisor;
        if (end - first > LUMIA_DENSE_ACTORS) {
            // The outer actor AABB has already passed. Start at the root's first child.
            int root = int(lumiaActorNodeTexel(4 * first).w);
            node = root + 2;
            stop = int(lumiaActorNodeTexel(root).w);
            parallel = equal(direction, vec3(0));
            divisor = mix(direction, vec3(1), parallel);
        }
        do {
            int start = first, leafEnd = end;
            if (node < stop) {
                int leaf;
                if (!lumiaNextActorLeaf(origin, divisor, parallel, limit, stop, node, leaf)) break;
                start = first + leaf;
                leafEnd = min(start + 8, end);
            }
            if (lumiaTraceQuadRange(origin, direction, start, leafEnd, anyHit, limit, nearestNormal)) {
                if (anyHit) return i;
                nearest = i;
            }
        } while (node < stop);
    }
    return nearest;
}

#else
int lumiaTraceActors(vec3 origin, vec3 direction, inout float limit, int skipActors, bool anyHit, out vec3 nearestNormal) {
    int nearest = -1;
    nearestNormal = vec3(0);
    for (int i = 0; i < int(LUMIA_ACTOR_COUNT); ++i) {
        if ((skipActors & (1 << i)) != 0 || !lumiaActorBounds(i, origin, direction, limit, vec3(0))) continue;
        int first = i == 0 ? 0 : int(LumiaInvRadii[i - 1].w);
        int end = int(LumiaInvRadii[i].w);
        for (int quad = first; quad < end; ++quad) {
            ivec2 texel = ivec2(4 * (quad % 128), quad / 128);
            vec3 a = texelFetch(LumiaActorQuads, texel, 0).xyz;
            vec3 b = texelFetch(LumiaActorQuads, texel + ivec2(1,0), 0).xyz;
            vec3 c = texelFetch(LumiaActorQuads, texel + ivec2(2,0), 0).xyz;
            vec3 d = texelFetch(LumiaActorQuads, texel + ivec2(3,0), 0).xyz;
            bool hit = lumiaActorTriangle(origin, direction, a, b, c, limit, nearestNormal);
            if (lumiaActorTriangle(origin, direction, a, c, d, limit, nearestNormal) || hit) {
                if (anyHit) return i;
                nearest = i;
            }
        }
    }
    return nearest;
}

#endif

// Shorten the voxel trace to the nearest rendered face so intervening walls and glass still apply.
vec4 lumiaTrace(vec3 origin, vec3 direction, float limit, int skipActors, LUMIA_TRACE_MODE(bool occlusionOnly) out vec3 face, out int actorHit, out vec3 transmission, out float travel) {
    transmission = vec3(1);
    travel = limit;
    vec3 nearestNormal;
#ifndef LUMIA_SIMPLE_BLOCK_SHAPES
    int nearest = lumiaTraceActors(origin, direction, limit, skipActors, occlusionOnly, nearestNormal);
    if (occlusionOnly && nearest >= 0) return vec4(0, 0, 0, 1);
#else
    int nearest = lumiaTraceActors(origin, direction, limit, skipActors, false, nearestNormal);
#endif
    actorHit = -1;
    ivec3 cell = ivec3(floor(origin));
    ivec3 stride = ivec3(sign(direction));
#ifdef LUMIA_SIMPLE_BLOCK_SHAPES
    vec3 delta = 1.0 / max(abs(direction), vec3(0.00001));
    vec3 next = abs(vec3(cell) + step(vec3(0), direction) - origin) * delta;
#else
    vec3 delta = 1.0 / max(abs(direction), vec3(1e-30));
    vec3 next = abs(vec3(cell) + step(vec3(0), direction) - origin) * delta;
    next = mix(next, vec3(1e30), equal(direction, vec3(0)));
#endif
    face = -direction;
    bool crossed = false;
    float entered = 0.0;
    ivec3 section = cell >> 4;
    int tile = lumiaTile(section);
    for (int i = 0; i < 64;) {
        ivec3 nextSection = cell >> 4;
        if (any(notEqual(nextSection, section))) {
            section = nextSection;
            tile = lumiaTile(section);
        }
        vec4 v = lumiaVoxel(cell, tile);
        if (v.a == 0.0) break;
        if (v.a >= 0.75) {
            if (crossed) face = normalize(face);
            travel = entered;
            return v;
        }
        float t = min(next.x, min(next.y, next.z));
        int tag = int(round(v.a * 255.0));
        if (tag <= 64) {
            // Farmland and paths share a full footprint in both shape modes. The
            // cell interval clips all faces except the top, one texel below the rim.
            float top = float(cell.y) + 15.0 / 16.0;
            float hit = entered;
            float end = min(t, limit);
            if (direction.y < 0.0) {
                float topEntry = (top - origin.y) / direction.y;
                hit = max(entered, topEntry);
                if (hit == topEntry && hit < end) {
                    face = vec3(0, 1, 0);
                    crossed = false;
                }
            } else if (origin.y + entered * direction.y >= top) hit = end;
            if (hit < end) {
                if (crossed) face = normalize(face);
                travel = hit;
                return vec4(v.rgb, (192.0 + float(tag - 1)) / 255.0);
            }
        } else if (tag == 163) {
            vec4 descriptor = texelFetch(LumiaVoxels, lumiaVoxelCoord(cell, tile) + ivec2(256, 0), 0);
            int shape = int(round(descriptor.r * 255.0));
            vec3 start = origin - vec3(cell), inv = delta * vec3(stride);
            float end = min(t, limit), hit;
            if (shape >= 221 && shape <= 247) {
                // Simple DDA uses a bounded reciprocal for stepping. Box intersections
                // need the actual reciprocal for near-parallel rays in either variant.
                vec3 boxInv = 1.0 / mix(direction, vec3(1), equal(direction, vec3(0)));
#ifndef LUMIA_SIMPLE_BLOCK_SHAPES
                bool anyHit = occlusionOnly;
#else
                bool anyHit = false;
#endif
                ivec2 maskBytes = ivec2(round(descriptor.ba * 255.0));
                int maskId = maskBytes.x | (maskBytes.y << 8);
                bool blocked;
                if (shape <= 226 && maskId != 0)
                    blocked = lumiaPanelHit(shape, maskId, start, direction, boxInv, entered, end, face, hit);
                else
                    blocked = lumiaMovingShapeHit(shape, start, direction, boxInv, entered, end, anyHit, face, hit);
                if (blocked) {
                    travel = hit;
                    return vec4(v.rgb, (192.0 + round(descriptor.g * 255.0)) / 255.0);
                }
            }
#ifndef LUMIA_SIMPLE_BLOCK_SHAPES
            else if (occlusionOnly) {
                if (lumiaOccludesShape(shape, start, inv, vec2(entered, end))) return vec4(0, 0, 0, 1);
            } else if (lumiaShapeHit(shape, start, direction, inv, entered, end, face, hit)) {
                travel = hit;
                return vec4(v.rgb, (192.0 + round(descriptor.g * 255.0)) / 255.0);
            }
#endif
        } else if ((tag >= 80 && tag <= 96) || (tag >= 129 && tag <= 162)) {
            transmission *= lumiaGlassFilter(v, tag, origin + entered * direction - vec3(cell),
                    direction, max(0.0, min(t, limit) - entered));
        }
        // The atlas certifies each aligned cube stays transparent, including its
        // interior diagonals. Advance the original DDA inside it without another
        // dependent atlas fetch. Repeated additions preserve its edge/corner ties.
        int shift = tag >= 164 && tag <= 167 ? tag - 163 : 0;
        ivec3 cube = cell >> shift;
        do {
            if (t >= limit) {
                i = 64;
                break;
            }
            entered = t;
            vec3 axis = vec3(lessThanEqual(next, vec3(t + 0.00001)));
            // Keep the last crossing only. Its normal is consumed on a hit or miss.
            face = -axis * vec3(stride);
            crossed = true;
            cell += ivec3(axis) * stride;
            next += axis * delta;
            ++i;
            if (i >= 64 || shift == 0 || any(notEqual(cell >> shift, cube))) break;
            t = min(next.x, min(next.y, next.z));
        } while (true);
    }
    if (nearest >= 0) {
        actorHit = nearest;
        travel = limit;
        face = normalize(nearestNormal);
        return vec4(0, 0, 0, 1);
    }
    if (crossed) face = normalize(face);
    return vec4(0);
}

vec4 lumiaTrace(vec3 origin, vec3 direction, float limit, int skipActors, out vec3 face, out int actorHit, out vec3 transmission) {
    float travel;
    return lumiaTrace(origin, direction, limit, skipActors, LUMIA_TRACE_MODE(false) face, actorHit, transmission, travel);
}

vec3 lumiaSkyRay(vec3 direction) {
    return LumiaSky.rgb * mix(.30, 1.0, smoothstep(-.15, .75, direction.y));
}

bool lumiaStaticClearSkyCone(vec3 origin) {
    // Outside the atlas the DDA stops in the starting cell.
    if (any(lessThan(origin, vec3(0))) || any(greaterThanEqual(origin, vec3(96)))) return true;
    ivec2 column = ivec2(origin.xz) + ivec2(0, 1);
    float threshold = round(texelFetch(LumiaLights, column, 0).r * 255.0);
    // Keep clear of DDA tie tolerances at a grazing voxel edge.
    return origin.y >= threshold + .001;
}

vec3 lumiaReflectedScene(vec3 origin, vec3 ray, int skipActors) {
    const float reach = 32.0;
    // Above the tallest occupied cell the entire segment is static sky.
    bool aboveScene = origin.y + reach * min(ray.y, 0.0) > LumiaActorCount.y + .001;
    // Over 32 blocks even a descending segment fits inside the upward cone
    // from a lower apex. Never treat an apex below the atlas as certified.
    float drop = reach * max(.5 * max(abs(ray.x), abs(ray.z)) - ray.y, 0.0);
    vec3 apex = origin - vec3(0, drop, 0);
    vec3 hitNormal;
    int actorHit;
    vec3 transmission;
    vec4 hit;
    if (aboveScene || (apex.y >= 0.0 && lumiaStaticClearSkyCone(apex))) {
        if (LUMIA_ACTOR_COUNT == 0.0 || skipActors == -1) return lumiaSkyRay(ray);
        // Static sky guarantees unit transmission. Only posed geometry can hit.
        float actorLimit = reach;
        actorHit = lumiaTraceActors(origin, ray, actorLimit, skipActors, false, hitNormal);
        if (actorHit < 0) return lumiaSkyRay(ray);
        hitNormal = normalize(hitNormal);
        hit = vec4(0, 0, 0, 1);
        transmission = vec3(1);
    } else {
        hit = lumiaTrace(origin, ray, reach, skipActors, hitNormal, actorHit, transmission);
    }
    vec3 reflected = lumiaSkyRay(ray);
    if (hit.a >= .75) {
        vec3 tint;
        if (actorHit >= 0) {
            uint rgb = uint(LumiaCenters[actorHit].w);
            tint = vec3((rgb >> 16u) & 255u, (rgb >> 8u) & 255u, rgb & 255u) / 255.0;
        } else {
            int material = int(round(hit.a * 255.0)) - 192;
            tint = texelFetch(LumiaLights, ivec2(64 + clamp(material, 0, 63), 0), 0).rgb;
        }
        reflected = tint * (.14 + LumiaSky.rgb * .35 + LumiaSky.a * max(dot(hitNormal, LumiaDirections[0].xyz), 0.0)) + hit.rgb;
    }
    return reflected * transmission;
}

// A column threshold covers every upward ray with at least this rise/run.
bool lumiaInSkyCone(vec3 ray) {
    return ray.y > 0.0 && ray.y >= .5 * max(abs(ray.x), abs(ray.z));
}

bool lumiaClearSkyCone(vec3 origin, int skipActors) {
    // Outside the atlas the DDA stops in the starting cell, but actors still apply.
    if (any(lessThan(origin, vec3(0))) || any(greaterThanEqual(origin, vec3(96))))
        return LUMIA_ACTOR_COUNT == 0.0 || skipActors == -1;
    if (!lumiaStaticClearSkyCone(origin)) return false;
    if (skipActors == -1) return true;
    for (int i = 0; i < int(LUMIA_ACTOR_COUNT); ++i) {
        if ((skipActors & (1 << i)) != 0) continue;
        vec3 radius = 1.0 / LumiaInvRadii[i].xyz;
        vec3 offset = LumiaCenters[i].xyz - origin;
        vec2 gap = max(abs(offset.xz) - radius.xz, vec2(0));
        float rise = offset.y + radius.y;
        if (rise + .01 >= .5 * max(gap.x, gap.y)) return false;
    }
    return true;
}

vec3 lumiaTraceLight(vec3 origin, vec3 direction, int skipActors) {
    vec3 face, transmission;
    int actorHit;
#ifdef LUMIA_SIMPLE_BLOCK_SHAPES
    float blocker = lumiaTrace(origin, direction, 32.0, skipActors, face, actorHit, transmission).a;
#else
    float travel;
    float blocker = lumiaTrace(origin, direction, 32.0, skipActors, true, face, actorHit, transmission, travel).a;
#endif
    return blocker >= .75 ? vec3(0.0) : transmission;
}

vec3 lumiaVisibleLight(vec3 origin, vec3 ray, int skipActors) {
    if (lumiaInSkyCone(ray) && lumiaClearSkyCone(origin, skipActors)) return vec3(1);
    return lumiaTraceLight(origin, ray, skipActors);
}

float lumiaFloorShade(vec3 directSun, vec3 normal, vec3 sun) {
    float exposed = max(dot(normal, sun), 0.0) * LumiaSky.a;
    if (exposed <= .001) return 1.0;
    return 1.0 - smoothstep(.4, .98, dot(directSun, vec3(.2126,.7152,.0722)) / exposed);
}

// Some daylight arrives from the whole sky hemisphere instead of the solar disc.
// Use the same beam strength for direct illumination and its reflected bounces.
vec3 lumiaSunIrradiance() {
    return (lumiaSoftLighting() ? .86 : 1.0) * vec3(1.0, .93, .80);
}

// Return the material and transport along one short, unobstructed segment.
vec3 lumiaBounceSegment(vec3 origin, vec3 ray, int skipActors, out vec3 source, out vec3 face) {
    vec3 transmission;
    int actor;
    float travel;
    vec4 hit = lumiaTrace(origin, ray, 8.0, skipActors, LUMIA_TRACE_MODE(false) face, actor, transmission, travel);
    if (hit.a < .75 || actor >= 0 || travel <= .04) return vec3(0);
    source = origin + travel * ray + .003 * face;
    int material = clamp(int(round(hit.a * 255.0)) - 192, 0, 63);
    vec3 albedo = texelFetch(LumiaLights, ivec2(64 + material, 0), 0).rgb;
    float range = smoothstep(.04, .65, travel) * (1.0 - smoothstep(2.0, 8.0, travel));
    return range * albedo * transmission;
}

vec3 lumiaSunlitDonor(vec3 origin, vec3 n, vec3 ray, vec3 sun, int skipActors) {
    float cosine = dot(n, ray);
    if (cosine <= 0.0) return vec3(0);
    vec3 donor, face;
    vec3 transport = lumiaBounceSegment(origin, ray, skipActors, donor, face);
    if (!any(greaterThan(transport, vec3(0)))) return vec3(0);
    float incidence = dot(face, sun);
    if (incidence <= 0.0) return vec3(0);
    return transport * cosine * incidence * LumiaSky.a * lumiaSunIrradiance()
            * lumiaVisibleLight(donor, sun, skipActors);
}

vec3 lumiaGroundBounce(vec3 origin, vec3 n, vec3 sun, int skipActors, vec2 sampleSide) {
    if (n.y > .7 || LumiaSky.a <= 0.0 || sun.y <= 0.0) return vec3(0);
    vec3 ray = normalize(vec3(n.x + .55 * sampleSide.x, -.70, n.z + .55 * sampleSide.y));
    return .52 * lumiaSunlitDonor(origin, n, ray, sun, skipActors);
}

vec3 lumiaFloorBounce(vec3 origin, vec3 n, vec3 sun, int skipActors, vec3 directSun) {
    if (n.y <= .7 || LumiaSky.a <= 0.0 || sun.y <= 0.0) return vec3(0);
    float shade = lumiaFloorShade(directSun, n, sun);
    if (shade <= 0.0) return vec3(0);
    // Start at the actual receiver, so the ambient grid cannot shift our ray
    // over a canopy edge. At low sun angles look toward a sun-facing wall.
    float towardWall = smoothstep(.12, .65, abs(sun.x));
    vec3 ray = normalize(vec3(-sign(sun.x) * towardWall, 1.0 - .55 * towardWall, 0));
    vec3 source, face;
    vec3 transport = lumiaBounceSegment(origin, ray, skipActors, source, face);
    if (!any(greaterThan(transport, vec3(0)))) return vec3(0);
    vec3 incoming = vec3(0);
    float incidence = dot(face, sun);
    if (incidence > 0.0)
        incoming = incidence * LumiaSky.a * lumiaSunIrradiance() * lumiaVisibleLight(source, sun, skipActors);
    if (!any(greaterThan(incoming, vec3(.001)))) {
        // Four equal azimuth sectors collect light from exposed ground on any
        // side of the underside. The first hit and both visibility legs matter.
        const vec3 rays[4] = vec3[4](vec3(.8,-.6,0), vec3(-.8,-.6,0),
                                      vec3(0,-.6,.8), vec3(0,-.6,-.8));
        for (int i = 0; i < 4; i++)
            incoming += .25 * .72 * lumiaSunlitDonor(source, face, rays[i], sun, skipActors);
    }
    return .72 * shade * max(dot(n, ray), 0.0) * transport * incoming;
}

vec3 lumiaAmbientSky(vec3 access, vec3 normal) {
    vec3 sky = LumiaSky.rgb * (.07 + .35 * access);
    if (lumiaSoftLighting()) sky += LumiaSky.a * vec3(.12, .13, .14) * access;
    return sky * (.72 + .28 * normal.y);
}

#ifndef LUMIA_LOW_DAYLIGHT
vec3 lumiaOpenSun(vec3 normal, vec3 sun) {
    if (LumiaSky.a <= 0.0 || dot(normal, sun) <= -lumiaAngularRadius()) return vec3(0);
    float light = 0.0;
    for (int i = 0; i < 3; ++i) {
        vec3 ray = LumiaOrbit[i].xyz;
        if (ray.y > 0.0) light += max(dot(normal, ray), 0.0);
    }
    return vec3(light * (LumiaSky.a / 3.0));
}

int lumiaActorSunMask(vec3 origin, vec3 n, int skipActors) {
    if (LumiaSky.a <= 0.0 || LUMIA_ACTOR_COUNT == 0.0) return 0;
    int mask = 0;
    for (int i = 0; i < 3; ++i) {
        // Keep the finite solar disc narrow on a detailed mesh so limbs have a single penumbra.
        vec3 ray = normalize(mix(LumiaDirections[0].xyz, LumiaOrbit[i].xyz, .08));
        float reach = 32.0;
        vec3 face;
        if (ray.y > 0.0 && dot(n, ray) > 0.0 && lumiaTraceActors(origin, ray, reach, skipActors, true, face) >= 0)
            mask |= 1 << i;
    }
    return mask;
}

vec3 lumiaSunlight(vec3 origin, vec3 normal, vec3 sun, int blockedRays) {
    // The sun follows the XY plane. Z and its perpendicular in the orbit plane span its disc.
    if (LumiaSky.a <= 0.0 || dot(normal, sun) <= -lumiaAngularRadius() || blockedRays == 7) return vec3(0.0);
    bool clearCone = lumiaClearSkyCone(origin, -1);
    vec3 light = vec3(0.0);
    for (int i = 0; i < 3; ++i) {
        vec3 ray = LumiaOrbit[i].xyz;
        float cosine = max(dot(normal, ray), 0.0);
        if (cosine > 0.0 && ray.y > 0.0 && (blockedRays & (1 << i)) == 0) {
            vec3 visible = clearCone && lumiaInSkyCone(ray) ? vec3(1) : lumiaTraceLight(origin, ray, -1);
            light += cosine * visible;
        }
    }
    return light * (LumiaSky.a / 3.0);
}

const vec3 skyRays[5] = vec3[5](vec3(0,1,0), vec3(.739104,.6,.306147), vec3(-.739104,.6,-.306147),
            vec3(-.306147,.6,.739104), vec3(.306147,.6,-.739104));

// Only the indirect donor is interpolated with an actor present. Enclose four
// projected probe starts plus the eight-block leg to a potentially sunlit donor.
bool lumiaDynamicGroundBounce(vec3 origin, vec3 n, vec3 sun, int skipActors) {
    if (n.y > .7 || LumiaSky.a <= 0.0 || sun.y <= 0.0) return false;
    vec3 an = abs(n);
    vec3 margin = vec3(12.006);
    if (an.y >= max(an.x, an.z)) margin.y += 4.0;
    else if (an.x >= an.z) margin.x += 4.0;
    else margin.z += 4.0;
    for (int actor = 0; actor < int(LUMIA_ACTOR_COUNT); ++actor) {
        if ((skipActors & (1 << actor)) == 0 && lumiaActorBounds(actor, origin, sun, 32.0, margin)) return true;
    }
    return false;
}

vec3 lumiaOpenSky(vec3 normal) {
    float total = 0.0;
    for (int i = 0; i < 5; ++i) total += max(dot(normal, skyRays[i]), 0.0);
    return vec3(total / max(total, .0001));
}

vec3 lumiaSkyAccess(vec3 origin, vec3 normal, int skipActors) {
    // Sample both the zenith and side openings. Normalize the cosine weights so an
    // unobstructed surface keeps the existing sky intensity at its orientation.

    bool clearCone = lumiaClearSkyCone(origin, skipActors);
    vec3 access = vec3(0.0);
    float total = 0.0;
    for (int i = 0; i < 5; ++i) {
        float weight = max(dot(normal, skyRays[i]), 0.0);
        if (weight > 0.0) {
            vec3 visible = clearCone ? vec3(1) : lumiaTraceLight(origin, skyRays[i], skipActors);
            access += weight * visible;
            total += weight;
        }
    }
    return access / max(total, .0001);
}

vec3 lumiaDaylightProbe(vec3 probe, vec3 n, vec3 sun, int skipActors, bool direct, vec2 sampleSide) {
    // Direct probes contain static visibility. Resolve moving silhouettes at the receiver.
    return direct ? lumiaSunlight(probe, n, sun, 0)
                  : lumiaAmbientSky(lumiaSkyAccess(probe, n, -1), n)
                    + lumiaGroundBounce(probe, n, sun, skipActors, sampleSide);
}

const vec3 lumiaProbeBias = vec3(.0007, .0009, .0011);

#if defined(LUMIA_PROBE_READ) && !defined(LUMIA_PROBE_WRITE)
bool lumiaMeshPlane = false;
bool lumiaWaterReceiver = false;
int lumiaWaterLayer = -1;
// Signed key magnitude packs the axis (Y=0, X=128, Z=256) and plane coordinate + 1.
int lumiaProbePlane(vec3 origin, vec3 n, vec3 axis, vec3 u, vec3 v, int skipActors) {
    float component = dot(n, axis);
    bool exact = abs(component) == 1.0 && all(equal(n, component * axis));
    // Water probes use the exact same normal and biased height as the live rays.
    bool relaxed = lumiaMeshPlane && !lumiaWaterReceiver;
    if (skipActors != 0 || (!exact && (!relaxed || abs(component) < .99999))) return -1;
    if (lumiaWaterReceiver && axis.y == 1.0 && !lumiaMeshPlane) return -1;
    float axisOffset = axis.x * 128.0 + axis.z * 256.0;
    float coord = dot(origin, axis);
    float key = sign(component) * (axisOffset + (coord - .03 * component + 1.0));
    for (int j = 0; j < 4; ++j) {
        float plane = LumiaDirections[1][j];
        if (plane == 0.0 || abs(plane - key) > (relaxed ? .0005 : .0001)) continue;
        // Solid receiver descriptors lie on the sixteenth-block lattice. A new
        // off-lattice water descriptor cannot certify another material's receiver.
        if (!lumiaWaterReceiver && fract(plane * 16.0) != 0.0) continue;
        float probeCoord = abs(plane) - axisOffset - 1.0 + .03 * component;
        if (!relaxed && coord + dot(lumiaProbeBias, axis) != probeCoord + dot(lumiaProbeBias, axis)) continue;
        vec2 base = vec2(LumiaDirections[2][j], LumiaDirections[3][j]);
        vec2 local = vec2(dot(origin, u), dot(origin, v)) - base;
        if (all(greaterThanEqual(local, vec2(0))) && all(lessThanEqual(local, vec2(32)))) return j;
    }
    return -1;
}

// The two original interpolation grids share a plane descriptor. Handle their
// fully certified cells together before entering either clipping/trace loop.
vec3 lumiaReadGrid(ivec2 texel, vec2 fraction, vec3 first) {
    vec2 w = fraction * fraction * (3.0 - 2.0 * fraction);
    vec2 iw = 1.0 - w;
    vec3 sum = iw.x * iw.y * first;
    sum += w.x * iw.y * texelFetch(LumiaProbes, texel + ivec2(1,0), 0).rgb;
    sum += iw.x * w.y * texelFetch(LumiaProbes, texel + ivec2(0,1), 0).rgb;
    sum += w.x * w.y * texelFetch(LumiaProbes, texel + ivec2(1,1), 0).rgb;
    return sum;
}

bool lumiaCachedDaylight(vec3 origin, vec3 n, int skipActors, out vec3 directSun, out vec3 ambient) {
    vec3 an = abs(n);
    vec3 axis = an.y >= max(an.x,an.z) ? vec3(0,1,0) : (an.x >= an.z ? vec3(1,0,0) : vec3(0,0,1));
    vec3 u = axis.x > .5 ? vec3(0,1,0) : vec3(1,0,0);
    vec3 v = abs(cross(axis,u));
    int layer = -1;
    if (lumiaWaterLayer >= 0 && skipActors == 0 && n.y > .99999 && all(lessThan(abs(n.xz), vec2(.0001)))) {
        // The projected four-block placement square must stay in the exact row
        // inspected by clearPlacement, including derivative roundoff at its corners.
        float row = floor(LumiaDirections[1][lumiaWaterLayer] - 1.0 + .03);
        if (origin.y - .001 >= row && origin.y + .001 < row + 1.0) layer = lumiaWaterLayer;
    }
    if (layer < 0) layer = lumiaProbePlane(origin, n, axis, u, v, skipActors);
    if (layer < 0) return false;
    vec2 uv = vec2(dot(origin,u),dot(origin,v));
    vec2 base = vec2(LumiaDirections[2][layer], LumiaDirections[3][layer]);
    vec2 local = uv - base;
    if (any(lessThan(local, vec2(0))) || any(greaterThanEqual(local, vec2(32)))) return false;
    ivec2 d = ivec2(floor(uv * 4.0) - base * 4.0) + ivec2(0,130 * layer);
    ivec2 a = ivec2(floor(uv * .25) - base * .25) + ivec2(130,130 * layer);
    vec4 direct0 = texelFetch(LumiaProbes, d, 0), ambient0 = texelFetch(LumiaProbes, a, 0);
    if (min(direct0.a, ambient0.a) < .5) return false;
    directSun = lumiaReadGrid(d, fract(uv * 4.0), direct0.rgb);
    ambient = lumiaReadGrid(a, fract(uv * .25), ambient0.rgb);
    return true;
}
#endif

// Reconstruct irradiance alone on a world-anchored surface grid. Neighbouring
// fragments share probe positions; this removes the individual ray silhouettes
// without filtering atlas texels, reflections or local RGB lighting.
vec3 lumiaFilteredDaylight(vec3 origin, vec3 n, vec3 sun, int skipActors, bool direct, int originTag, bool dynamicGround) {
    float spacing = direct ? .25 : 4.0;
    vec3 axis = abs(n);
    vec3 planeAxis = axis.y >= max(axis.x, axis.z) ? vec3(0,1,0)
                   : axis.x >= axis.z ? vec3(1,0,0) : vec3(0,0,1);
    vec3 u = planeAxis.x > .5 ? vec3(0,1,0) : vec3(1,0,0);
    vec3 v = abs(cross(planeAxis, u));
    float normalComponent = dot(n, planeAxis);
    if (abs(normalComponent) < .0001) return vec3(0.0);
    vec2 grid = vec2(dot(origin, u), dot(origin, v)) / spacing;
    vec2 f = fract(grid);
    vec2 weights = f * f * (3.0 - 2.0 * f);
    // The atlas marks a convex, aligned region of transparent cells. A segment
    // with both ends inside that region cannot cross an occluder. The probe
    // placement trace ignores actors, and an unknown starting cell ends it immediately.
    int shift = originTag >= 164 && originTag <= 167 ? originTag - 163 : 0;
    bool transparent = originTag == 128 || shift > 0;
    ivec3 region = ivec3(floor(origin)) >> shift;
#if defined(LUMIA_PROBE_READ) && !defined(LUMIA_PROBE_WRITE)
    int layer = dynamicGround ? -1 : lumiaProbePlane(origin, n, planeAxis, u, v, skipActors);
    ivec2 localGrid = ivec2(0);
    if (layer >= 0) {
        vec2 base = vec2(LumiaDirections[2][layer], LumiaDirections[3][layer]);
        localGrid = ivec2(floor(grid) - base / spacing);
        int last = direct ? 128 : 8;
        vec2 low = floor(grid) * spacing, high = low + spacing;
        bool inside = all(greaterThanEqual(localGrid, ivec2(0))) && all(lessThan(localGrid, ivec2(last)));
        // Both opposite corners in the transparent cube enclose all four segments.
        ivec2 regionUV = ivec2(dot(vec3(region), u), dot(vec3(region), v));
        bool unclipped = originTag == 0 || (transparent
                && all(equal(ivec2(floor(low)) >> shift, regionUV))
                && all(equal(ivec2(floor(high)) >> shift, regionUV)));
        ivec2 texel = localGrid + ivec2(direct ? 0 : 130, 130 * layer);
        if (inside && (unclipped || texelFetch(LumiaProbes, texel, 0).a > 0.5)) {
            vec3 cached = vec3(0);
            for (int i = 0; i < 4; ++i) {
                ivec2 corner = ivec2(i & 1, i >> 1);
                vec2 w = mix(1.0 - weights, weights, vec2(corner));
                cached += w.x * w.y * texelFetch(LumiaProbes, texel + corner, 0).rgb;
            }
            return cached;
        }
    }
#endif
    vec3 value = vec3(0.0);
    for (int i = 0; i < 4; ++i) {
        vec2 corner = vec2(i & 1, i >> 1);
        vec2 delta = (corner - f) * spacing;
        vec3 offset = u * delta.x + v * delta.y;
        offset -= planeAxis * (dot(n, offset) / normalComponent);
        // Keep a probe on the receiver's side of walls, even when its lattice
        // corner is just outside a closed room. Horizontal probes ignore actors.
        float distance = length(offset);
        bool sameRegion = transparent && all(equal(ivec3(floor(origin + offset)) >> shift, region));
        bool clipped = false;
        if (distance > .001 && originTag != 0 && !sameRegion) {
            vec3 face, transmission;
            int actor;
            float travel;
            lumiaTrace(origin, offset / distance, distance, -1, LUMIA_TRACE_MODE(false) face, actor, transmission, travel);
            if (travel < distance) {
                clipped = true;
                offset *= max(travel - .001, 0.0) / distance;
            }
        }
        vec3 probe = origin + offset;
        // A tiny fixed offset gives lattice points on voxel seams a consistent side.
        probe += lumiaProbeBias;
        vec2 w = mix(1.0 - weights, weights, corner);
#if defined(LUMIA_PROBE_READ) && !defined(LUMIA_PROBE_WRITE)
        ivec2 index = localGrid + ivec2(corner);
        int last = direct ? 128 : 8;
        if (layer >= 0 && !clipped && all(greaterThanEqual(index, ivec2(0))) && all(lessThanEqual(index, ivec2(last)))) {
            vec3 cached = texelFetch(LumiaProbes, index + ivec2(direct ? 0 : 130, 130 * layer), 0).rgb;
            value += w.x * w.y * cached;
            continue;
        }
#endif
        vec2 sampleSide = mod(floor(grid) + corner, 2.0) * 2.0 - 1.0;
        value += w.x * w.y * lumiaDaylightProbe(probe, n, sun, skipActors, direct, sampleSide);
    }
    return value;
}

#endif

#ifndef LUMIA_NO_LOCAL_LIGHTS
uint lumiaEmitterMask(vec3 origin) {
    // All emitters are inside the volume. Clamping an exterior receiver only
    // brings it closer to each emitter, so edge cells also cover exterior light.
    ivec3 cell = ivec3(clamp(origin * .125, vec3(0), vec3(11)));
    ivec2 texel = ivec2(96 + cell.x + 12 * cell.z, 1 + cell.y);
    uvec4 bytes = uvec4(round(texelFetch(LumiaLights, texel, 0) * 255.0));
    return bytes.r | (bytes.g << 8u) | (bytes.b << 16u) | (bytes.a << 24u);
}
#endif

// Every sample on the four-block ambient grid starts in or on this square.
// Reject an actor only when its posed bounds are outside every certified sky ray.
bool lumiaOpenFloorActors(vec3 origin, int skipActors) {
    // At the positive atlas edge a biased corner can be outside. Such probes
    // use the posed mesh intersection, even for nearly tangent rays.
    if (LUMIA_ACTOR_COUNT > 0.0 && (max(origin.x, origin.z) >= 92.0 || origin.y >= 95.998)) return false;
    vec2 center = floor(origin.xz * .25) * 4.0 + vec2(2);
    for (int i = 0; i < int(LUMIA_ACTOR_COUNT); ++i) {
        if ((skipActors & (1 << i)) != 0) continue;
        vec3 radius = 1.0 / LumiaInvRadii[i].xyz;
        vec2 gap = max(abs(LumiaCenters[i].xz - center) - radius.xz - vec2(2.002), vec2(0));
        float rise = LumiaCenters[i].y + radius.y - origin.y;
        if (rise + .02 >= .5 * max(gap.x, gap.y)) return false;
    }
    return true;
}

bool lumiaActorsBeyondProbes(vec3 origin, int skipActors) {
    for (int i = 0; i < int(LUMIA_ACTOR_COUNT); ++i) {
        if ((skipActors & (1 << i)) != 0) continue;
        vec3 radius = 1.0 / LumiaInvRadii[i].xyz;
        vec3 gap = abs(LumiaCenters[i].xyz - origin) - radius;
        // Nine blocks of probe placement and 32 blocks of shadow-ray travel.
        if (max(gap.x, max(gap.y, gap.z)) <= 41.02) return false;
    }
    return true;
}

vec3 lumiaDiffuseSurface(vec3 base, vec3 pos, vec3 origin, vec3 n, int skipActors) {
    vec3 sun = LumiaDirections[0].xyz;
    vec3 hitNormal;
    int actorHit;
    vec3 transmission;
#ifdef LUMIA_LOW_DAYLIGHT
    // One visibility ray per source; avoid instantiating the filtered daylight
    // probe loops in the native Vulkan/Metal pipeline on the Low preset.
    float cosine = max(dot(n, sun), 0.0);
    vec3 directSun = vec3(0.0);
    if (cosine * LumiaSky.a > 0.0)
        directSun = lumiaVisibleLight(origin, sun, skipActors) * (cosine * LumiaSky.a);
    // Diffuse skylight has no single caster direction. Only directional sources project actors.
    vec3 ambient = lumiaAmbientSky(lumiaVisibleLight(origin, vec3(0,1,0), -1), n)
            + lumiaGroundBounce(origin, n, sun, skipActors, vec2(1,-1));
    ambient += lumiaFloorBounce(origin, n, sun, skipActors, directSun);
#else
    vec3 directSun = vec3(0);
    vec3 ambient;
    // Each projected probe moves at most four blocks along either tangent,
    // or eight along the dominant normal axis. Beyond this margin every start
    // cell is unknown, so all four probes see the same sky and no bounce donor.
    bool outside = any(lessThan(origin, vec3(-9))) || any(greaterThan(origin, vec3(105)));
    bool openFloor = false;
    if (n.y > .9999 && all(lessThan(abs(n.xz), vec2(.00001)))
            && (sun.y > .65 || LumiaSky.a <= 0.0)
            && all(greaterThanEqual(origin, vec3(0))) && all(lessThan(origin, vec3(96)))) {
        // All three sun-disc and five sky directions rise within the certified cone.
        // Projection onto this nearly horizontal receiver moves a corner by <.0001 in Y.
        float high = round(texelFetch(LumiaLights, ivec2(origin.xz) + ivec2(0,1), 0).g * 255.0);
        openFloor = origin.y > high + .002 && lumiaOpenFloorActors(origin, skipActors);
    }
    bool openReceiver = openFloor || (outside && lumiaActorsBeyondProbes(origin, skipActors));
    if (openReceiver) {
        directSun = lumiaOpenSun(n, sun);
        ambient = lumiaAmbientSky(lumiaOpenSky(n), n);
    } else {
        int blockedSun = lumiaActorSunMask(origin, n, skipActors);
        bool liveGround = lumiaDynamicGroundBounce(origin, n, sun, skipActors);
        bool cached = false;
#if defined(LUMIA_PROBE_READ) && !defined(LUMIA_PROBE_WRITE)
        cached = lumiaCachedDaylight(origin, n, skipActors, directSun, ambient);
        if (!cached) directSun = vec3(0);
#endif
        if (!cached || liveGround) {
            ivec3 originCell = ivec3(floor(origin));
            int originTag = int(round(255.0 * lumiaVoxel(originCell, lumiaTile(originCell >> 4)).a));
            if (!cached && blockedSun == 0 && LumiaSky.a > 0.0 && dot(n, sun) > -lumiaAngularRadius())
                directSun = lumiaFilteredDaylight(origin, n, sun, skipActors, true, originTag, false);
            ambient = lumiaFilteredDaylight(origin, n, sun, skipActors, false, originTag, liveGround);
        }
        if (blockedSun != 0) directSun = lumiaSunlight(origin, n, sun, blockedSun);
        ambient += lumiaFloorBounce(origin, n, sun, skipActors, directSun);
    }
#endif
    vec3 diffuse = vec3(.055) + ambient + lumiaSunIrradiance() * directSun;

#ifndef LUMIA_NO_LOCAL_LIGHTS
    int heldCount = int(LumiaDirections[0].w);
    uint remaining = lumiaEmitterMask(origin);
    for (int i = 0; i < heldCount || remaining != 0u; ++i) {
        vec3 lightPos, emission;
        float radius;
        bool held = i < heldCount;
        ivec2 bounds = ivec2(0);
        if (held) {
            vec4 hand = LumiaHeldLights[i * 2];
            lightPos = hand.xyz;
            radius = hand.w;
            emission = LumiaHeldLights[i * 2 + 1].rgb;
        } else {
            // GLSL 330: an isolated bit is an exactly representable power of two.
            uint lowest = remaining & (0u - remaining);
            int slot = int(floatBitsToUint(float(lowest)) >> 23u) - 127;
            remaining &= remaining - 1u;
            vec4 packedPos = texelFetch(LumiaLights, ivec2(slot * 2, 0), 0);
            lightPos = floor(packedPos.rgb * 255.0 + .5) + .5;
            if (dot(lightPos - origin, lightPos - origin) > 169.0) continue;
            vec4 packedColor = texelFetch(LumiaLights, ivec2(slot * 2 + 1, 0), 0);
            emission = packedColor.rgb;
            bounds = ivec2(round(vec2(packedPos.a, packedColor.a) * 255.0));
            radius = 12.5 * max(emission.r, max(emission.g, emission.b));
        }
        vec3 toLight = lightPos - origin;
        float d2 = dot(toLight, toLight);
        if (d2 > radius * radius || d2 < .0001) continue;
        float d = sqrt(d2);
        vec3 l = toLight / d;
        float cosine = max(dot(l, n), 0.0);
        if (d >= radius || cosine <= 0.0) continue;
        // Stop at the emitting cell's boundary so solid emitters cannot shadow themselves.
        float inside = (held ? 0.0 : .5) / max(abs(l.x), max(abs(l.y), abs(l.z)));
        int ignore = skipActors;
        if (held) ignore |= lumiaContainingActors(lightPos, .3);
        float reach = max(0.0, d - inside - .002);
        bool clear = false;
        if (!held && reach > .002) {
            // Each axis selects the box face towards the receiver. The segment up
            // to the emitter boundary stays in air (or the whole tile is missing).
            ivec3 sided = ivec3(toLight.x > 0.0 ? bounds.x : bounds.y,
                    toLight.y > 0.0 ? bounds.x : bounds.y, toLight.z > 0.0 ? bounds.x : bounds.y);
            ivec3 shifts = (sided >> ivec3(0, 2, 4)) & ivec3(3);
            vec3 extent = vec3(ivec3(1) << shifts) - vec3(.502);
            clear = all(lessThan(abs(toLight), extent));
        }
        if (clear) {
            if (lumiaTraceActors(origin, l, reach, ignore, true, hitNormal) >= 0) continue;
            transmission = vec3(1);
        } else {
#ifdef LUMIA_SIMPLE_BLOCK_SHAPES
            if (lumiaTrace(origin, l, reach, ignore, hitNormal, actorHit, transmission).a >= .75) continue;
#else
            float travel;
            if (lumiaTrace(origin, l, reach, ignore, true, hitNormal, actorHit, transmission, travel).a >= .75) continue;
#endif
        }
        float range = d / radius;
        float edge = 1.0 - range;
        float attenuation = lumiaSoftLighting() ? (2.0 * edge * edge * (1.0 + range)) : (2.2 * edge * edge);
        diffuse += transmission * emission * (attenuation * cosine);
    }
#endif
    ivec3 surfaceCell = ivec3(floor(pos - n * .03));
    vec4 surfaceVoxel = lumiaVoxel(surfaceCell, lumiaTile(surfaceCell >> 4));
    int surfaceTag = int(round(surfaceVoxel.a * 255.0));
    vec3 selfEmission = surfaceTag >= 80 && surfaceTag <= 96 ? vec3(0) : surfaceVoxel.rgb;
    return base * (diffuse + selfEmission);
}

vec3 lumiaShade(vec3 base, vec3 cameraRelative, vec3 normal, vec2 lightUv01, float reflectivity, float metal, bool nativeLit) {
    vec3 n = normal * inversesqrt(max(dot(normal, normal), 1e-8));
    vec3 pos = cameraRelative + LumiaCameraInVolume;
    vec3 origin = pos + n * 0.03;
    int skipActors = 0;
    #if defined(LUMIA_ENTITY) || defined(LUMIA_ITEM)
    // Skip the receiver’s own posed model, including numerical offsets at its surface.
    skipActors = lumiaContainingActors(pos, .3);
    #endif
    vec3 color = base;
    if (!nativeLit) color = lumiaDiffuseSurface(base, pos, origin, n, skipActors);
#ifndef LUMIA_NO_REFLECTIONS
    if (reflectivity > 0.0 || metal > 0.0) {
        vec3 incident = cameraRelative * inversesqrt(max(dot(cameraRelative, cameraRelative), 1e-8));
        vec3 ray = reflect(incident, n);
        vec3 reflected = lumiaReflectedScene(origin, ray, skipActors);
        float fresnel = .06 + .94 * pow(1.0 - clamp(dot(-incident, n), 0.0, 1.0), 5.0);
        float weight = reflectivity * fresnel;
        if (metal > 0.0) {
            // Tint the mirror image per texel. Bound its weight so the lit atlas texture
            // keeps its seams and grain even under a bright sky at grazing incidence.
            reflected *= mix(vec3(1.0), base, 0.72);
            weight += metal * mix(0.68, 0.84, fresnel);
            weight = min(weight, 0.62);
        }
        color = mix(color, reflected, clamp(weight, 0.0, 1.0));
    }
#endif
    return color;
}

vec3 lumiaShade(vec3 base, vec3 cameraRelative, vec3 normal, vec2 lightUv01, float reflectivity, float metal) {
    return lumiaShade(base, cameraRelative, normal, lightUv01, reflectivity, metal, false);
}

vec3 lumiaShade(vec3 base, vec3 cameraRelative, vec3 normal, vec2 lightUv01, float reflectivity) {
    return lumiaShade(base, cameraRelative, normal, lightUv01, reflectivity, 0.0);
}
#undef LUMIA_TRACE_MODE
#endif
