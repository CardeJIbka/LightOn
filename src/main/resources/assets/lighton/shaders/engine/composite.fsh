out vec4 outAdded;
uniform sampler2D uScene;
uniform sampler2D uLight;
uniform sampler2D uAir;
uniform float uFloor;
uniform float uMinExposure;
uniform float uHasTable;
uniform float uSkyFactor;
uniform vec2 uFarLight;
uniform vec4 uTable[64];
uniform vec4 uFogColor;
uniform vec3 uFog;
uniform sampler3D uBounce;
uniform vec3 uBounceOrigin;
uniform float uHasBounce;
uniform sampler3D uFar;
uniform vec3 uFarShift;
uniform float uStyle;
uniform bool uUseMask;

vec4 lightMapColor(ivec2 level) {
    int bgr = int(uTable[level.y * 4 + (level.x >> 2)][level.x & 3]);
    vec3 rgb = vec3(bgr & 255, (bgr >> 8) & 255, bgr >> 16) / 255.0;
    // Как и раньше, яркость берём до интерполяции между уровнями света.
    return vec4(rgb, max(peakChannel(rgb), 1.0 / 255.0));
}

vec4 tableAt(vec2 levels) {
    ivec2 l0 = ivec2(floor(levels)), l1 = min(l0 + 1, ivec2(15));
    vec2 f = fract(levels);
    return mix(mix(lightMapColor(l0), lightMapColor(ivec2(l1.x, l0.y)), f.x),
               mix(lightMapColor(ivec2(l0.x, l1.y)), lightMapColor(l1), f.x), f.y);
}

vec2 lightLevels(vec3 p, vec3 n) {
    vec3 g = p + n * 0.5 - uGridOrigin - 0.5;
    ivec3 cell = ivec3(floor(g));
    vec2 levels = uFarLight;
    vec3 rim = min(g, vec3(GRID - 1) - g) / vec3(20.0, 10.0, 20.0);
    float inner = clamp(min(rim.x, min(rim.y, rim.z)), 0.0, 1.0);
    if (uStyle > 0.5 && inner < 1.0 && abs(p.x) < 244.0 && abs(p.z) < 244.0 && abs(p.y) < 60.0) {
        vec3 q = ((p + n) * 0.5 + uFarShift) / vec3(256.0, 64.0, 256.0);
        levels = textureLod(uFar, q, 0.0).rg * 15.0;
    }
    if (inner <= 0.0) return levels;
    vec3 t = fract(g);
    vec2 sum = vec2(0.0);
    float weight = 0.0;
    for (int k = 0; k < 8; k++) {
        ivec3 o = ivec3(k & 1, (k >> 1) & 1, k >> 2);
        vec3 m = mix(1.0 - t, t, vec3(o));
        float w = m.x * m.y * m.z;
        if (w <= 0.0) continue;
        uvec3 v = voxel(cell + o);
        if (v.r == 1u && (v.b & 31u) == 0u) continue;
        sum += vec2(float(v.g & 15u), float(v.g >> 4u)) * w;
        weight += w;
    }
    return weight > 0.0 ? clamp(mix(levels, sum / weight, inner), 0.0, 15.0) : levels;
}

// Четверть пикселей уже посчитана точно. Для остальных используем только свою
// поверхность. Если травинка тоньше шага сетки, рассчитываем её на полной глубине.
vec4 reconstruct(ivec2 c, vec3 p, vec3 n, float face, vec3 view, float dist, out float lampPower) {
    lampPower = 0.0;
    ivec2 base = c / uScale;
    if (all(equal(c, base * uScale))) {
        vec4 tap = texelFetch(uLight, base, 0);
        if (uLightCount > 1 || usesLampColor(uColor[0].a))
            lampPower = 2.0 * fract(texelFetch(uAir, base, 0).a) * dot(tap.rgb, LUMA);
        return tap;
    }
    vec2 f = vec2(c - base * uScale) / float(uScale);
    float total = 0.0;
    vec4 sum = vec4(0.0);
    for (int y = 0; y <= 1; ++y) for (int x = 0; x <= 1; ++x) {
        vec2 d = 1.0 - abs(vec2(x, y) - f);
        float w = d.x * d.y;
        if (w <= 0.0) continue;
        ivec2 q = min(base + ivec2(x, y), textureSize(uLight, 0) - 1);
        float materialTag = texelFetch(uAir, q, 0).a;
        if (floor(materialTag) != face) continue;
        ivec2 src = q * uScale;
        vec3 delta = posAt(src, depthAt(src)) - p;
        bool blade = plantSurface(face);
        float offset = abs(dot(n, delta));
        float limit = blade ? min(0.45, 0.09 + dist * 0.018) : min(0.15, 0.045 + dist * 0.004);
        if (offset > limit || dot(delta, delta) > 0.64) continue;
        w /= 1.0 + offset * offset * (blade ? 50.0 : 500.0);
        vec4 tap = texelFetch(uLight, q, 0) * w;
        sum += tap;
        lampPower += 2.0 * fract(materialTag) * dot(tap.rgb, LUMA);
        total += w;
    }
    if (total > 0.001) {
        lampPower /= total;
        return sum / total;
    }
    return directLight(p, n, face, view, dist, true, lampPower);
}

vec3 illuminate(vec3 scene, vec3 p, vec3 n, vec4 direct, float face, bool partial, float lampShare,
                out float replaced) {
    replaced = 0.0;
    vec3 light = direct.rgb;
    vec3 at = (p + n * 0.5 - uBounceOrigin) / vec3(64.0, 48.0, 64.0);
    vec3 bounce = vec3(0.0);
    if (uHasBounce > 0.5 && all(greaterThan(at, vec3(0.0))) && all(lessThan(at, vec3(1.0)))) {
        vec3 rim = min(at, 1.0 - at) * vec3(8.0, 6.0, 8.0);
        bounce = textureLod(uBounce, at, 0.0).rgb * 0.5 * clamp(min(rim.x, min(rim.y, rim.z)), 0.0, 1.0);
    }
    if (uStyle < 0.5 && all(equal(light + bounce, vec3(0.0)))) return (uPack > 0.5 || uUseMask) ? vec3(0.0) : scene;
    vec2 levels = lightLevels(p, n);
    light += bounce * mix(1.0, 0.2, clamp(levels.y / 13.0, 0.0, 1.0)) * (uPack > 0.5 ? 0.6 : 1.0);
    if (uStyle > 0.5) {
        float away = max(14.5 - levels.x, 0.5);
        float q = away / 14.5;
        float w = 1.0 - q * q * q * q;
        light += vec3(1.6, 0.99, 0.48) * (w * w * 1.1 / (1.0 + 0.17 * away * away)) * (1.0 - direct.a)
                * step(0.001, levels.x);
    }
    light *= mix(1.0, 0.25, smoothstep(0.3, 1.0, levels.y / 15.0 * uSkyFactor));
    // В историю Iris отправляется освещённость, без цвета травы и фона.
    if (uPack > 0.5) return light;
    float fogDist = uFog.z > 0.5 ? max(length(p.xz), abs(p.y)) : length(p);
    float fog = clamp(smoothstep(uFog.x, max(uFog.y, uFog.x + 0.001), fogDist) * uFogColor.a, 0.0, 0.97);
    vec3 clean = clamp((scene - uFogColor.rgb * fog) / (1.0 - fog), 0.0, 1.0);
    float lvl = max(levels.x, levels.y * uSkyFactor) / 15.0;
    vec4 mapLight = uHasTable > 0.5 ? tableAt(levels) : vec4(mix(uFloor, 1.0, lvl / (4.0 - 3.0 * lvl)));
    float amb = mapLight.a;
    vec3 plain = clean;
    if (uStyle > 0.5 && uHasTable > 0.5) {
        float keep = min(1.0, tableAt(vec2(0.0, levels.y)).a / max(amb, 0.001));
        float seen = max(clean.r, max(clean.g, clean.b));
        keep = mix(keep, 1.0, smoothstep(amb * 1.05, amb * 1.6, seen));
        plain *= keep;
        // direct.a — покрытие установленных ламп. Вне их зоны, в дневном
        // свете и на самосветящихся пикселях не замещаем фон Darkness.
        replaced = (1.0 - keep) * direct.a * (1.0 - fog);
    }
    // Смешанный пиксель далёкого фона и близкого блока нельзя умножать на
    // обратную яркость тёмной грани. Оставляем его исходную яркость в кадре.
    float brightest = max(clean.r, max(clean.g, clean.b));
    float exposure = max(max(amb, uMinExposure), brightest * 1.28);
    vec3 albedo = clamp(clean / exposure, 0.0, 0.9);
    float lum = dot(albedo, vec3(0.299, 0.587, 0.114));
    albedo = mix(albedo, vec3(0.22), 0.12 * (1.0 - smoothstep(0.0, 0.2, lum)));
    vec3 frameAlbedo = albedo;
    float restore = (1.0 - smoothstep(0.10, 0.36, amb)) * (1.0 - smoothstep(0.3, 0.45, brightest));
    // В темноте отношение цвета кадра к освещённости скачет на границе
    // уровней света. Используем текстуру видимой модели в обоих режимах.
    if (uUseMask && uRockOrigin.w > 0.0) {
        restore = 1.0 - smoothstep(0.40, 0.85, amb);
        if (face == FLOWER_FACE) restore = 1.0;
        if ((partial || plantSurface(face)) && restore > 0.001 && peakChannel(light) > 0.0)
            albedo = modelAlbedo(albedo, p, plantSurface(face), face, restore, false);
    }
    if (!partial) albedo = rockAlbedo(albedo, p, face, restore, false);
    vec3 response = toneLight(albedo, light);
    if (face == FLOWER_FACE) {
        // Цвет лепестков не зависит от того, какой канал фона ближе к
        // насыщению. Сохраняем яркость добавки, меняя лишь её оттенок.
        float energy = dot((1.0 - plain) * response, LUMA);
        vec3 delta = response * (energy / max(dot(response, LUMA), 0.00001));
        if (lampShare > 0.0)
            delta = gradeLight(delta, vec3(0.0), lampColor(albedo, light), lampShare);
        delta *= 1.0 - fog;
        return uUseMask ? delta : scene + delta - (clean - plain) * (1.0 - fog);
    }
    vec3 lit = plain + (1.0 - plain) * response;
    if (lampShare > 0.0) {
        // Яркость и границы пятна уже рассчитаны. Для оттенка убираем из
        // текстуры исходный цвет неба или факела, попавший в световую карту.
        vec3 neutral = albedo;
        if (uHasTable > 0.5 && (uRockOrigin.w == 0.0 || restore < 0.999)) {
            // В 16-битном кадре слабый красный канал ещё содержит текстуру.
            // Порог для обычного 8-битного кадра при лунном свете завышал зелёный.
            float floorRGB = uMinExposure < 0.01 ? 0.10 : 0.30;
            vec3 recovered = clean / max(mapLight.rgb, vec3(max(amb * floorRGB, uMinExposure)));
            neutral = mix(recovered, albedo, uRockOrigin.w > 0.0 ? restore : 0.0);
        }
        float weight = smoothstep(0.08, 0.70, dot(lit - plain, LUMA) / max(dot(lit, LUMA), 0.0001));
        lit = gradeLight(lit, plain, lampColor(neutral, light), lampShare * weight);
    }
    // В RGBA16 сумма исходного цвета и нового света обрезалась до 1.
    // Последующее вычитание фона отнимало красный канал у светлых
    // лепестков. До сведения с Darkness храним только прибавку света.
    if (uUseMask) {
        vec3 added = max(lit - plain, vec3(0.0));
        if (face == GRASS_FACE && restore > 0.001 && uRockOrigin.w > 0.0) {
            // До замены освещения травы яркость определялась по кадру.
            // Сохраняем её, а оттенок берём из текущей текстуры с цветом биома.
            vec3 original = (1.0 - plain) * toneLight(frameAlbedo, light);
            added = gradeLight(original, vec3(0.0), added, 1.0);
        }
        return added * (1.0 - fog);
    }
    return scene + (lit - clean) * (1.0 - fog);
}

void main() {
    ivec2 c = ivec2(gl_FragCoord.xy);
    float depth = depthAt(c);
    vec4 scene = texelFetch(uScene, c, 0);
    outAdded = (uPack > 0.5 || uUseMask) ? vec4(0.0) : scene;
    if (depth < uHandCut || depth >= 0.999999) return;
    vec3 p = posAt(c, depth);
    if (cloud(p)) return;
    float dist = length(p);
    float kind = 1.0;
    float replaced = 0.0;
    vec3 result = (uPack > 0.5 || uUseMask) ? vec3(0.0) : scene.rgb;
    if ((dist <= uReach && !outsideBeam(p)) || uStyle > 0.5 || uHasBounce > 0.5) {
        vec3 view = p / max(dist, 1e-4);
        vec3 n;
        float face = material(c, depth, p, view, n);
        ivec3 self = ivec3(floor(p - n * 0.02 - uGridOrigin));
        uvec3 block = inGrid(self) ? voxel(self) : uvec3(0u);
        bool partial = face < 7.0 && block.r > 1u && (block.b & 31u) == 0u;
        if (face == 8.0 || face == FLOWER_FACE || (block.b & 128u) == 0u) {
            float lampPower = 0.0;
            vec4 direct = vec4(0.0);
            if (dist <= uReach) direct = reconstruct(c, p, n, face, view, dist, lampPower);
            float lampShare = lampFraction(lampPower, direct.rgb);
            if (face > 0.0 && face < 7.0) kind = 2.0 + face;
            if (plantSurface(face)) {
                n = vec3(0.0, 1.0, 0.0);
                kind = 2.0;
            } else if (uPack > 0.5 && partial) {
                kind = 9.0 + face; // неполная модель и направление видимой грани
            }
            if (uPack > 0.5 && lampShare > 0.0) {
                // Целая часть по-прежнему кодирует материал, дробная хранит
                // долю света обычных ламп. Интерполируем её на той же грани.
                kind += 0.5 * lampShare;
            }
            result = illuminate(scene.rgb, p, n, direct, face, partial, lampShare, replaced);
        }
    }
    if (uPack > 0.5) {
        outAdded = vec4(result, kind);
    } else {
        vec3 air = airAt(uAir, c, uScale, depth);
        vec3 occupied = result + (uUseMask ? scene.rgb * (1.0 - replaced) : vec3(0.0));
        result += max(vec3(0.0), 1.0 - occupied) * (1.0 - exp(-air));
        outAdded = vec4(result, uUseMask ? replaced : scene.a);
    }
}
