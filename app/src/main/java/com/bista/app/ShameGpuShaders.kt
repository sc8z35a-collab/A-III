package com.bista.app

/**
 * OVERDRIVE HALL-OF-SHAME GPU SHADERS (Android 17 AGSL / SkSL on Adreno 825 @ 120Hz)
 *
 * Ironically executes far heavier, genuinely real 3D GPU math than the fake "TAA-SR"
 * camera shaders it memorializes:
 *  1) MONOLITH_CATHEDRAL_AGSL:
 *     - Real 3D raymarched shattered twin-obsidian monolith split by a molten plasma core
 *     - Orbiting 3D crystalline shards + twin interlocking broken aperture torus rings
 *     - Real planar mirror reflection on a wet obsidian marble floor with pulsing laser grid
 *     - Volumetric crepuscular god rays + Fresnel + GGX-style specular + ACES filmic + RGB CA
 *  2) HOLOGRAPHIC_FRACTURE_PLAQUE_AGSL:
 *     - Brushed obsidian titanium + Voronoi cracked-lens fractures + thin-film iridescent foil
 *  3) PIXEL_FRAUD_COMPARE_AGSL:
 *     - Live interactive split-screen comparing a sharp procedural Siemens-star 4K chart vs
 *       GEMINI 4 NEON's actual bilinear crop + 5-tap Laplacian ringing + 8-bit posterization!
 *
 * Adreno 825 AGSL Safety Guarantees:
 *  - Every smoothstep(a, b, x) strictly satisfies a < b.
 *  - Every pow(b, e) clamps b >= 0.0001; squares use x * x.
 *  - Zero mat2/mat3 constructors; strictly bounded fixed loop counts.
 */
object ShameGpuShaders {

    const val MONOLITH_CATHEDRAL_AGSL = """
uniform float2 uResolution;
uniform float uTime;
uniform float2 uTilt;
uniform float uScroll;
uniform float uPulse;
uniform float uFullscreen;

float2 rot2(float2 p, float a) {
    float c = cos(a);
    float s = sin(a);
    return float2(c * p.x - s * p.y, s * p.x + c * p.y);
}

float hash21(float2 p) {
    p = fract(p * float2(127.1, 311.7));
    p += dot(p, p + 34.23);
    return fract(p.x * p.y);
}

float noise2(float2 p) {
    float2 i = floor(p);
    float2 f = fract(p);
    float2 u = f * f * (3.0 - 2.0 * f);
    float a = hash21(i);
    float b = hash21(i + float2(1.0, 0.0));
    float c = hash21(i + float2(0.0, 1.0));
    float d = hash21(i + float2(1.0, 1.0));
    return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
}

float gyroid(float3 p) {
    return dot(sin(p), cos(p.yzx));
}

float sdBox(float3 p, float3 b) {
    float3 d = abs(p) - b;
    return length(max(d, 0.0)) + min(max(d.x, max(d.y, d.z)), 0.0);
}

float sdTorus(float3 p, float2 t) {
    float2 q = float2(length(p.xz) - t.x, p.y);
    return length(q) - t.y;
}

// Returns float2(signedDistance, materialId): 1=obsidian monolith, 2=molten core, 3=gold rings/shards
float2 mapScene(float3 p) {
    float3 q = p;
    q.y -= sin(uTime * 0.9) * 0.06;
    q.xz = rot2(q.xz, uTime * 0.44 + uTilt.x * 1.25);
    q.xy = rot2(q.xy, sin(uTime * 0.33) * 0.12 + uTilt.y * 0.60);

    // 1) Shattered twin-halved beveled obsidian monolith counter-twisting across molten chasm
    float splitGap = 0.085 + 0.025 * sin(uTime * 2.2);
    float3 qHalf = q;
    float sideSign = (q.y - 0.16 * q.x >= 0.0) ? 1.0 : -1.0;
    qHalf.y -= sideSign * splitGap * 0.55;
    qHalf.xz = rot2(qHalf.xz, sideSign * 0.15 * sin(uTime * 0.85));

    float taper = 1.0 - clamp(abs(qHalf.y) * 0.22, 0.0, 0.42);
    float steleBase = sdBox(qHalf, float3(0.44 * taper, 1.12, 0.25 * taper)) - 0.035;
    float octCut = (abs(qHalf.x) * 1.25 + abs(qHalf.y) * 0.48 + abs(qHalf.z) * 1.65 - 1.06) * 0.50;
    float monolith = max(steleBase, octCut);

    // Carve diagonal fracture plane slicing the monolith into levitating halves
    float slicePlane = abs(q.y - 0.16 * q.x - 0.04 * sin(q.z * 7.0 + uTime)) - splitGap;
    monolith = max(monolith, -slicePlane);

    // Micro gyroid lava veins carved into obsidian
    float g = gyroid(qHalf * 5.6 + float3(0.0, uTime * 0.45, 0.0));
    float crack = (1.0 - smoothstep(0.0, 0.07, abs(g))) * 0.022;
    monolith += crack;

    float2 res = float2(monolith, 1.0);

    // 2) Molten Plasma Singularity Core floating inside the cracked monolith chasm
    float corePulse = 0.21 + 0.028 * sin(uTime * 4.5 + gyroid(q * 7.0));
    float core = length(q) - corePulse;
    if (core < res.x) {
        res = float2(core, 2.0);
    }

    // 3) Twin interlocking broken camera-aperture / HyperGimbal gold rings
    float3 r1 = p;
    r1.y -= sin(uTime * 0.9) * 0.06;
    r1.xz = rot2(r1.xz, -uTime * 0.58 + uTilt.x * 0.9);
    r1.yz = rot2(r1.yz, 0.62 + uTilt.y * 0.5);
    float ring1 = sdTorus(r1, float2(0.92, 0.024));
    // Notch break in ring 1 to symbolize broken gimbal/SR
    ring1 = max(ring1, -(abs(r1.x) - 0.14));

    float3 r2 = p;
    r2.y -= sin(uTime * 0.9) * 0.06;
    r2.xy = rot2(r2.xy, uTime * 0.48 - uTilt.x * 0.7);
    r2.yz = rot2(r2.yz, -0.82 + uTilt.y * 0.4);
    float ring2 = sdTorus(r2, float2(0.76, 0.018));

    // Orbiting shattered obsidian-gold crystal shards (4-fold radial symmetry)
    float3 sp = p;
    sp.xz = rot2(sp.xz, uTime * 0.72 + uTilt.x);
    float ang = atan(sp.z, sp.x + 1e-6);
    float sector = 1.5707963; // pi / 2
    float cellAng = mod(ang + 0.5 * sector, sector) - 0.5 * sector;
    float rad = length(sp.xz);
    float3 shardP = float3(cos(cellAng) * rad - 0.98, sp.y - 0.24 * sin(uTime * 1.4 + floor(ang / sector) * 1.7), sin(cellAng) * rad);
    shardP.xy = rot2(shardP.xy, uTime * 1.1);
    float shard = (abs(shardP.x) + abs(shardP.y) * 0.65 + abs(shardP.z) - 0.11) * 0.62;

    float metalD = min(min(ring1, ring2), shard);
    if (metalD < res.x) {
        res = float2(metalD, 3.0);
    }
    return res;
}

float3 calcNormal(float3 p) {
    float e = 0.0022;
    float d0 = mapScene(p).x;
    return normalize(float3(
        mapScene(p + float3(e, 0.0, 0.0)).x - d0,
        mapScene(p + float3(0.0, e, 0.0)).x - d0,
        mapScene(p + float3(0.0, 0.0, e)).x - d0
    ));
}

float calcAO(float3 pos, float3 nor) {
    float occ = 0.0;
    float sca = 1.0;
    for (int i = 0; i < 4; i++) {
        float h = 0.03 + 0.08 * float(i);
        float d = mapScene(pos + h * nor).x;
        occ += (h - d) * sca;
        sca *= 0.72;
    }
    return clamp(1.0 - 2.2 * occ, 0.15, 1.0);
}

float3 shadeObject(float3 p, float3 rd, float matId) {
    float3 n = calcNormal(p);
    float3 v = -rd;
    float ao = calcAO(p, n);

    float3 lKey = normalize(float3(1.35 + uTilt.x * 1.6, 1.85 - uTilt.y, -1.75));
    float3 lRim = normalize(float3(-1.85, -0.35, -0.9));
    float3 lCore = normalize(-p + float3(0.0001));
    float coreDist = max(length(p), 0.15);

    float diffKey = max(dot(n, lKey), 0.0);
    float diffRim = max(dot(n, lRim), 0.0);
    float diffCore = max(dot(n, lCore), 0.0) / (coreDist * coreDist * 1.4 + 0.35);

    float3 hKey = normalize(lKey + v);
    float3 hRim = normalize(lRim + v);
    float specKey = pow(max(dot(n, hKey), 0.0001), 64.0);
    float specRim = pow(max(dot(n, hRim), 0.0001), 24.0);
    float fresnel = pow(clamp(1.0 - max(dot(n, v), 0.0), 0.0001, 1.0), 3.6);

    if (matId > 1.5 && matId < 2.5) {
        // Blazing blackbody molten plasma core
        float plasma = 0.5 + 0.5 * sin(gyroid(p * 12.0 - float3(0.0, uTime * 3.0, 0.0)) * 3.0);
        float3 coreCol = mix(float3(1.0, 0.08, 0.18), float3(1.0, 0.88, 0.42), plasma);
        coreCol += float3(1.0, 0.96, 0.82) * fresnel * 1.4;
        return coreCol * 1.85;
    }

    if (matId > 2.5) {
        // Burnished molten gold & crimson anodized titanium aperture rings & crystal shards
        float3 goldBase = float3(0.32, 0.21, 0.07);
        float3 col = goldBase * (0.25 + 0.95 * diffKey) * ao;
        col += float3(1.0, 0.84, 0.42) * specKey * 2.2;
        col += float3(1.0, 0.16, 0.30) * (diffRim * 0.65 + specRim * 1.15);
        col += float3(1.0, 0.72, 0.24) * fresnel * 1.35;
        col += float3(1.0, 0.18, 0.25) * diffCore * 0.55;
        return col;
    }

    // Obsidian monolith stone with glowing magma fracture veins
    float3 qp = p;
    qp.y -= sin(uTime * 0.9) * 0.06;
    qp.xz = rot2(qp.xz, uTime * 0.44 + uTilt.x * 1.25);
    float g = gyroid(qp * 5.6 + float3(0.0, uTime * 0.45, 0.0));
    float vein = 1.0 - smoothstep(0.0, 0.10, abs(g));
    float veinPulse = 0.62 + 0.38 * sin(uTime * 3.8 - qp.y * 5.5);

    // Chasm edge molten glow near y = 0.16*x
    float chasmDist = abs(qp.y - 0.16 * qp.x);
    float chasmGlow = exp(-chasmDist * 7.5);

    float3 stone = float3(0.045, 0.042, 0.060);
    float3 col = stone * (0.22 + 0.85 * diffKey) * ao;
    col += float3(0.95, 0.10, 0.24) * diffRim * 0.45 * ao;
    col += float3(1.00, 0.84, 0.45) * specKey * 1.65;
    col += float3(1.00, 0.18, 0.34) * specRim * 0.95;
    col += float3(1.00, 0.22, 0.34) * fresnel * 1.35;
    col += float3(1.00, 0.76, 0.24) * fresnel * fresnel * 1.05;
    col += mix(float3(1.0, 0.06, 0.18), float3(1.0, 0.84, 0.32), vein) * vein * 1.75 * veinPulse;
    col += float3(1.0, 0.34, 0.14) * chasmGlow * 0.95;
    col += float3(1.0, 0.18, 0.22) * diffCore * 0.60;
    return col;
}

float3 evalBackdrop(float2 uv, float2 heroCenter) {
    float3 col = float3(0.012, 0.010, 0.020);
    float2 d = uv - heroCenter;
    float r = length(d);
    float ang = atan(d.y, d.x + 1e-6);

    // Volumetric crepuscular god rays radiating from the fractured monolith core
    float ray1 = pow(max(0.5 + 0.5 * sin(ang * 9.0 + uTime * 0.55), 0.0001), 4.0);
    float ray2 = pow(max(0.5 + 0.5 * sin(ang * 15.0 - uTime * 0.38), 0.0001), 6.0);
    float shaft = (ray1 * 0.55 + ray2 * 0.45) * exp(-r * 1.95);

    // Swirling volumetric cathedral smoke/nebula
    float n1 = noise2(uv * 2.8 + float2(uTime * 0.12, -uTime * 0.18) + uTilt * 0.25);
    float n2 = noise2(uv * 6.0 - float2(uTime * 0.16, uTime * 0.10));
    float fog = n1 * 0.65 + n2 * 0.35;

    col += float3(0.45, 0.03, 0.09) * exp(-r * 1.9) * (0.55 + 0.65 * fog);
    col += float3(0.95, 0.18, 0.26) * shaft * 0.48;
    col += float3(1.00, 0.70, 0.20) * shaft * exp(-r * 2.6) * 0.65;
    return col;
}

half4 main(float2 fragCoord) {
    float2 res = max(uResolution, float2(1.0, 1.0));
    float minDim = min(res.x, res.y);
    float2 uv = (fragCoord - 0.5 * res) / minDim;
    float2 screenUv = fragCoord / res;

    // Hero monolith vertical anchor shifts to dead center in Fullscreen 3D Inspection Mode!
    float heroY = mix(-0.32, -0.02, uFullscreen);
    float2 heroCenter = float2(0.0, heroY);
    float3 col = evalBackdrop(uv, heroCenter);

    // Setup 3D perspective camera for monolith + reflective obsidian floor
    float2 camUv = uv - heroCenter;
    float camDist = mix(3.25, 2.75, uFullscreen);
    float3 ro = float3(uTilt.x * 0.32, 0.18 - uTilt.y * 0.22, -camDist);
    float3 rd = normalize(float3(camUv.x, -camUv.y - 0.04, 1.55));

    // Raymarch primary scene (monolith + plasma core + twin rings + orbiting shards)
    float t = 0.0;
    float glowRed = 0.0;
    float glowGold = 0.0;
    float hitMat = 0.0;
    float maxDist = 7.2;

    for (int i = 0; i < 36; i++) {
        float3 p = ro + rd * t;
        float2 m = mapScene(p);
        float d = m.x;
        glowRed += 0.011 / (0.042 + abs(d) * 2.6);
        if (m.y > 1.5) {
            glowGold += 0.014 / (0.035 + abs(d) * 3.2);
        }
        if (d < 0.0022) {
            hitMat = m.y;
            break;
        }
        if (t > maxDist) break;
        t += d * 0.86;
    }

    // Check planar intersection with mirror-reflective wet obsidian cathedral floor (y = -1.26)
    float floorY = -1.26;
    float floorHitT = -1.0;
    if (rd.y < -0.008) {
        float ft = (floorY - ro.y) / rd.y;
        if (ft > 0.0 && ft < 18.0 && (hitMat < 0.5 || ft < t)) {
            floorHitT = ft;
        }
    }

    // Add volumetric aura around monolith before surface overwrite
    col += float3(0.92, 0.08, 0.22) * min(glowRed * 0.055, 0.65);
    col += float3(1.00, 0.72, 0.22) * min(glowGold * 0.042, 0.55);

    if (floorHitT > 0.0) {
        float3 fp = ro + rd * floorHitT;
        float2 tileUv = fp.xz * 0.85 - float2(0.0, uTime * 0.85 + uScroll * 0.0025);
        float lx = 1.0 - smoothstep(0.0, 0.042, abs(fract(tileUv.x) - 0.5));
        float lz = 1.0 - smoothstep(0.0, 0.042, abs(fract(tileUv.y) - 0.5));
        float grid = max(lx, lz);
        float marble = noise2(fp.xz * 2.2 + float2(0.0, -uTime * 0.2));
        float distFade = exp(-floorHitT * 0.17);

        // Pulsing crimson/gold laser energy wave sweeping across floor tiles
        float waveZ = exp(-abs(fract(tileUv.y * 0.14 - uTime * 0.22) - 0.5) * 22.0);
        // Shockwave ripple on floor
        float floorRad = length(fp.xz);
        float ripple = exp(-abs(floorRad - fract(uTime * 0.35) * 5.5) * 8.0) * 0.5;

        // Real planar mirror reflection of monolith plasma core + monolith shadow on wet obsidian floor!
        float3 reflRd = reflect(rd, float3(0.0, 1.0, 0.0));
        float rt = 0.2;
        float reflGlow = 0.0;
        float reflHit = 0.0;
        for (int j = 0; j < 14; j++) {
            float3 rp = fp + reflRd * rt;
            float2 rm = mapScene(rp);
            reflGlow += 0.025 / (0.08 + abs(rm.x) * 2.4);
            if (rm.x < 0.02) {
                reflHit = rm.y;
                break;
            }
            if (rt > 6.5) break;
            rt += rm.x * 1.1;
        }

        float3 floorCol = float3(0.020, 0.017, 0.028) * (0.75 + 0.5 * marble);
        // Contact ambient shadow directly under floating monolith
        float underShadow = smoothstep(0.2, 1.45, floorRad);
        floorCol *= (0.35 + 0.65 * underShadow);

        // Molten reflection from monolith + plasma core onto wet floor
        float reflStrength = clamp(0.18 + 0.65 * pow(clamp(1.0 + rd.y, 0.0001, 1.0), 2.2), 0.0, 0.9);
        floorCol += float3(0.95, 0.12, 0.24) * min(reflGlow * 0.11, 0.85) * reflStrength;
        if (reflHit > 0.5) {
            float3 rCol = (reflHit > 1.5) ? float3(1.0, 0.76, 0.28) : float3(0.65, 0.12, 0.22);
            floorCol += rCol * 0.55 * reflStrength;
        }
        // Emissive floor laser grid & shockwave ripples
        floorCol += float3(0.92, 0.10, 0.22) * grid * 0.52;
        floorCol += float3(1.00, 0.76, 0.26) * grid * (waveZ * 0.95 + ripple);
        floorCol += float3(1.00, 0.18, 0.30) * ripple * 0.35;

        col = mix(col, floorCol, distFade);
    } else if (hitMat > 0.5) {
        float3 p = ro + rd * t;
        col = shadeObject(p, rd, hitMat);
    }

    // Dual-stage anamorphic cinema lens flare cutting horizontally across monolith core
    float fy = abs(camUv.y);
    float flareCore = exp(-fy * 58.0) * exp(-abs(camUv.x) * 1.85) * (0.72 + 0.28 * sin(uTime * 2.4));
    col += float3(1.0, 0.16, 0.28) * flareCore * 0.52;
    col += float3(1.0, 0.84, 0.36) * exp(-fy * 160.0) * exp(-abs(camUv.x) * 3.4) * 0.78;

    // Interactive radial crimson shockwave when user clicks condemned buttons
    if (uPulse > 0.001) {
        float ringR = (1.0 - uPulse) * 1.65;
        float ring = exp(-abs(length(uv) - ringR) * 24.0) * uPulse;
        col += float3(1.0, 0.06, 0.18) * ring * 1.65;
        col += float3(1.0, 0.74, 0.22) * exp(-abs(length(uv) - ringR * 0.88) * 32.0) * uPulse * 0.85;
        col += float3(0.45, 0.02, 0.05) * uPulse * 0.32;
    }

    // Edge chromatic dispersion tint + subtle forensic scanlines + OLED vignette + ACES filmic
    float edgeDist = length((screenUv - 0.5) * float2(1.18, 1.32));
    col.r += smoothstep(0.45, 1.15, edgeDist) * 0.045;
    col.b += smoothstep(0.55, 1.25, edgeDist) * 0.022;

    float scan = 0.968 + 0.032 * sin(fragCoord.y * 1.7 + uTime * 2.5);
    float grain = (hash21(fragCoord + fract(uTime) * 41.0) - 0.5) * 0.020;
    float vig = 1.0 - smoothstep(0.24, 1.38, edgeDist);
    col = col * scan * (0.44 + 0.56 * vig) + grain;

    col = max(col, float3(0.0));
    col = (col * (2.51 * col + 0.03)) / (col * (2.43 * col + 0.59) + 0.14);
    return half4(half3(clamp(col, 0.0, 1.0)), 1.0);
}
"""

    /**
     * Cracked Obsidian Titanium + Voronoi Glowing Lens-Fracture + Thin-Film Iridescent Foil Shader
     */
    const val HOLOGRAPHIC_FRACTURE_PLAQUE_AGSL = """
uniform float2 uResolution;
uniform float uTime;
uniform float2 uTilt;

float2 hash22(float2 p) {
    float3 p3 = fract(float3(p.xyx) * float3(0.1031, 0.1030, 0.0973));
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.xx + p3.yz) * p3.zy);
}

// Voronoi edge distance for procedural shattered-glass / cracked-lens fractures
float voronoiEdge(float2 x) {
    float2 n = floor(x);
    float2 f = fract(x);
    float md = 8.0;
    float md2 = 8.0;
    for (int j = -1; j <= 1; j++) {
        for (int i = -1; i <= 1; i++) {
            float2 g = float2(float(i), float(j));
            float2 o = hash22(n + g);
            o = 0.5 + 0.36 * sin(o * 6.2831 + 0.25);
            float2 r = g + o - f;
            float d = dot(r, r);
            if (d < md) {
                md2 = md;
                md = d;
            } else if (d < md2) {
                md2 = d;
            }
        }
    }
    return sqrt(max(md2, 0.0)) - sqrt(max(md, 0.0));
}

half4 main(float2 fragCoord) {
    float2 res = max(uResolution, float2(1.0, 1.0));
    float2 uv = fragCoord / res;

    // Fine anisotropic brushed dark obsidian titanium grain
    float brush = hash22(float2(floor(fragCoord.x * 0.16), floor(fragCoord.y * 1.15))).x;
    float3 metal = float3(0.050, 0.046, 0.064) + brush * 0.026;

    // Procedural Voronoi shattered crystal cracks pulsing with molten crimson-gold light
    float vEdge = voronoiEdge(uv * float2(6.5, 3.6) + float2(0.4, 0.2));
    float crackLine = 1.0 - smoothstep(0.0, 0.045, vEdge);
    float crackPulse = 0.55 + 0.45 * sin(uTime * 2.6 + uv.x * 5.0 - uv.y * 3.0);

    // Thin-film iridescent diffraction sheen reacting live to phone tilt
    float phase = (uv.x * 1.1 + uv.y * 0.55) * 4.2 + uTilt.x * 2.2 - uTime * 0.85;
    float3 irid = 0.5 + 0.5 * cos(phase + float3(0.0, 1.35, 2.55));
    float diag = uv.x * 0.85 + uv.y * 0.45 - fract(uTime * 0.16) * 2.5 + 0.75 - uTilt.x * 0.38;
    float sheen = exp(-diag * diag * 15.0);

    // Beveled metallic crimson-gold rim glow
    float edge = min(min(uv.x, 1.0 - uv.x) * res.x, min(uv.y, 1.0 - uv.y) * res.y);
    float rim = 1.0 - smoothstep(0.0, 4.0, edge);
    float innerGlow = exp(-edge * 0.07) * 0.26;

    float3 col = metal;
    col += mix(float3(1.0, 0.76, 0.26), irid, 0.38) * sheen * 0.36;
    col += mix(float3(1.0, 0.08, 0.22), float3(1.0, 0.80, 0.28), uv.x) * crackLine * 0.38 * crackPulse;
    col += mix(float3(1.0, 0.12, 0.26), float3(1.0, 0.80, 0.26), uv.x) * (rim * 0.95 + innerGlow);

    return half4(half3(clamp(col, 0.0, 1.0)), 0.95);
}
"""

    /**
     * LIVE INTERACTIVE SPLIT-SCREEN GPU PROOF SHADER:
     *  - Right of uSplit: Razor-sharp true 4K Siemens star + micro-grid + smooth 10-bit sunset ramp
     *  - Left of uSplit:  Exact simulation of GEMINI 4 NEON's actual shader (4x digital crop ->
     *                     bilinear blur -> ugly 5-tap Laplacian overshoot halo -> 8-bit rgba8 banding!)
     */
    const val PIXEL_FRAUD_COMPARE_AGSL = """
uniform float2 uResolution;
uniform float uTime;
uniform float uSplit;

float3 evalTrueHighResScene(float2 p) {
    // Rotating high-frequency optical Siemens Star resolution target + concentric MTF rings
    float r = length(p);
    float ang = atan(p.y, p.x + 1e-6) + uTime * 0.28;
    float spokes = 0.5 + 0.5 * cos(ang * 36.0);
    float starMask = (1.0 - smoothstep(0.32, 0.34, r)) * smoothstep(0.025, 0.04, r);
    float rings = 0.5 + 0.5 * cos(r * 95.0 - uTime * 2.0);
    float fineGrid = max(
        1.0 - smoothstep(0.0, 0.08, abs(fract(p.x * 22.0) - 0.5)),
        1.0 - smoothstep(0.0, 0.08, abs(fract(p.y * 22.0) - 0.5))
    );

    // Smooth 10-bit cinema gradient background to expose 8-bit banding on the left!
    float3 bg = mix(float3(0.04, 0.06, 0.12), float3(0.72, 0.22, 0.14), clamp(p.y + 0.55, 0.0, 1.0));
    bg = mix(bg, float3(0.95, 0.72, 0.24), clamp((p.x + 0.7) * 0.45, 0.0, 0.55));

    float3 targetCol = mix(float3(0.06, 0.07, 0.10), float3(0.98, 0.95, 0.88), spokes);
    float3 ringCol = mix(float3(0.10, 0.12, 0.16), float3(1.0, 0.78, 0.26), rings);

    float3 col = bg + fineGrid * float3(0.14, 0.22, 0.32);
    col = mix(col, targetCol, starMask);
    float outerRing = (1.0 - smoothstep(0.41, 0.43, r)) * smoothstep(0.35, 0.37, r);
    col = mix(col, ringCol, outerRing * 0.85);
    return col;
}

float3 sampleLowResBilinear(float2 p) {
    // Simulates 4x SR digital crop (sampling a coarse low-res sensor grid bilinearly)
    float gridScale = 28.0;
    float2 g = p * gridScale;
    float2 i0 = floor(g);
    float2 f = fract(g);
    float3 c00 = evalTrueHighResScene((i0 + float2(0.0, 0.0)) / gridScale);
    float3 c10 = evalTrueHighResScene((i0 + float2(1.0, 0.0)) / gridScale);
    float3 c01 = evalTrueHighResScene((i0 + float2(0.0, 1.0)) / gridScale);
    float3 c11 = evalTrueHighResScene((i0 + float2(1.0, 1.0)) / gridScale);
    return mix(mix(c00, c10, f.x), mix(c01, c11, f.x), f.y);
}

half4 main(float2 fragCoord) {
    float2 res = max(uResolution, float2(1.0, 1.0));
    float2 screenUv = fragCoord / res;
    float2 p = (fragCoord - 0.5 * res) / min(res.x, res.y);

    float3 col;
    if (screenUv.x < uSplit) {
        // LEFT: Actual GEMINI 4 NEON bista_isp_yuv.comp algorithm!
        // 1) Coarse bilinear crop upscale + 2) 5-tap Laplacian halo + 3) Static ghosting smear + 4) Quantized banding
        float d = 1.0 / 28.0;
        float3 cC = sampleLowResBilinear(p);
        float3 cN = sampleLowResBilinear(p + float2(0.0, -d));
        float3 cS = sampleLowResBilinear(p + float2(0.0,  d));
        float3 cW = sampleLowResBilinear(p + float2(-d, 0.0));
        float3 cE = sampleLowResBilinear(p + float2( d, 0.0));
        float3 lap = cC - 0.25 * (cN + cS + cW + cE);
        float3 fakeSr = clamp(cC + 0.65 * lap, 0.0, 1.0);

        // Unwarped same-outUv temporal ghosting trail from previous rotation angle
        float3 ghost = sampleLowResBilinear(p + float2(0.018 * sin(uTime * 2.0), 0.012));
        fakeSr = mix(fakeSr, ghost, 0.36);

        // Exaggerated 8-bit quantization contour visualization (rgba8 truncation)
        fakeSr = floor(fakeSr * 14.0 + 0.5) / 14.0;
        // Subtle crimson fraud tint
        col = mix(fakeSr, fakeSr * float3(1.12, 0.88, 0.90), 0.35);
    } else {
        // RIGHT: True high-frequency 4K 10-bit optical detail (what was falsely advertised!)
        col = evalTrueHighResScene(p);
    }

    // Glowing molten-gold & crimson vertical split laser divider
    float splitDist = abs(screenUv.x - uSplit) * res.x;
    float laserGlow = exp(-splitDist * 0.22);
    float laserCore = 1.0 - smoothstep(0.0, 2.2, splitDist);
    col += float3(1.0, 0.12, 0.26) * laserGlow * 0.85;
    col = mix(col, float3(1.0, 0.92, 0.65), laserCore);

    return half4(half3(clamp(col, 0.0, 1.0)), 1.0);
}
"""
}
