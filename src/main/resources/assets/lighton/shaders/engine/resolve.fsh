// проход 3: сглаживание дрожи от шейдерпаков
out vec4 fragColor;
out vec4 historyOut;
uniform sampler2D uScene;
uniform sampler2D uAdded;
uniform sampler2D uAir;
uniform int uScale;
uniform sampler2D uHistory;
uniform mat4 uPrevViewProj;
uniform vec3 uCamDelta;
uniform float uHistoryWeight;
#define MAX_BODIES 16
uniform int uBodyCount;
uniform vec4 uBodyA[MAX_BODIES]; // низ капсулы, w радиус
uniform vec4 uBodyB[MAX_BODIES]; // верх капсулы, w: 1 = движется

// ребро блока или край предмета: на ровной грани глубина меняется равномерно
bool onEdge(ivec2 c, float d0) {
    float tol = (1.0 - d0) * 0.0008 + 2e-7;
    for (int r = 1; r <= 2; r++) {
        if (abs(depthAt(c + ivec2(r, 0)) + depthAt(c - ivec2(r, 0)) - 2.0 * d0) > tol) return true;
        if (abs(depthAt(c + ivec2(0, r)) + depthAt(c - ivec2(0, r)) - 2.0 * d0) > tol) return true;
    }
    return false;
}

// смотрит ли этот пиксель на идущего моба (или в место рядом с ним)
bool nearMover(vec3 p) {
    for (int i = 0; i < uBodyCount; i++) {
        if (uBodyB[i].w < 0.5) continue;
        vec3 a = uBodyA[i].xyz, axis = uBodyB[i].xyz - a;
        for (int k = 0; k <= 4; k++) {
            vec3 q = a + axis * (float(k) / 4.0);
            float t = clamp(dot(q, p) / max(dot(p, p), 1e-4), 0.0, 1.05);
            if (length(q - p * t) < uBodyA[i].w + 0.4) return true;
        }
    }
    return false;
}

// Для тонкой дальней травы усредняем только видимую добавку света после
// тоновой кривой. Смешивание цвета мира после TAA повторно размывает текстуры.
// a >= 0 — обычная история освещённости, -1 — пустой пиксель.
// Отрицательная обратная глубина отмечает травинку. Шаг 1/32 кодирует
// число пропусков (0–3), чтобы не затемнять траву при двух сдвигах TAA подряд.
const float BACK = 0.03125;
bool bladeHistory(float a) { return a < 0.0 && a > -4.0 * BACK; }

bool supportedBlade(ivec2 c, float z, out float strength) {
    strength = 0.0;
    for (int j = -1; j <= 1; ++j) for (int i = -1; i <= 1; ++i) {
        if (i == 0 && j == 0) continue;
        ivec2 q = clamp(c + ivec2(i,j), ivec2(0), textureSize(uAdded, 0) - 1);
        vec4 tap = texelFetch(uAdded, q, 0);
        if (floor(tap.a) != 2.0 || abs(1.0 - depthAt(q) - z) > max(0.00004, z * 0.085)) continue;
        strength = max(strength, max(tap.r, max(tap.g, tap.b)));
    }
    return strength > 0.001;
}

// Для перехода на фон оставляем историю только при субпиксельном сдвиге
// той же травинки. На развороте, перед стеной или при уходе луча следа нет.
bool stillHere(ivec2 c, float z) {
    vec3 p = posAt(c, 1.0 - z);
    vec4 old = uPrevViewProj * vec4(p + uCamDelta, 1.0);
    if (old.w <= 0.0) return false;
    vec2 shift = (old.xy / old.w * 0.5 + 0.5) * vec2(textureSize(uAdded, 0)) - (vec2(c) + 0.5);
    return dot(shift, shift) < 0.81 && !nearMover(p);
}

// Для ламп сам шейдерпак уже мог осветить блок. Добавляем только
// недостающую яркость. Поканальный максимум дал бы ложный цвет на стыках.
vec3 lampResidual(vec3 scene, vec3 target) {
    vec3 delta = target - scene;
    vec3 positive = max(delta, vec3(0.0));
    float missing = max(dot(delta, LUMA), 0.0);
    float k = missing / max(dot(positive, LUMA), 0.00001);
    return positive * k / max(1.0 - scene, vec3(0.0001));
}

void main() {
    ivec2 c = ivec2(gl_FragCoord.xy);
    vec4 sampleNow = texelFetch(uAdded, c, 0);
    float lampShare = fract(sampleNow.a) * 2.0;
    sampleNow.a = floor(sampleNow.a);
    vec4 scene = texelFetch(uScene, c, 0);
    float d0 = depthAt(c);
    float z = 1.0 - d0;
    bool sky = sampleNow.a < 0.5;
    bool blade = sampleNow.a == 2.0;
    // За пределами пятна не требуется искать границы и проверять соседей.
    // Рассеяние в воздухе независимо от прямого света на поверхности.
    bool unlit = all(equal(sampleNow.rgb, vec3(0.0)));
    if (unlit && (uHistoryWeight == 0.0 || all(equal(texelFetch(uHistory, c, 0).rgb, vec3(0.0))))) {
        vec3 air = sky ? vec3(0.0) : airAt(uAir, c, uScale, d0);
        fragColor = vec4(scene.rgb + (1.0 - scene.rgb) * (1.0 - exp(-air)), scene.a);
        historyOut = vec4(0.0, 0.0, 0.0, sky ? -1.0 : z);
        return;
    }
    bool edge = !sky && (uHistoryWeight > 0.0 || blade ||
            (sampleNow.a >= 3.0 && any(greaterThan(sampleNow.rgb, vec3(0.001))))) && onEdge(c, d0);
    bool distant = blade && !unlit && edge && length(posAt(c, d0)) > 9.0 && z < BACK;
    bool overlap = false;
    vec4 prior = vec4(0.0);
    float oldZ = 0.0;
    float misses = 0.0;
    float support = 0.0;
    // Не переносим историю дальней травы на чистое небо, облака, руку или ближнюю траву.
    if (uHistoryWeight > 0.65 && (distant || (edge && !blade) || (sky && d0 >= 0.999999))) {
        prior = texelFetch(uHistory, c, 0);
        if (bladeHistory(prior.a)) {
            misses = floor(-prior.a / BACK);
            oldZ = -prior.a - misses * BACK;
            if (oldZ > 0.0 && z <= oldZ * 1.04 && !blade && stillHere(c, oldZ)) {
                overlap = supportedBlade(c, oldZ, support);
            }
        }
    }
    if (sky && !overlap) {
        fragColor = scene;
        historyOut = vec4(0.0, 0.0, 0.0, -1.0);
        return;
    }
    vec3 added = sampleNow.rgb;
    // Один пересвеченный ряд на стыке граней не попадает в историю. Требуем
    // поддержку пятна по двум осям. Тонкие растения и силуэты мобов сохраняем.
    if (edge && sampleNow.a >= 3.0) {
        vec3 limit = added;
        for (int k = 0; k < 2; k++) {
            ivec2 axis = k == 0 ? ivec2(1, 0) : ivec2(0, 1);
            vec4 a = texelFetch(uAdded, max(c - axis, ivec2(0)), 0);
            vec4 b = texelFetch(uAdded, min(c + axis, textureSize(uAdded, 0) - 1), 0);
            a.a = floor(a.a);
            b.a = floor(b.a);
            if (a.a == 2.0 || b.a == 2.0) continue;
            if (a.a == sampleNow.a || b.a == sampleNow.a || (a.a >= 3.0 && b.a >= 3.0))
                limit = min(limit, max(a.rgb, b.rgb) * 1.35 + 0.025);
        }
        added = limit;
    }
    if (uHistoryWeight > 0.0 && edge && !distant && !overlap) {
        vec3 p = posAt(c, d0);
        vec4 h = uPrevViewProj * vec4(p + uCamDelta, 1.0);
        if (h.w > 0.0 && !nearMover(p)) {
            vec2 old = h.xy / h.w * 0.5 + 0.5;
            if (all(greaterThan(old, vec2(0.0))) && all(lessThan(old, vec2(1.0)))) {
                vec4 past = textureLod(uHistory, old, 0.0);
                float tol = max(2e-6, z * 0.025);
                bool same = past.a >= 0.0 && abs(past.a - z) < tol;
                vec3 lo = added, hi = added;
                bool plant = sampleNow.a == 2.0;
                bool nearby = false;
                for (int x = -1; x <= 1; ++x) for (int y = -1; y <= 1; ++y) {
                    if (x == 0 && y == 0) continue;
                    ivec2 q = clamp(c + ivec2(x, y), ivec2(0), textureSize(uAdded, 0) - 1);
                    vec4 s = texelFetch(uAdded, q, 0);
                    if (s.a < 0.5) continue;
                    lo = min(lo, s.rgb);
                    hi = max(hi, s.rgb);
                    plant = plant || floor(s.a) == 2.0;
                    if (!same && abs(past.a - (1.0 - depthAt(q))) < tol) nearby = true;
                }
                // При субпиксельном сдвиге TAA травинка и фон меняются местами.
                // Допускаем прошлую глубину только если она осталась в окне 3×3.
                if (same || (past.a >= 0.0 && plant && nearby && uHistoryWeight > 0.7))
                    added = mix(added, clamp(past.rgb, lo, hi), uHistoryWeight);
            }
        }
    }
    historyOut = vec4(added, z);
    // В тенях оттенок готового кадра часто определяется небом и TAA.
    // Если есть исходная грань, её цвет и окраска биома не должны зависеть
    // от того, пересёк ли синий канал кадра порог яркости.
    float sceneY = dot(scene.rgb, LUMA);
    vec3 base = scene.rgb / (0.13 + scene.rgb);
    float lum = dot(base, LUMA);
    float night = 1.0 - smoothstep(0.04, 0.16, sceneY);
    base.b = mix(base.b, min(base.b, max(base.r, base.g) * 1.1), night);
    lum = dot(base, LUMA);
    base = max(mix(vec3(lum), base, mix(0.95, 1.2, night)), vec3(0.0));
    base = mix(base, vec3(0.28), 0.10);
    vec3 albedo = base;
    if (sampleNow.a >= 2.0 && peakChannel(added) > 0.001 && uRockOrigin.w > 0.0) {
        vec3 p = posAt(c, d0);
        if (blade || sampleNow.a >= 9.0)
            albedo = modelAlbedo(base, p, blade, sampleNow.a - 9.0, 0.96, true);
        else albedo = rockAlbedo(base, p, sampleNow.a - 2.0, 0.96, true);
    }
    vec3 contribution = toneLight(albedo, added);
    if (peakChannel(contribution) > 0.0001) {
        vec3 surfaceLight = contribution;
        if (lampShare < 1.0) {
            vec3 lit = scene.rgb + (1.0 - scene.rgb) * surfaceLight;
            float y = dot(lit, LUMA);
            float weight = smoothstep(0.08, 0.70, (y - sceneY) / max(y, 0.0001));
            // Сохраняем естественную насыщенность из v28, не умножая
            // фактуру на цвет ночного кадра повторно.
            float soften = 0.05 * (1.0 - smoothstep(0.10, 0.35, sceneY));
            vec3 natural = mix(lit, vec3(y), soften);
            vec3 corrected = gradeLight(lit, scene.rgb, natural, weight);
            contribution = (corrected - scene.rgb) / max(1.0 - scene.rgb, vec3(0.0001));
        }
        if (lampShare > 0.0) {
            vec3 target = gradeLight(surfaceLight, vec3(0.0), lampColor(albedo, added), 1.0);
            contribution = mix(contribution, lampResidual(scene.rgb, target), lampShare);
        }
    }
    vec3 air = sky ? vec3(0.0) : airAt(uAir, c, uScale, d0);
    contribution += (1.0 - contribution) * (1.0 - exp(-air));
    if (distant) {
        // Участки без света, разрывы глубины и движение мобов не накапливаем.
        float peak = max(added.r, max(added.g, added.b));
        if (uHistoryWeight > 0.65 && peak > 0.001 && stillHere(c, z)) {
            float w = min(0.92, 1.045 * uHistoryWeight);
            if (bladeHistory(prior.a) && abs(oldZ - z) < max(0.00004, z * 0.085)) {
                contribution = mix(contribution, min(prior.rgb, vec3(min(1.0, peak * 2.0 + 0.03))), w);
            } else if (prior.a == -1.0) {
                // На месте чистого неба первый отсчёт ещё не означает полное покрытие.
                contribution *= 1.0 - w;
            }
        }
        historyOut = vec4(contribution, -z);
    } else if (overlap) {
        float w = min(0.92, 1.045 * uHistoryWeight);
        if (misses >= 3.0) w *= 0.5;
        vec3 bound = max(contribution, vec3(min(1.0, support * 2.0 + 0.03)));
        contribution = mix(contribution, min(prior.rgb, bound), w);
        historyOut = vec4(contribution, -min(misses + 1.0, 3.0) * BACK - oldZ);
    }
    fragColor = vec4(scene.rgb + (1.0 - scene.rgb) * contribution, scene.a);
}
