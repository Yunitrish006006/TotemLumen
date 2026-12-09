struct P15TraceResult {
    HitResult hit;
    vec3 transmission;
};

bool p15GeometryIsTransmissive(uint geometryCode) {
    uint family = geometryCode & 0xF000u;
    if (family == 0x8000u) return true;
    if (family == 0x4000u) {
        uint params = geometryCode & 0x0FFFu;
        return (params & 0x10u) != 0u;
    }
    return false;
}

vec4 p15MaterialTransmission(uint materialId, uint geometryCode) {
    if (!p15GeometryIsTransmissive(geometryCode)) return vec4(0.0);
    uint materialCount = scene.data[23];
    if (materialId >= materialCount) return vec4(0.0);
    uint base = MATERIAL_EMISSION_BASE
            + materialId * MATERIAL_EMISSION_WORDS_PER_RECORD;
    uint flags = scene.data[base + 11u];
    if ((flags & 0x40u) == 0u) return vec4(0.0);

    vec3 tint = vec3(
        uintBitsToFloat(scene.data[base + 4u]),
        uintBitsToFloat(scene.data[base + 5u]),
        uintBitsToFloat(scene.data[base + 6u])
    );
    float opacity = clamp(uintBitsToFloat(scene.data[base + 7u]), 0.0, 1.0);
    return vec4(clamp(tint, vec3(0.0), vec3(1.0)), 1.0 - opacity);
}

float p15VoxelExitDistance(vec3 point, vec3 direction, ivec3 voxel) {
    vec3 local = clamp(point - vec3(voxel), vec3(0.0), vec3(1.0));
    const float INF = 1.0e30;
    float tx = direction.x > 0.000001
            ? (1.0 - local.x) / direction.x
            : (direction.x < -0.000001 ? (0.0 - local.x) / direction.x : INF);
    float ty = direction.y > 0.000001
            ? (1.0 - local.y) / direction.y
            : (direction.y < -0.000001 ? (0.0 - local.y) / direction.y : INF);
    float tz = direction.z > 0.000001
            ? (1.0 - local.z) / direction.z
            : (direction.z < -0.000001 ? (0.0 - local.z) / direction.z : INF);
    if (tx < 0.0) tx = INF;
    if (ty < 0.0) ty = INF;
    if (tz < 0.0) tz = INF;
    return min(tx, min(ty, tz));
}

P15TraceResult p15TraceFiltered(vec3 origin, vec3 direction, float maxDistance) {
    P15TraceResult result;
    result.transmission = vec3(1.0);
    result.hit.hit = 0u;
    result.hit.materialId = 0u;
    result.hit.voxel = ivec3(0);
    result.hit.normal = ivec3(0);
    result.hit.distance = 0.0;
    result.hit.steps = 0u;

    float directionLength = length(direction);
    if (directionLength < 0.000001 || maxDistance <= 0.0) return result;
    vec3 dir = direction / directionLength;
    vec3 cursorOrigin = origin;
    float remaining = maxDistance;
    float traveled = 0.0;

    uint maxLayers = clamp(scene.data[61], 1u, 8u);
    float exitEpsilon = max(uintBitsToFloat(scene.data[62]), 0.00001);
    float minTransmission = clamp(uintBitsToFloat(scene.data[63]), 0.0, 1.0);
    for (uint layer = 0u; layer < 8u; layer++) {
        if (layer >= maxLayers) break;
        HitResult candidate = traceRayLimited(cursorOrigin, dir, remaining);
        if (candidate.hit == 0u) {
            result.hit = candidate;
            result.hit.distance += traveled;
            return result;
        }

        uint geometryCode = geometryAt(candidate.voxel);
        vec4 optical = p15MaterialTransmission(candidate.materialId, geometryCode);
        if (optical.a <= minTransmission) {
            candidate.distance += traveled;
            result.hit = candidate;
            return result;
        }

        result.transmission *= optical.rgb * optical.a;
        vec3 hitPoint = cursorOrigin + dir * candidate.distance;
        float exitDistance = p15VoxelExitDistance(
            hitPoint + dir * 0.0005,
            dir,
            candidate.voxel
        );
        float advance = candidate.distance + exitDistance + exitEpsilon;
        if (isnan(advance) || isinf(advance) || advance >= remaining) {
            result.hit.hit = 0u;
            result.hit.distance = maxDistance;
            return result;
        }
        cursorOrigin += dir * advance;
        traveled += advance;
        remaining -= advance;
    }

    // More than eight transparent voxels is treated conservatively as a blocker.
    HitResult terminal = traceRayLimited(cursorOrigin, dir, remaining);
    if (terminal.hit != 0u) terminal.distance += traveled;
    result.hit = terminal;
    return result;
}

vec3 p15RayTransmission(vec3 origin, vec3 direction, float maxDistance) {
    P15TraceResult filtered = p15TraceFiltered(origin, direction, maxDistance);
    return filtered.hit.hit == 0u ? filtered.transmission : vec3(0.0);
}
