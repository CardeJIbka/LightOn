#version 150
uniform sampler2D uDepth;
uniform mat4 uInvViewProj;
uniform vec3 uCamFract;

float depthAt(ivec2 c) {
    return texelFetch(uDepth, clamp(c, ivec2(0), textureSize(uDepth, 0) - 1), 0).r;
}

vec3 posAt(ivec2 c, float d) {
    vec2 t = (vec2(c) + 0.5) / vec2(textureSize(uDepth, 0));
    vec4 h = uInvViewProj * vec4(t * 2.0 - 1.0, d * 2.0 - 1.0, 1.0);
    return h.xyz / max(h.w, 1e-7);
}

vec3 sideStep(ivec2 c, ivec2 axis, float d0, vec3 p) {
    float l1 = depthAt(c - axis), l2 = depthAt(c - axis * 2);
    float r1 = depthAt(c + axis), r2 = depthAt(c + axis * 2);
    if (any(lessThan(c - axis, ivec2(0)))) return posAt(c + axis, r1) - p;
    if (any(greaterThanEqual(c + axis, textureSize(uDepth, 0)))) return p - posAt(c - axis, l1);
    // На краю травинки сосед за ней может быть на десятки блоков дальше.
    float tol = max(3e-7, (1.0 - d0) * 0.015);
    if (abs(l1 - d0) > tol && abs(r1 - d0) < tol) return posAt(c + axis, r1) - p;
    if (abs(r1 - d0) > tol && abs(l1 - d0) < tol) return p - posAt(c - axis, l1);
    return abs(2.0 * l1 - l2 - d0) < abs(2.0 * r1 - r2 - d0) ? p - posAt(c - axis, l1) : posAt(c + axis, r1) - p;
}

vec3 surface(ivec2 c, float d0, inout vec3 p, bool blockModel) {
    vec3 n = cross(sideStep(c, ivec2(1, 0), d0, p), sideStep(c, ivec2(0, 1), d0, p));
    n *= inversesqrt(max(dot(n, n), 1e-24));
    if (dot(n, p) > 0.0) n = -n;
    vec3 an = abs(n);
    int ax = an.x > an.y && an.x > an.z ? 0 : (an.y > an.z ? 1 : 2);
    // К сетке 1/16 привязываем только параллельные осям грани блоков.
    // На наклонной одежде привязка образует повторяющиеся полосы глубины.
    if (blockModel && an[ax] > 0.9995) {
        vec3 axis = vec3(0.0);
        axis[ax] = sign(n[ax]);
        n = axis;
        float world = p[ax] + uCamFract[ax];
        float snapped = floor(world * 16.0 + 0.5) / 16.0;
        if (abs(snapped - world) < 0.008 + length(p) * 0.002) p[ax] = snapped - uCamFract[ax];
    }
    return n;
}

vec3 toneLight(vec3 albedo, vec3 light) {
    vec3 lit = albedo * 1.7 * (1.0 - exp(-max(light, vec3(0.0)) * 1.1));
    return mix(lit, 0.7 + 0.3 * (1.0 - exp(-(lit - 0.7) / 0.3)), greaterThan(lit, vec3(0.7)));
}

const vec3 LUMA = vec3(0.2126, 0.7152, 0.0722);

float peakChannel(vec3 c) {
    return max(c.r, max(c.g, c.b));
}

// Один оттенок источника независимо от расстояния, мерцания и усиления
// света в руках. Мягкая коррекция насыщенности едина для обоих вариантов.
vec3 lampColor(vec3 materialRGB, vec3 light) {
    vec3 hue = light / max(peakChannel(light), 0.0001);
    vec3 color = materialRGB * hue * (1.0 + 0.42 * (1.0 - hue));
    return mix(color, vec3(dot(color, LUMA)), 0.06);
}

// Меняем цвет при прежней яркости. В светах уменьшаем насыщенность
// до границы RGB, сохраняя соотношение каналов. Фон не затемняем.
vec3 gradeLight(vec3 original, vec3 background, vec3 reference, float amount) {
    float y = dot(original, LUMA);
    float refY = dot(reference, LUMA);
    if (amount <= 0.0 || refY <= 0.0001 || y <= 0.0001) return original;
    vec3 target = reference * (y / refY);
    float peak = peakChannel(target);
    if (peak > 1.0) target = mix(vec3(y), target, (1.0 - y) / max(peak - y, 0.0001));
    vec3 delta = target - original;
    vec3 limit = (original - background) / max(-delta, vec3(0.00001));
    limit = mix(vec3(1.0), limit, lessThan(delta, vec3(-0.00001)));
    float w = clamp(min(amount, min(limit.r, min(limit.g, limit.b))), 0.0, 1.0);
    return original + w * delta;
}

// Возвращает детали, утраченные при записи почти чёрного цвета в 8 бит.
// Вне тёмного освещённого участка и на неподдерживаемой модели оставляем цвет кадра.
uniform usampler3D uRockFaces;
uniform sampler2D uRockUV;
uniform sampler2D uAtlas;
uniform vec4 uRockOrigin;

// В resolve позиция восстановлена заново из глубины с TAA. По мере
// удаления учитываем сдвиг проекции, сохраняя прежний предел 0.038.
float packFaceTolerance(float dist) {
    return clamp(0.002 + dist * 0.003, 0.002, 0.038);
}

vec4 atlasLayer(int row, int column, vec2 st) {
    vec2 a = texelFetch(uRockUV, ivec2(column, row), 0).rg;
    vec2 b = texelFetch(uRockUV, ivec2(column + 1, row), 0).rg;
    vec2 c = texelFetch(uRockUV, ivec2(column + 2, row), 0).rg;
    vec2 uv = a + (b - a) * st.x + (c - a) * st.y;
    ivec2 size = textureSize(uAtlas, 0);
    return texelFetch(uAtlas, clamp(ivec2(uv * vec2(size)), ivec2(0), size - 1), 0);
}

// Мягкий переход на границе текселей при дрожании проекции шейдерпака.
// Вблизи полоса перехода узкая. Выборки ограничены UV текущей модели,
// цвет прозрачных пикселей атласа не попадает на лепестки.
vec4 atlasTap(ivec2 pixel) {
    vec4 c = texelFetch(uAtlas, pixel, 0);
    return vec4(c.rgb * c.a, c.a);
}

vec4 filteredLayer(int row, int column, vec2 st, float width) {
    vec2 size = vec2(textureSize(uAtlas, 0));
    vec2 a = texelFetch(uRockUV, ivec2(column, row), 0).rg * size;
    vec2 u = texelFetch(uRockUV, ivec2(column + 1, row), 0).rg * size - a;
    vec2 v = texelFetch(uRockUV, ivec2(column + 2, row), 0).rg * size - a;
    vec2 p = a + u * st.x + v * st.y - 0.5;
    vec2 w = clamp((fract(p) - 0.5) / width + 0.5, 0.0, 1.0);
    vec2 lo = clamp(floor(a + min(u, 0.0) + min(v, 0.0) + 0.0001), vec2(0.0), size - 1.0);
    vec2 hi = max(lo, min(ceil(a + max(u, 0.0) + max(v, 0.0) - 0.0001), size) - 1.0);
    ivec2 m = ivec2(clamp(floor(p), lo, hi));
    ivec2 n = ivec2(clamp(floor(p) + 1.0, lo, hi));
    vec4 c = mix(mix(atlasTap(m), atlasTap(ivec2(n.x, m.y)), w.x),
                 mix(atlasTap(ivec2(m.x, n.y)), atlasTap(n), w.x), w.y);
    return vec4(c.rgb / max(c.a, 0.001), c.a);
}

// Затухание луча уже рассчитано по его дальности. Снижаем доверие
// к атласу только у края загруженной области, включая движение камеры.
float atlasWeight(vec3 local, float dist) {
    vec3 margin = min(local, vec3(uRockOrigin.w) - local);
    float edge = min(margin.x, min(margin.y, margin.z));
    return smoothstep(0.0, 2.0, edge) * (1.0 - smoothstep(31.5, 34.0, dist));
}

vec3 blockTint(float rgb) {
    int v = int(rgb);
    return vec3(v >> 16, (v >> 8) & 255, v & 255) / 255.0;
}

vec3 rockAlbedo(vec3 base, vec3 p, float face, float amount, bool pack) {
    if (uRockOrigin.w == 0.0 || face < 1.0 || face > 6.0 || amount <= 0.001) return base;
    float dist = length(p);
    if (dist >= 34.0) return base;
    int side = int(face) - 1, axis = side / 2;
    vec3 local = p - uRockOrigin.xyz;
    float plane = floor(local[axis] + 0.5);
    float gap = abs(local[axis] - plane);
    if (pack) {
        float tolerance = packFaceTolerance(dist);
        if (gap >= tolerance + 0.008) return base;
        amount *= 1.0 - smoothstep(tolerance, tolerance + 0.008, gap);
    } else if (gap > clamp(0.0015 + dist * 0.00155, 0.002, 0.038)) return base;
    local[axis] = plane + (side % 2 == 0 ? -0.5 : 0.5);
    if (any(lessThan(local, vec3(0.0))) || any(greaterThanEqual(local, vec3(uRockOrigin.w)))) return base;
    ivec3 cell = ivec3(floor(local));
    cell.x = cell.x * 6 + side;
    int entry = int(texelFetch(uRockFaces, cell, 0).r);
    if (entry == 0 || (entry & 16384) != 0) return base;
    int id = entry & 32767;
    vec2 st = fract(axis == 0 ? local.yz : (axis == 1 ? local.xz : local.xy));
    // На дальней грани фильтруем только внутри спрайта, без соседей из атласа.
    float width = smoothstep(13.0, 24.0, dist);
    vec4 texel = width > 0.001 ? filteredLayer(id, 0, st, width) : atlasLayer(id, 0, st);
    if (texel.a < 0.99) return base;
    if ((entry & 32768) != 0) {
        vec2 tint = texelFetch(uRockUV, ivec2(6, id), 0).rg;
        texel.rgb *= blockTint(tint.x);
        // У боковины дёрна свой слой травы. В просветах остаётся цвет земли.
        if (tint.y >= 0.0) {
            vec4 overlay = width > 0.001 ? filteredLayer(id, 3, st, width) : atlasLayer(id, 3, st);
            texel.rgb = mix(texel.rgb, overlay.rgb * blockTint(tint.y), overlay.a);
        }
    }
    float weight = amount * atlasWeight(local, dist);
    return mix(base, texel.rgb, weight);
}

// Столбцы 7..15 таблицы UV заняты плоскостью, двумя координатами
// внутри неё и тремя UV из модели. Записи кубов занимают столбцы 0..6.
vec4 modelPlane(int row, int column) {
    return vec4(texelFetch(uRockUV, ivec2(column, row), 0).rg,
                texelFetch(uRockUV, ivec2(column + 1, row), 0).rg);
}

int modelWord(ivec3 cell, int slot) {
    return int(texelFetch(uRockFaces, cell + ivec3(slot, 0, 0), 0).r);
}

// Восстанавливаем только цвет уже видимого пикселя по глубине кадра.
// Прозрачная часть текстуры и неподходящие по глубине плоскости пропускаются.
void matchModel(ivec3 cell, vec3 g, vec3 view, float width, inout float best, inout vec4 color) {
    if (any(lessThan(cell, ivec3(0))) || any(greaterThanEqual(cell, ivec3(int(uRockOrigin.w))))) return;
    vec3 local = g - vec3(cell);
    cell.x *= 6;
    int header = modelWord(cell, 0);
    if ((header & 16384) == 0 || ((header & 8192) != 0) != (width > 0.0)) return;
    int first = header & 4095;
    int xz = modelWord(cell, 2);
    int ny = modelWord(cell, 3);
    int count = (ny >> 10) & 15;
    vec3 offset = vec3((xz & 127) - 64, (ny & 1023) - 512, ((xz >> 7) & 127) - 64);
    vec4 point = vec4(local - offset / vec3(120.0, 600.0, 120.0), 1.0);
    for (int i = 0; i < 12; ++i) {
        if (i >= count) break;
        int row = first + i;
        vec4 plane = modelPlane(row, 7);
        float gap = abs(dot(plane, point));
        // Две стороны креста могут лежать в одной плоскости с разными UV.
        if (dot(plane.xyz, view) > 0.0) gap += 0.002;
        if (gap >= best) continue;
        vec2 st = vec2(dot(modelPlane(row, 9), point), dot(modelPlane(row, 11), point));
        if (any(lessThan(st, vec2(-0.003))) || any(greaterThan(st, vec2(1.003)))) continue;
        st = clamp(st, 0.0001, 0.9999);
        vec4 sampleColor = width > 0.0 ? filteredLayer(row, 13, st, width) : atlasLayer(row, 13, st);
        if (sampleColor.a < 0.1) continue;
        color = sampleColor;
        if ((modelWord(cell, 1) & (1 << i)) != 0) {
            int rgb = (modelWord(cell, 4) & 4095) | ((modelWord(cell, 5) & 4095) << 12);
            color.rgb *= blockTint(float(rgb));
        }
        best = gap;
        if (best < 0.001) break;
    }
}

vec3 modelAlbedo(vec3 base, vec3 p, bool plant, float face, float amount, bool pack) {
    float dist = length(p);
    if (dist >= 34.0) return base;
    vec3 view = p / max(0.0001, dist);
    vec3 g = p - uRockOrigin.xyz;
    vec3 behind = g + view * 0.01;
    // На боковине ступени смещение вдоль взгляда может попасть в соседнюю
    // ячейку. Выбираем блок по нормали, UV по исходной позиции.
    if (!plant && face >= 1.0 && face <= 6.0) {
        int side = int(face) - 1;
        int axis = side / 2;
        float plane = floor(g[axis] + 0.5);
        behind = g;
        float eps = pack ? packFaceTolerance(dist) : 0.003;
        if (abs(g[axis] - plane) < eps) {
            g[axis] = plane;
            behind[axis] = plane + (side % 2 == 0 ? -0.02 : 0.02);
        }
    }
    ivec3 own = ivec3(floor(behind));
    // У качающихся растений допускаем больший сдвиг, чем у неподвижных ступеней.
    float limit = packFaceTolerance(dist) + (plant ? 0.082 : 0.008);
    float best = limit;
    vec4 color = vec4(base, 0.0);
    float width = plant ? clamp(dist * 0.115, 0.07, 1.0) : 0.0;
    // Цветок может выступать в соседнюю ячейку из-за случайного смещения модели.
    // Проверяем только ближайшие к границе ячейки, максимум четыре вместе со своей.
    vec2 f = fract(behind.xz);
    ivec2 stepXZ = ivec2(step(vec2(0.73), f)) - ivec2(lessThan(f, vec2(0.27)));
    for (int k = 0; k < 4; ++k) {
        if (k > 0 && (!plant || best < 0.006)) break;
        if (((k & 1) != 0 && stepXZ.x == 0) || ((k & 2) != 0 && stepXZ.y == 0)) continue;
        ivec3 cell = own + ivec3((k & 1) * stepXZ.x, 0, (k >> 1) * stepXZ.y);
        matchModel(cell, g, view, width, best, color);
    }
    if (best >= limit) return base;
    float weight = amount * atlasWeight(g, dist);
    weight *= 1.0 - smoothstep(0.4 * limit, limit, best);
    // Ветер и TAA могут сдвинуть тонкий стебель на соседний тексель.
    // Сохраняем большую часть яркости кадра и возвращаем оттенок текстуры.
    if (plant && pack) {
        color.rgb = mix(color.rgb, gradeLight(base, vec3(0.0), color.rgb, 1.0), 0.78);
        weight *= smoothstep(0.1, 0.9, color.a);
    }
    return mix(base, color.rgb, weight);
}

// Рассеяние тоже считается на уменьшенном кадре. На перепаде глубины свет
// из дальнего воздуха не должен рисовать белый кант на ближнем блоке.
vec3 airAt(sampler2D airMap, ivec2 c, int scale, float d) {
    vec2 uv = vec2(c) / float(scale);
    ivec2 extent = textureSize(airMap, 0);
    vec3 smoothAir = textureLod(airMap, (uv + 0.5) / vec2(extent), 0.0).rgb;
    if (max(smoothAir.r, max(smoothAir.g, smoothAir.b)) < 0.0015 ||
            all(equal(c, (c / scale) * scale))) return smoothAir;
    float tolerance = max(0.000002, (1.0 - d) * 0.075);
    vec3 sum = vec3(0.0);
    float weight = 0.0;
    for (int y = 0; y <= 1; y++) for (int x = 0; x <= 1; x++) {
        ivec2 tap = ivec2(x, y);
        vec2 f = 1.0 - abs(fract(uv) - vec2(tap));
        float w = f.x * f.y;
        if (w == 0.0) continue;
        ivec2 q = min(ivec2(uv) + tap, extent - 1);
        if (abs(depthAt(q * scale) - d) > tolerance) continue;
        sum += texelFetch(airMap, q, 0).rgb * w;
        weight += w;
    }
    return weight > 0.0 ? sum / weight : vec3(0.0);
}
