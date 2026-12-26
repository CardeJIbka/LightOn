out vec4 outLight;
out vec4 outAir;

void main() {
    ivec2 pixel = ivec2(gl_FragCoord.xy) * uScale;
    float depth = depthAt(pixel);
    outLight = vec4(0.0);
    outAir = vec4(0.0, 0.0, 0.0, -1.0);
    if (depth < uHandCut || depth >= 0.999999) return;
    vec3 p = posAt(pixel, depth);
    if (cloud(p)) return;
    float sceneDist = length(p);
    vec3 view = p / max(sceneDist, 1e-4);
    float noise = hash(gl_FragCoord.xy);
    float face = -2.0;
    if (sceneDist <= uReach && !outsideBeam(p)) {
        vec3 n;
        face = material(pixel, depth, p, view, n);
        float lampPower;
        outLight = directLight(p, n, face, view, sceneDist, false, lampPower);
        face += 0.5 * lampFraction(lampPower, outLight.rgb);
    }
    vec3 air = vec3(0.0);
    bool limitOverlap = uPack > 0.5 && uLightCount > 1;
    float strongest = 0.0;
    float maxDist = min(sceneDist, 24.0);
    float airKeep = 1.0 - smoothstep(16.0, 26.0, sceneDist);

    for (int i = 0; i < uLightCount && airKeep > 0.0; i++) {
        bool spot = uColor[i].a > 0.0;
        vec3 lp = uPos[i].xyz;
        if (!spot) continue;

        float edge = cos(min(0.57 * uColor[i].a, 1.4));
        // Осевая проекция является верхней границей косинуса угла.
        // Отсекаем лучи вне конуса до дорогой проверки теней.
        float proj = dot(view, uDir[i].xyz), along = dot(view, lp);
        float start = -dot(lp, uDir[i].xyz);
        if (max(start, start + maxDist * proj) <= 0.0) continue;
        float tPeak = clamp(along, 0.0, maxDist);
        if (proj <= edge && start + proj * tPeak < abs(tPeak - along) * edge) continue;
        int steps = int(clamp(8.0 + maxDist * 0.65, 10.0, 24.0));
        if (uPack > 0.5) steps = (steps + 1) / 2;
        float stepLen = maxDist / float(steps);
        vec3 sum = vec3(0.0);
        for (int s = 0; s < steps; s++) {
            float t = (float(s) + noise) * stepLen;
            if (start + t * proj < abs(t - along) * edge) continue;
            vec3 q = view * t;
            vec3 L = q - lp;
            float dist = length(L);
            if (dist >= uPos[i].w || dist < 0.25) continue;
            float cs = dot(L / dist, uDir[i].xyz);
            if (cs < edge) continue;
            float e = beam(cs, uColor[i].a) * attenuation(dist, uPos[i].w) * smoothstep(0.25, 1.4, dist);
            if (e <= 0.0) continue;
            vec3 passed = blockShadow(q, lp);
            if (max(passed.r, max(passed.g, passed.b)) <= 0.0) continue;
            e *= bodyShadow(q, q, lp, int(uDir[i].w), i, true, 0.0);
            sum += passed * (e * stepLen);
        }
        vec3 scatter = uColor[i].rgb * sum * 0.018;
        if (limitOverlap) scatter *= overlapWeight(scatter, strongest);
        air += scatter;
    }
    if (limitOverlap) air *= overlapScale(air, strongest);
    outAir = vec4(air * airKeep, face);
}
