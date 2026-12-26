#define MAX_LIGHTS 64
#define MAX_BODIES 16
const ivec3 GRID = ivec3(256, 64, 256);

uniform int uScale;
uniform usampler3D uVoxels;
uniform vec3 uGridOrigin;
uniform ivec3 uGridOffset;
uniform float uCloudY;
uniform float uReach;
uvec3 voxel(ivec3 cell) {
    return texelFetch(uVoxels, (cell + uGridOffset) & (GRID - 1), 0).rgb;
}
uniform float uPack;
uniform float uHandCut;

uniform int uLightCount;
uniform vec4 uPos[MAX_LIGHTS];
uniform vec4 uColor[MAX_LIGHTS];
uniform vec4 uDir[MAX_LIGHTS];

uniform int uBodyCount;
#define MAX_BOXES 96
uniform vec4 uSphere[MAX_BODIES];
uniform vec3 uRange[MAX_BODIES];
uniform vec4 uBox[MAX_BOXES * 3];

// Единственный фонарь: за пределами конуса не восстанавливаем нормали,
// не читаем карту материалов и не трассируем поверхностный свет.
bool outsideBeam(vec3 p) {
    if (uLightCount != 1 || uColor[0].a <= 0.0) return false;
    vec3 ray = p - uPos[0].xyz;
    float len = length(ray);
    return len > uPos[0].w + 0.1 || dot(ray, uDir[0].xyz) + 0.10 < len * cos(0.57 * uColor[0].a);
}

float hash(vec2 p) { return fract(52.9829189 * fract(dot(p, vec2(0.06711056, 0.00583715)))); }

uniform usampler2D uShapes;
const vec3 GLASS[16] = vec3[](
    vec3(1.00, 1.00, 1.00), vec3(1.00, 0.55, 0.15), vec3(0.85, 0.35, 0.90), vec3(0.45, 0.70, 1.00),
    vec3(1.00, 0.92, 0.25), vec3(0.55, 0.95, 0.20), vec3(1.00, 0.55, 0.70), vec3(0.40, 0.40, 0.40),
    vec3(0.65, 0.65, 0.65), vec3(0.20, 0.75, 0.80), vec3(0.60, 0.25, 0.90), vec3(0.22, 0.30, 0.95),
    vec3(0.60, 0.40, 0.22), vec3(0.40, 0.70, 0.18), vec3(0.95, 0.18, 0.15), vec3(0.12, 0.12, 0.12));

bool inGrid(ivec3 c) {
    return all(greaterThanEqual(c, ivec3(0))) && all(lessThan(c, GRID));
}

bool hitShape(int id, vec3 o, vec3 d) {
    int count = int(texelFetch(uShapes, ivec2(0, id), 0).r);
    for (int k = 0; k < count; k++) {
        vec3 lo = vec3(texelFetch(uShapes, ivec2(1 + k * 2, id), 0).rgb) / 16.0;
        vec3 hi = vec3(texelFetch(uShapes, ivec2(2 + k * 2, id), 0).rgb) / 16.0;
        vec3 t1 = (lo - o) / d, t2 = (hi - o) / d;
        vec3 a = min(t1, t2), b = max(t1, t2);
        float tn = max(max(a.x, a.y), a.z), tf = min(min(b.x, b.y), b.z);
        if (tn <= tf && tf > 0.0 && tn < 1.0) return true;
    }
    return false;
}

vec3 blockShadow(vec3 from, vec3 to) {
    vec3 a = from - uGridOrigin;
    vec3 d = to - from;
    bvec3 parallel = lessThan(abs(d), vec3(1e-7));
    d = mix(d, vec3(1e-7), parallel);
    ivec3 cell = ivec3(floor(a));
    ivec3 last = ivec3(floor(to - uGridOrigin));
    ivec3 stp = ivec3(sign(d));
    vec3 delta = abs(1.0 / d);
    vec3 side = (vec3(stp) * (vec3(cell) - a) + vec3(stp) * 0.5 + 0.5) * delta;
    side = mix(side, vec3(2.0), parallel);
    vec3 passed = vec3(1.0);
    uint glass = 0u;
    for (int i = 0; i < 64; i++) {
        uint tint = 0u;
        if (inGrid(cell) && min(side.x, min(side.y, side.z)) > 0.0) {
            uvec3 v = voxel(cell);
            if (v.r != 0u) {
                tint = v.b & 31u;
                bool hit = v.r == 1u ? i > 0 && (cell != last || tint != 0u)
                                     : hitShape(int(v.r), a - vec3(cell), d);
                if (hit) {
                    if (tint == 0u) return vec3(0.0);
                    if (tint != glass) passed *= GLASS[int(tint) - 1];
                } else {
                    tint = 0u;
                }
            }
        }
        glass = tint;
        if (cell == last) break;
        float edge = min(side.x, min(side.y, side.z));
        if (edge >= 1.0) break;
        // На ребре или углу переходим сразу по всем совпавшим осям.
        ivec3 move = ivec3(lessThanEqual(side, vec3(edge)));
        cell += move * stp;
        side += vec3(move) * delta;
    }
    return passed;
}

vec3 areaShadow(vec3 from, vec3 lp, float radius, int samples) {
    vec3 dir = lp - from;
    float len2 = dot(dir, dir);
    if (len2 < 1e-8) return vec3(1.0);
    dir *= inversesqrt(len2);
    vec3 a = normalize(cross(dir, abs(dir.y) < 0.9 ? vec3(0, 1, 0) : vec3(1, 0, 0)));
    vec3 b = cross(dir, a);
    vec3 r0 = blockShadow(from, lp + a * radius), r1 = blockShadow(from, lp - a * radius);
    vec3 r2 = blockShadow(from, lp + b * radius), r3 = blockShadow(from, lp - b * radius);
    vec3 spread = max(max(r0, r1), max(r2, r3)) - min(min(r0, r1), min(r2, r3));
    if (max(spread.r, max(spread.g, spread.b)) < 0.01) return r0;
    vec3 v = vec3(0.0);
    for (int k = 0; k < samples; k++) {
        float r = sqrt((float(k) + 0.5) / float(samples)) * radius;
        float t = float(k) * 2.39996;
        v += blockShadow(from, lp + (a * cos(t) + b * sin(t)) * r);
    }
    return v / float(samples);
}

uniform sampler2D uMobDepth;
uniform ivec2 uShadowIndex;
uniform mat4 uShadowVP[7];

// Маска совпадения с видимой кожей. Сравнение по глубине отделяет
// одежду от кровати и стены даже в одной и той же ячейке мира.
bool visibleSkin(ivec2 c, float depth, float dist) {
    if (uShadowIndex.x == 0 || dist > 28.0) return false;
    vec2 uv = (vec2(c) + 0.5) / vec2(textureSize(uDepth, 0));
    ivec2 at = ivec2(1024, 0) + ivec2(uv * vec2(512.0, 1024.0));
    float skin = texelFetch(uMobDepth, at, 0).r;
    float eps = (1.0 - depth) * (0.008 + 0.009 / max(1.0, dist)) + 0.0000003;
    return skin < 1.0 && abs(skin - depth) <= eps;
}

float skinVisibility(vec3 surf, vec3 lp, bool spot, bool volume, bool onSkin) {
    vec3 ray = surf - lp;
    float dist = length(ray);
    if (dist < 0.045) return 1.0;
    int face = 0;
    int size = 1024;
    ivec2 tile = ivec2(0);
    if (!spot) {
        vec3 a = abs(ray);
        int k = a.x > a.y && a.x > a.z ? 0 : (a.y > a.z ? 1 : 2);
        int i = k * 2 + (ray[k] > 0.0 ? 0 : 1);
        face = i + 1;
        size = 512;
        tile = ivec2(i % 3, 2 + i / 3) * size;
    }
    // Смещение вдоль луча подавляет самозатенение без сдвига силуэта.
    // Увеличенный допуск действует только на видимой части самой модели.
    // На земле и стенах тень по альфе остаётся на прежнем месте.
    float bias = onSkin ? 0.045 + 0.004 * dist : 0.012 + 0.0025 * dist;
    vec3 biased = surf - ray * min(0.35, bias / dist);
    vec4 clip = uShadowVP[face] * vec4(biased, 1.0);
    if (clip.w <= 0.0) return 1.0;
    vec3 uvz = clip.xyz / clip.w * 0.5 + 0.5;
    if (any(lessThan(uvz, vec3(0.0))) || any(greaterThan(uvz, vec3(1.0)))) return 1.0;
    vec2 uv = uvz.xy * float(size) - 0.5;
    if (volume) return step(uvz.z, texelFetch(uMobDepth, tile + clamp(ivec2(uv + 0.5), ivec2(0), ivec2(size-1)), 0).r);
    ivec2 a = ivec2(floor(uv));
    ivec2 b = tile + min(a + 1, ivec2(size - 1));
    a = tile + max(a, ivec2(0));
    vec4 depths = vec4(texelFetch(uMobDepth, a, 0).r, texelFetch(uMobDepth, ivec2(b.x,a.y), 0).r,
                       texelFetch(uMobDepth, ivec2(a.x,b.y), 0).r, texelFetch(uMobDepth, b, 0).r);
    // Для почти совпадающих глубин одежды и кожи смягчаем сравнение.
    // Переводим допуск в глубину перспективной карты (near = 0.035).
    // Дальний силуэт по-прежнему определяется альфой текстуры моба.
    float tolerance = (onSkin ? 0.035 + 0.003 * dist : 0.012 + 0.0015 * dist) * 0.035 / max(clip.w * clip.w, 1e-6);
    vec4 v = smoothstep(vec4(uvz.z - tolerance), vec4(uvz.z), depths);
    vec2 f = fract(uv);
    return mix(mix(v.x, v.y, f.x), mix(v.z, v.w, f.x), f.y);
}

float bodyShadow(vec3 surf, vec3 from, vec3 lp, int owner, int index, bool volume, float materialId) {
    bool spot = index + 1 == uShadowIndex.x;
    bool mapped = spot || index + 1 == uShadowIndex.y;
    bool onSkin = materialId == 8.0;
    vec3 receiver = onSkin || materialId == 0.0 ? surf : mix(surf, from, 0.6);
    float vis = mapped ? skinVisibility(receiver, lp, spot, volume, onSkin) : 1.0;
    if (vis <= 0.0 || uBodyCount == 0 || (uBodyCount == 1 && owner == 0)) return vis;
    vec3 d = lp - from;
    float len = length(d);
    for (int i = 0; i < uBodyCount; i++) {
        if (i == owner || uRange[i].y == 0.0 || (mapped && uRange[i].x < 0.0)) continue;
        vec3 c = uSphere[i].xyz;
        float t = clamp(dot(c - from, d) / max(len * len, 1e-4), 0.0, 1.0);
        vec3 off = from + d * t - c;
        if (dot(off, off) > uSphere[i].w * uSphere[i].w) continue;
        int first = int(uRange[i].x < 0.0 ? -1.0 - uRange[i].x : uRange[i].x), count = int(uRange[i].y);
        float body = 1.0;
        for (int b = first; b < first + count; b++) {
            vec4 r0 = uBox[b * 3], r1 = uBox[b * 3 + 1], r2 = uBox[b * 3 + 2];
            vec3 q = vec3(dot(r0.xyz, surf) + r0.w, dot(r1.xyz, surf) + r1.w, dot(r2.xyz, surf) + r2.w);
            vec3 margin = (0.02 + 0.002 * length(surf)) * vec3(length(r0.xyz), length(r1.xyz), length(r2.xyz));
            if (surf.y > uRange[i].z + 0.02 && all(lessThanEqual(abs(q), 1.0 + margin))) { body = 1.0; break; }
            vec3 o = vec3(dot(r0.xyz, from) + r0.w, dot(r1.xyz, from) + r1.w, dot(r2.xyz, from) + r2.w);
            vec3 v = vec3(dot(r0.xyz, d), dot(r1.xyz, d), dot(r2.xyz, d));
            v = mix(v, vec3(1e-5), vec3(lessThan(abs(v), vec3(1e-5))));
            vec3 t1 = (-1.0 - o) / v, t2 = (1.0 - o) / v;
            vec3 lo = min(t1, t2), hi = max(t1, t2);
            float tn = max(max(lo.x, lo.y), max(lo.z, 0.0));
            float tf = min(min(hi.x, hi.y), min(hi.z, 1.0));
            float soft = 0.012 + 0.03 * tn * len;
            body = min(body, 1.0 - smoothstep(-soft, soft, (tf - tn) * len));
        }
        vis = min(vis, body);
        if (vis <= 0.0) return 0.0;
    }
    return vis;
}

float beam(float cosA, float zoom) {
    float a = acos(clamp(cosA, -1.0, 1.0)) / zoom;
    float center = a / 0.105;
    float hot = exp(-center * center);
    float corona = 0.34 * (1.0 - smoothstep(0.19, 0.29, a));
    float offset = (a - 0.215) / 0.022;
    float ring = 0.10 * exp(-offset * offset);
    float spill = 0.085 * (1.0 - smoothstep(0.36, 0.56, a));
    return hot + corona + ring + spill;
}

float attenuation(float dist, float range) {
    float q = dist / range;
    float window = clamp(1.0 - q * q * q * q, 0.0, 1.0);
    return window * window / (1.0 + 0.09 * dist * dist);
}

const float GRASS_FACE = 9.0;
const float FLOWER_FACE = 13.0;
bool plantSurface(float face) { return face == 7.0 || face == GRASS_FACE || face == FLOWER_FACE; }

// У травы и цветов свой цвет, но общая логика освещения видимых стеблей.
float plantFace(uint flags) {
    uint type = flags & 31u;
    if (type == 1u) return GRASS_FACE;
    if (type == 3u) return FLOWER_FACE;
    return 7.0;
}

float plantAt(vec3 p, vec3 view) {
    ivec3 own = ivec3(floor(p + view * 0.01 - uGridOrigin));
    if (!inGrid(own)) return 0.0;
    uvec3 v = voxel(own);
    if ((v.b & 32u) != 0u) return plantFace(v.b);
    if (v.r != 0u) return 0.0;
    for (int k = 0; k < 4; k++) {
        vec3 off = vec3((k & 1) == 0 ? -0.27 : 0.27, 0.0, (k & 2) == 0 ? -0.27 : 0.27);
        ivec3 c = ivec3(floor(p + off - uGridOrigin));
        if (c == own || !inGrid(c)) continue;
        uint flags = voxel(c).b;
        if ((flags & 32u) != 0u) return plantFace(flags);
    }
    return 0.0;
}

// Одинаковая классификация на обоих разрешениях, даже за 14 блоками.
// У перекрещенных травинок нет надёжной нормали из соседних пикселей глубины.
float material(ivec2 c, float depth, inout vec3 p, vec3 view, out vec3 n) {
    // TAA сдвигает луч относительно сетки мира. При скользящем угле даже
    // небольшая ошибка высоты раньше превращала целую грань дёрна в травинку.
    // Сначала проверяем реальные границы полных кубов со стороны камеры.
    vec3 g = p - uGridOrigin;
    vec3 gap = g - floor(g + 0.5);
    float dist = length(p);
    float eps = uPack > 0.5 ? packFaceTolerance(dist) : clamp(0.0015 + dist * 0.00012, 0.002, 0.038);
    vec3 incidence = abs(view);
    int axis = -1;
    float best = 1e5;
    for (int k = 0; k < 3; ++k) {
        if (abs(gap[k]) > eps || incidence[k] < 0.002) continue;
        vec3 behind = g;
        float stepDir = sign(view[k]);
        behind[k] += stepDir * 0.05 - gap[k];
        ivec3 cell = ivec3(floor(behind));
        if (!inGrid(cell) || voxel(cell).r != 1u) continue;
        // Не принимаем внутренний шов между двумя соседними блоками за видимую грань.
        cell[k] -= int(stepDir);
        if (inGrid(cell)) {
            uvec3 front = voxel(cell);
            if (front.r == 1u && (front.b & 31u) == 0u) continue;
        }
        float error = (abs(gap[k]) + 0.0001) / incidence[k];
        if (error < best) { best = error; axis = k; }
    }
    if (axis >= 0) {
        p[axis] -= gap[axis];
        n = vec3(0.0);
        n[axis] = -sign(view[axis]);
        return float(axis * 2 + (n[axis] > 0.0 ? 1 : 2));
    }
    if (visibleSkin(c, depth, dist)) {
        // У наклонной руки и горизонтальной кровати разные нормали.
        // Не привязываем вершины моба к шагу модели блока в 1/16.
        n = surface(c, depth, p, false);
        if (dot(n, n) < 0.5) n = -view;
        return 8.0;
    }
    float leaf = plantAt(p, view);
    if (leaf > 0.0) {
        n = -view;
        return leaf;
    }
    ivec3 cell = ivec3(floor(g + view * 0.01));
    bool blockModel = inGrid(cell) && voxel(cell).r != 0u;
    n = surface(c, depth, p, blockModel);
    // В воздухе может находиться житель. Не подмешиваем к нему текстуру
    // блока и не интерполируем освещение с соседней гранью кровати.
    if (!blockModel) return 0.0;
    for (int k = 0; k < 3; k++) if (abs(n[k]) == 1.0) return float(k * 2 + (n[k] > 0.0 ? 1 : 2));
    return 0.0;
}

bool cloud(vec3 p) {
    if (!(p.y >= uCloudY - 0.5 && p.y <= uCloudY + 5.0)) return false;
    // В горах настоящие блоки могут находиться на высоте облаков.
    ivec3 cell = ivec3(floor(p + normalize(p) * 0.02 - uGridOrigin));
    if (!inGrid(cell)) return true;
    uvec3 v = voxel(cell);
    return v.r == 0u && v.b == 0u;
}

// При активном шейдерпаке яркость перекрытия определяет самый сильный
// видимый источник. Цвета плавно переходят друг в друга на границе пятен.
float overlapWeight(vec3 radiance, inout float strongest) {
    float y = dot(radiance, LUMA);
    strongest = max(strongest, y);
    return y * y;
}

float overlapScale(vec3 weighted, float strongest) {
    return strongest / max(dot(weighted, LUMA), 1e-20);
}

// Нулевая метка — зажигалка. Без шейдерпака корректируем её цвет
// как у других тёплых источников, сохраняя собственную дальность и тени.
bool usesLampColor(float tag) {
    return tag < 0.0 || (tag == 0.0 && uPack < 0.5);
}

// Тот же расчёт для одиночных пикселей, которые не попали в половинное разрешение.
vec4 directLight(vec3 p, vec3 n, float face, vec3 view, float sceneDist, bool detail, out float lampPower) {
    lampPower = 0.0;
    bool plant = plantSurface(face);
    float soft = plant ? 1.0 : 0.0;
    float flatK = smoothstep(14.0, 24.0, sceneDist);
    float cover = 0.0;
    vec3 surf = p;
    vec3 start = soft > 0.0 ? p - view * 0.04 : p + n * (0.04 + sceneDist * 0.003);
    if (flatK > 0.5 && (plant || face == 0.0)) start = p - view * (0.06 + sceneDist * 0.004);
    vec3 light = vec3(0.0);
    bool limitOverlap = uPack > 0.5 && uLightCount > 1;
    float strongest = 0.0;
    for (int i = 0; i < uLightCount; i++) {
        vec3 lp = uPos[i].xyz;
        vec3 L = lp - p;
        float dist = length(L);
        if (dist >= uPos[i].w || dist < 1e-5) continue;
        L /= dist;
        bool fixedLamp = uColor[i].a < 0.0;
        if (uColor[i].a < 0.0 && uColor[i].a > -1.5) {
            float q = dist / uPos[i].w;
            cover += -uColor[i].a * clamp((1.0 - q) * 4.0, 0.0, 1.0);
        }
        float e;
        bool spot = uColor[i].a > 0.0;
        if (spot) {
            float cs = dot(-L, uDir[i].xyz);
            if (cs < cos(0.57 * uColor[i].a)) continue;
            float q = dist / uPos[i].w;
            float w = clamp(1.0 - q * q * q * q, 0.0, 1.0);
            e = w * w / (1.0 + 0.014 * dist * dist) * beam(cs, uColor[i].a) * 7.0;
            float reach = min(uPos[i].w, 34.0);
            e *= 1.0 - smoothstep(reach * 0.55, reach, dist);
        } else if (fixedLamp) {
            float q = dist / uPos[i].w;
            float w = clamp(1.0 - q * q * q * q, 0.0, 1.0);
            e = w * w * 1.5 / (1.0 + 0.17 * dist * dist);
            // HELD (-3): стена обычно дальше от руки, чем от поставленного факела.
            // Компенсация только в пределах досягаемости. Радиус и свет в упор прежние.
            if (uColor[i].a < -2.5) {
                float hand = smoothstep(0.6, 3.2, dist) * (1.0 - smoothstep(4.5, 8.0, dist));
                e *= 1.0 + 0.65 * hand;
            }
        } else e = attenuation(dist, uPos[i].w);
        float diff = spot ? max(dot(n, L), 0.0) : clamp(dot(n, L) * 0.95 + 0.05, 0.0, 1.0);
        diff = mix(diff, 0.75, max(flatK, soft));
        e *= diff;
        if (e < 0.002) continue;
        vec3 vis;
        if (detail) {
            vis = plant || fixedLamp ? blockShadow(start, lp)
                    : areaShadow(start, lp, spot ? 0.055 : 0.085, 6);
        } else if (fixedLamp) {
            float strength = e * max(uColor[i].r, max(uColor[i].g, uColor[i].b));
            if (strength < 0.008) continue;
            vis = strength > 0.07 && dot(lp, lp) < 600.0 ? areaShadow(start, lp, 0.11, 10) : blockShadow(start, lp);
        } else {
            vis = areaShadow(start, lp, spot ? 0.055 : 0.085, uPack > 0.5 ? 12 : 24);
        }
        if (max(vis.r, max(vis.g, vis.b)) > 0.0) vis *= bodyShadow(surf, start, lp, int(uDir[i].w), i, false, face);
        float far = smoothstep(3.0, 14.0, dist);
        if (uPack < 0.5 && !detail && !fixedLamp && vis.g < 1.0 && far > 0.0) {
            vec3 probe = p + n * 1.1;
            if (blockShadow(start, probe).g > 0.5)
                vis += (1.0 - vis) * 0.05 * far * areaShadow(probe, lp, 0.6, 24);
        }
        float boost = uPack > 0.5 && !spot ? (fixedLamp ? 0.8 : 1.5) : 1.0;
        vec3 radiance = uColor[i].rgb * vis * e * boost;
        if (limitOverlap) radiance *= overlapWeight(radiance, strongest);
        light += radiance;
        if (usesLampColor(uColor[i].a)) lampPower += dot(radiance, LUMA);
    }
    if (limitOverlap) {
        float scale = overlapScale(light, strongest);
        light *= scale;
        lampPower *= scale;
    }
    return vec4(light, clamp(cover, 0.0, 1.0));
}

// В свободной дробной части кода материала передаём долю ламп.
// Целая часть и альфа освещения (подавление блочного света) не меняются.
float lampFraction(float power, vec3 total) {
    return clamp(power / max(dot(total, LUMA), 0.0001), 0.0, 1.0);
}
