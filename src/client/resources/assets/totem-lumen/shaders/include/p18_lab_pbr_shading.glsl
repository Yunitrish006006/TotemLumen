vec3 p18ArgbRgb(uint argb) {
    return vec3(
        float((argb >> 16u) & 255u),
        float((argb >> 8u) & 255u),
        float(argb & 255u)
    ) / 255.0;
}

uint p18TextureDescriptor(uint textureHandle) {
    if (textureHandle == 0u || textureHandle > 4095u) return 0u;
    uint textureBase = p18TextureSceneBase();
    if (scene.data[textureBase] != P18_TEXTURE_ABI_VERSION) return 0u;
    uint descriptor = textureBase + P18_TEXTURE_DESCRIPTOR_BASE
            + textureHandle * P18_TEXTURE_DESCRIPTOR_WORDS;
    if (scene.data[descriptor + 1u] == 0u || scene.data[descriptor + 2u] == 0u) {
        return 0u;
    }
    return descriptor;
}

uint p18SampleTextureWord(uint textureHandle, vec2 uv, uint lane) {
    uint descriptor = p18TextureDescriptor(textureHandle);
    if (descriptor == 0u) return 0u;

    uint textureBase = p18TextureSceneBase();
    uint texelOffset = p18CurrentFrameTexelOffset(textureBase, descriptor);
    uint width = scene.data[descriptor + 1u];
    uint height = scene.data[descriptor + 2u];
    vec2 wrapped = fract(uv);
    uint x = min(width - 1u, uint(floor(wrapped.x * float(width))));
    uint y = min(height - 1u, uint(floor(wrapped.y * float(height))));
    uint texelIndex = texelOffset + y * width + x;
    return scene.data[
        textureBase + P18_TEXTURE_TEXEL_POOL_BASE
        + texelIndex * P18_TEXTURE_TEXEL_WORDS
        + lane
    ];
}

vec3 p18HardcodedMetalF0(uint metalCode, vec3 albedo) {
    if (metalCode == 230u) return vec3(0.531229, 0.512357, 0.495829);
    if (metalCode == 231u) return vec3(0.944230, 0.776102, 0.373402);
    if (metalCode == 232u) return vec3(0.912298, 0.913851, 0.919681);
    if (metalCode == 233u) return vec3(0.555597, 0.554537, 0.554779);
    if (metalCode == 234u) return vec3(0.925952, 0.720902, 0.504154);
    if (metalCode == 235u) return vec3(0.632484, 0.625937, 0.641479);
    if (metalCode == 236u) return vec3(0.678849, 0.642401, 0.588410);
    if (metalCode == 237u) return vec3(0.962000, 0.949468, 0.922116);
    // 238..255 have no standardized hardcoded constants in the current table.
    // Treat them as custom-metal-compatible and use albedo as conductor F0.
    return albedo;
}

void p18FallbackBasis(
        vec3 normal,
        out vec3 tangent,
        out vec3 bitangent
) {
    vec3 helper = abs(normal.y) < 0.95
            ? vec3(0.0, 1.0, 0.0)
            : vec3(1.0, 0.0, 0.0);
    tangent = normalize(cross(helper, normal));
    bitangent = normalize(cross(normal, tangent));
}

void p18TriangleBasis(
        vec3 a,
        vec3 b,
        vec3 c,
        vec2 uvA,
        vec2 uvB,
        vec2 uvC,
        vec3 geometricNormal,
        out vec3 tangent,
        out vec3 bitangent
) {
    vec3 edge1 = b - a;
    vec3 edge2 = c - a;
    vec2 deltaUv1 = uvB - uvA;
    vec2 deltaUv2 = uvC - uvA;
    float determinant = deltaUv1.x * deltaUv2.y - deltaUv1.y * deltaUv2.x;
    if (abs(determinant) < 0.0000001) {
        p18FallbackBasis(geometricNormal, tangent, bitangent);
        return;
    }

    float inverse = 1.0 / determinant;
    tangent = edge1 * (deltaUv2.y * inverse)
            - edge2 * (deltaUv1.y * inverse);
    bitangent = edge2 * (deltaUv1.x * inverse)
            - edge1 * (deltaUv2.x * inverse);
    if (length(tangent) < 0.000001 || length(bitangent) < 0.000001) {
        p18FallbackBasis(geometricNormal, tangent, bitangent);
        return;
    }
    tangent = normalize(tangent);
    bitangent = normalize(bitangent);
}

bool p18ResolveTriangleAtDistance(
        vec3 origin,
        vec3 direction,
        vec3 a,
        vec3 b,
        vec3 c,
        vec2 uvA,
        vec2 uvB,
        vec2 uvC,
        float targetDistance,
        out float distanceError,
        out vec2 surfaceUv,
        out vec3 tangent,
        out vec3 bitangent,
        out vec3 geometricNormal
) {
    vec3 edge1 = b - a;
    vec3 edge2 = c - a;
    vec3 p = cross(direction, edge2);
    float determinant = dot(edge1, p);
    if (abs(determinant) < 0.0000001) return false;

    float inverseDeterminant = 1.0 / determinant;
    vec3 tvec = origin - a;
    float u = dot(tvec, p) * inverseDeterminant;
    if (u < -0.00001 || u > 1.00001) return false;
    vec3 q = cross(tvec, edge1);
    float v = dot(direction, q) * inverseDeterminant;
    if (v < -0.00001 || u + v > 1.00001) return false;

    float candidateDistance = dot(edge2, q) * inverseDeterminant;
    distanceError = abs(candidateDistance - targetDistance);
    if (distanceError > 0.003) return false;

    geometricNormal = normalize(cross(edge1, edge2));
    if (dot(geometricNormal, direction) > 0.0) geometricNormal = -geometricNormal;
    surfaceUv = uvA * (1.0 - u - v) + uvB * u + uvC * v;
    p18TriangleBasis(
        a, b, c, uvA, uvB, uvC, geometricNormal, tangent, bitangent
    );
    return true;
}

bool p18ResolveModelSurface(
        HitResult hit,
        vec3 rayOrigin,
        vec3 rayDirection,
        uint meshId,
        out uint textureHandle,
        out vec3 surfaceTint,
        out vec2 surfaceUv,
        out vec3 tangent,
        out vec3 bitangent,
        out vec3 geometricNormal
) {
    if (meshId == 0u || meshId > 4095u) return false;
    uint descriptor = p14ModelDescriptorBase() + meshId * 2u;
    uint firstQuad = scene.data[descriptor];
    uint quadCount = min(scene.data[descriptor + 1u], 512u);
    if (quadCount == 0u) return false;

    bool found = false;
    float bestError = 1.0e30;
    vec3 blockOrigin = vec3(hit.voxel);
    uint quadPool = p14ModelQuadBase();

    for (uint quadIndex = 0u; quadIndex < quadCount; quadIndex++) {
        uint quadWord = quadPool + (firstQuad + quadIndex) * P14_MODEL_QUAD_WORDS;
        vec3 v0 = blockOrigin + p14ModelVertex(quadWord);
        vec3 v1 = blockOrigin + p14ModelVertex(quadWord + 3u);
        vec3 v2 = blockOrigin + p14ModelVertex(quadWord + 6u);
        vec3 v3 = blockOrigin + p14ModelVertex(quadWord + 9u);
        vec2 uv0 = p14ModelUv(quadWord, 0u);
        vec2 uv1 = p14ModelUv(quadWord, 1u);
        vec2 uv2 = p14ModelUv(quadWord, 2u);
        vec2 uv3 = p14ModelUv(quadWord, 3u);
        uint candidateHandle = scene.data[quadWord + 20u];

        float candidateError;
        vec2 candidateUv;
        vec3 candidateTangent;
        vec3 candidateBitangent;
        vec3 candidateNormal;

        if (p18ResolveTriangleAtDistance(
                rayOrigin, rayDirection,
                v0, v1, v2,
                uv0, uv1, uv2,
                hit.distance,
                candidateError,
                candidateUv,
                candidateTangent,
                candidateBitangent,
                candidateNormal
        ) && candidateError < bestError) {
            bestError = candidateError;
            textureHandle = candidateHandle;
            surfaceTint = p18ArgbRgb(scene.data[quadWord + P18_MODEL_TINT_WORD]);
            surfaceUv = candidateUv;
            tangent = candidateTangent;
            bitangent = candidateBitangent;
            geometricNormal = candidateNormal;
            found = true;
        }

        if (p18ResolveTriangleAtDistance(
                rayOrigin, rayDirection,
                v0, v2, v3,
                uv0, uv2, uv3,
                hit.distance,
                candidateError,
                candidateUv,
                candidateTangent,
                candidateBitangent,
                candidateNormal
        ) && candidateError < bestError) {
            bestError = candidateError;
            textureHandle = candidateHandle;
            surfaceTint = p18ArgbRgb(scene.data[quadWord + P18_MODEL_TINT_WORD]);
            surfaceUv = candidateUv;
            tangent = candidateTangent;
            bitangent = candidateBitangent;
            geometricNormal = candidateNormal;
            found = true;
        }
    }
    return found;
}

void p18CubeBasis(
        uint surfaceSetId,
        int face,
        out vec3 tangent,
        out vec3 bitangent,
        out vec3 geometricNormal
) {
    float side = (face & 1) != 0 ? 1.0 : 0.0;
    vec3 p00;
    vec3 p10;
    vec3 p11;

    if (face < 2) {
        geometricNormal = face == 0
                ? vec3(-1.0, 0.0, 0.0)
                : vec3(1.0, 0.0, 0.0);
        p00 = vec3(side, 0.0, 0.0);
        p10 = vec3(side, 1.0, 0.0);
        p11 = vec3(side, 1.0, 1.0);
    } else if (face < 4) {
        geometricNormal = face == 2
                ? vec3(0.0, -1.0, 0.0)
                : vec3(0.0, 1.0, 0.0);
        p00 = vec3(0.0, side, 0.0);
        p10 = vec3(0.0, side, 1.0);
        p11 = vec3(1.0, side, 1.0);
    } else {
        geometricNormal = face == 4
                ? vec3(0.0, 0.0, -1.0)
                : vec3(0.0, 0.0, 1.0);
        p00 = vec3(0.0, 0.0, side);
        p10 = vec3(1.0, 0.0, side);
        p11 = vec3(1.0, 1.0, side);
    }

    uint surfaceBase = p18SurfaceSceneBase();
    uint record = surfaceBase + P18_SURFACE_RECORD_BASE
            + surfaceSetId * P18_SURFACE_RECORD_WORDS;
    uint faceWord = record + 2u + uint(face) * P18_SURFACE_FACE_WORDS;
    vec2 uv00 = p18ReadUv(faceWord + 1u);
    vec2 uv10 = p18ReadUv(faceWord + 3u);
    vec2 uv11 = p18ReadUv(faceWord + 5u);
    p18TriangleBasis(
        p00,
        p10,
        p11,
        uv00,
        uv10,
        uv11,
        geometricNormal,
        tangent,
        bitangent
    );
}

P18SurfaceSample p18ResolveSurface(
        HitResult hit,
        vec3 rayOrigin,
        vec3 rayDirection
) {
    P18SurfaceSample surface;
    surface.textured = 0u;
    surface.textureHandle = 0u;
    surface.uv = vec2(0.0);
    surface.albedo = materialColor(hit.materialId);
    surface.geometricNormal = resolvedSurfaceNormal(hit, rayDirection);
    surface.normal = surface.geometricNormal;
    surface.ao = 1.0;
    surface.roughness = 0.80;
    surface.metallic = 0.0;
    surface.reflectionScale = 1.0;
    surface.f0 = vec3(0.04);
    uint resolvedLightEmitterAnchor = 0u;
    vec4 baselineEmission = materialEmission(hit.materialId);
    surface.emission = baselineEmission.rgb
            * baselineEmission.a
            * uintBitsToFloat(scene.data[83]);
    if (hit.materialId < scene.data[23]) {
        uint materialBase = MATERIAL_EMISSION_BASE
                + hit.materialId * MATERIAL_EMISSION_WORDS_PER_RECORD;
        surface.roughness = clamp(
                uintBitsToFloat(scene.data[materialBase + 9u]),
                0.0,
                1.0
        );
        surface.metallic = clamp(
                uintBitsToFloat(scene.data[materialBase + 10u]),
                0.0,
                1.0
        );
        surface.reflectionScale = max(
                uintBitsToFloat(scene.data[materialBase + 14u]),
                0.0
        );

        uint lightEmitterAnchor = scene.data[materialBase + 15u];
        resolvedLightEmitterAnchor = lightEmitterAnchor;
        if ((lightEmitterAnchor & 0x80000000u) != 0u) {
            vec3 emitterAnchor = vec3(
                float(lightEmitterAnchor & 255u),
                float((lightEmitterAnchor >> 8u) & 255u),
                float((lightEmitterAnchor >> 16u) & 255u)
            ) / 255.0;
            vec3 localHitPoint = rayOrigin
                    + rayDirection * hit.distance
                    - vec3(hit.voxel);
            float emitterDistance = distance(localHitPoint, emitterAnchor);
            float fallbackEmitterMask = 1.0
                    - smoothstep(0.08, 0.18, emitterDistance);
            surface.emission *= fallbackEmitterMask;
        }

        surface.f0 = mix(vec3(0.04), surface.albedo, surface.metallic);
    }

    // P14E/P17 synthetic materials intentionally keep their dedicated optics.
    if (hit.materialId >= 0xFFF0u) return surface;

    uint geometryCode = geometryAt(hit.voxel);
    uint family = geometryCode & 0xF000u;
    uint params = geometryCode & 0x0FFFu;
    vec3 tangent;
    vec3 bitangent;
    bool resolved = false;
    vec3 surfaceTint = vec3(1.0);

    if (family == 0xB000u) {
        vec2 fallback = p18CubeFallbackSurfaceProperties(params);
        surface.roughness = fallback.x;
        surface.metallic = fallback.y;
        surface.f0 = mix(vec3(0.04), surface.albedo, surface.metallic);

        int face = p18CubeFaceIndex(hit.normal);
        if (face >= 0) {
            vec3 hitPoint = rayOrigin + rayDirection * hit.distance;
            vec3 localHit = hitPoint - vec3(hit.voxel);
            surface.textureHandle = p18CubeTextureHandle(params, face);
            uint faceWord = p18SurfaceSceneBase() + P18_SURFACE_RECORD_BASE
                    + params * P18_SURFACE_RECORD_WORDS
                    + 2u + uint(face) * P18_SURFACE_FACE_WORDS;
            surfaceTint = p18ArgbRgb(scene.data[faceWord + P18_SURFACE_FACE_TINT_WORD]);
            surface.uv = p18CubeFaceUv(params, face, localHit);
            p18CubeBasis(
                params,
                face,
                tangent,
                bitangent,
                surface.geometricNormal
            );
            surface.normal = surface.geometricNormal;
            resolved = surface.textureHandle > 0u;
        }
    } else if (family == 0xA000u) {
        resolved = p18ResolveModelSurface(
            hit,
            rayOrigin,
            rayDirection,
            params,
            surface.textureHandle,
            surfaceTint,
            surface.uv,
            tangent,
            bitangent,
            surface.geometricNormal
        );
        surface.normal = surface.geometricNormal;
    }

    if (!resolved) return surface;
    uint descriptor = p18TextureDescriptor(surface.textureHandle);
    if (descriptor == 0u) return surface;

    surface.textured = 1u;
    uint flags = scene.data[descriptor + 3u];
    float baselineEmissionScale = uintBitsToFloat(scene.data[descriptor + 11u]);
    float labPbrEmissionScale = uintBitsToFloat(scene.data[descriptor + 12u]);
    float roughnessScale = uintBitsToFloat(scene.data[descriptor + 13u]);
    float normalStrength = uintBitsToFloat(scene.data[descriptor + 14u]);
    float textureReflectionScale = uintBitsToFloat(scene.data[descriptor + 16u]);
    surface.emission *= baselineEmissionScale;
    surface.reflectionScale *= textureReflectionScale;

    uint albedoArgb = p18SampleTextureWord(surface.textureHandle, surface.uv, 0u);
    surface.albedo = p18ArgbRgb(albedoArgb) * surfaceTint;

    if ((flags & P18_TEXTURE_FLAG_HAS_NORMAL) != 0u) {
        uint normalArgb = p18SampleTextureWord(surface.textureHandle, surface.uv, 1u);
        float normalX = (float((normalArgb >> 16u) & 255u) / 255.0 * 2.0 - 1.0)
                * normalStrength;
        float normalY = (1.0 - float((normalArgb >> 8u) & 255u) / 255.0 * 2.0)
                * normalStrength;
        float normalZ = sqrt(max(
            0.0,
            1.0 - normalX * normalX - normalY * normalY
        ));
        vec3 tangentNormal = vec3(normalX, normalY, normalZ);
        surface.normal = normalize(
            tangent * tangentNormal.x
            + bitangent * tangentNormal.y
            + surface.geometricNormal * tangentNormal.z
        );
        surface.ao = float(normalArgb & 255u) / 255.0;
    }

    if ((flags & P18_TEXTURE_FLAG_HAS_SPECULAR) != 0u) {
        // Once a LabPBR specular map exists, its per-texel emissive channel is
        // authoritative. Do not add coarse BlockState emission underneath it.
        surface.emission = vec3(0.0);
        uint specularArgb = p18SampleTextureWord(surface.textureHandle, surface.uv, 2u);
        float smoothness = float((specularArgb >> 16u) & 255u) / 255.0;
        surface.roughness = (1.0 - smoothness) * (1.0 - smoothness);

        uint reflectance = (specularArgb >> 8u) & 255u;
        if (reflectance <= 229u) {
            surface.metallic = 0.0;
            surface.f0 = vec3(float(reflectance) / 255.0);
        } else {
            surface.metallic = 1.0;
            surface.f0 = p18HardcodedMetalF0(reflectance, surface.albedo);
        }

        uint emissive = (specularArgb >> 24u) & 255u;
        if (emissive > 0u && emissive < 255u) {
            float emissionStrength = float(emissive) / 254.0;
            surface.emission = surface.albedo
                    * (emissionStrength
                    * uintBitsToFloat(scene.data[83])
                    * labPbrEmissionScale);
        }
    }

    // Keep the flame's colored glow on the side pixels as well. LabPBR's
    // specular map is authoritative for the flame tip, but its zero-emission
    // side texels must not erase the block's point-emitter identity.
    if ((resolvedLightEmitterAnchor & 0x80000000u) != 0u) {
        vec3 emitterAnchor = vec3(
            float(resolvedLightEmitterAnchor & 255u),
            float((resolvedLightEmitterAnchor >> 8u) & 255u),
            float((resolvedLightEmitterAnchor >> 16u) & 255u)
        ) / 255.0;
        vec3 localHitPoint = rayOrigin
                + rayDirection * hit.distance
                - vec3(hit.voxel);
        float emitterDistance = distance(localHitPoint, emitterAnchor);
        float sideGlow = 1.0 - smoothstep(0.08, 0.42, emitterDistance);
        vec4 emitterMaterial = materialEmission(hit.materialId);
        surface.emission += emitterMaterial.rgb
                * emitterMaterial.a
                * sideGlow
                * 0.35
                * uintBitsToFloat(scene.data[83]);
    }

    surface.roughness = clamp(surface.roughness * roughnessScale, 0.0, 1.0);
    return surface;
}
