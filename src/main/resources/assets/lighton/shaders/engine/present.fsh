// Фон прошёл Hardcore True Darkness между двумя этапами рендера.
// В зоне установленных источников убираем только заменённую долю фона.
out vec4 fragColor;
uniform sampler2D uOut;
uniform sampler2D uScene;
uniform float uHandCut;
uniform float uBeam;
uniform bool uUseMask;

void main() {
    ivec2 c = ivec2(gl_FragCoord.xy);
    float depth = depthAt(c);
    // При активном шейдерпаке resolve уже проверил частичное покрытие края
    // травинки. На чистом небе разность строго нулевая.
    bool sky = depth >= 0.999999;
    if (depth < uHandCut || (sky && uHandCut == 0.0)) discard;
    vec4 lit = texelFetch(uOut, c, 0);
    float mask = uUseMask ? lit.a : 0.0;
    // ONE, ONE_MINUS_SRC_ALPHA. Маска гасит только заменённый блочный
    // свет. Сила фонарика не должна возвращать фон до обработки Darkness.
    // Без шейдерпака composite уже передал чистую добавку без фона.
    vec3 added = uUseMask ? lit.rgb : max(lit.rgb - texelFetch(uScene, c, 0).rgb, 0.0);
    float far = !sky && uBeam > 0.5 ? smoothstep(20.0, 32.0, length(posAt(c, depth))) : 0.0;
    float peak = max(added.r, max(added.g, added.b));
    float fade = mix(1.0, smoothstep(0.02, 0.09, peak), far);
    fragColor = vec4(added * fade, mask);
}
