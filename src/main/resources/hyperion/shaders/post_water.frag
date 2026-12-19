#version 330 core

// Resolve dos translucidos no estilo do Photon (composite da agua): refracao, absorcao/espalhamento da agua,
// reflexo em espaco de tela (SSR) com ceu de fallback e nevoa aerea ate a superficie.
uniform sampler2D u_HdrTex;      // opacos ja compostos (ceu, nuvens, nevoa)
uniform sampler2D u_DepthTex;    // profundidade dos opacos
uniform sampler2D u_TransColor;  // agua: rgb = brilho do sol, a = visibilidade do sol; outros: rgb pre-multiplicado, a = alpha
uniform sampler2D u_TransData;   // xyz = normal de mundo, w = tipo (1 agua, 2 outro, 3 portal, 4 agua do LOD) + 0.9 * (sl15 * 16 + bl15) / 256; negativo = vista de baixo
uniform sampler2D u_SceneColor;   // alpha < -0.5 = distancia ate o LOD opaco (fundo do mar alem dos chunks reais)
uniform sampler2D u_LodWaterDist; // agua do LOD: x = distancia ate a superficie, y = espessura ate o fundo
uniform sampler2D u_TransDepth;  // profundidade do translucido mais proximo
uniform mat4 u_InvProj;
uniform mat4 u_Proj;
uniform mat4 u_InvView;
uniform mat4 u_View;
uniform float u_FrameOffset;
uniform sampler2D u_HandDepth;
uniform sampler2D u_BackDepth;   // face de saida da agua (ou opacos), para a espessura do volume
uniform int u_HasHand;
uniform int u_Debug; // DebugView (F7): 8 = diagnostico da agua
uniform sampler2D u_FbFront;   // translucidos fallback (mod) na frente da agua/gelo: rgb pre-multiplicado
uniform sampler2D u_FbFrontTd; // r = transmitancia, g = distancia ponderada pela cobertura

in vec2 v_Uv;
flat in vec3 v_SunColor;
flat in vec3 v_MoonColor;
flat in vec3 v_LightColor;
flat in vec3 v_SkyColor;

out vec4 fragColor;

#define sun_color v_SunColor
#define moon_color v_MoonColor
#define light_color v_LightColor
#define sky_color v_SkyColor

#include "ph_common.glsl"
#include "ph_uniforms.glsl"
#include "ph_atmosphere.glsl"
#include "ph_weather.glsl"
#include "ph_fog.glsl"
#include "ph_vanilla_fog.glsl"
#include "ph_underwater.glsl"

// water_fog_simple do Photon (padroes WATER_ABSORPTION_R/G/B e WATER_SCATTERING), por bloco.
const vec3 WATER_ABSORPTION = vec3(0.39, 0.14, 0.07) * rec709_to_rec2020;
const float WATER_SCATTERING = 0.01;
// Superficie de cima vista de fora: 0 = coeficientes do Photon, 1 = padrao (mais turva).
#ifndef WATER_TURBIDITY
#define WATER_TURBIDITY 1.0
#endif
const int BLUR_SAMPLES = 6;
#ifndef REFRACTION_STRENGTH
#define REFRACTION_STRENGTH 0.35
#endif
#ifndef WATER_SSR
#define WATER_SSR 1
#endif
#ifndef SSR_STEPS
#define SSR_STEPS 24
#endif
const int SSR_REFINE = 4;

vec3 viewAt(vec2 uv, float d) {
    vec4 v = u_InvProj * vec4(uv * 2.0 - 1.0, d * 2.0 - 1.0, 1.0);
    return v.xyz / v.w;
}

vec2 toScreen(vec3 v) {
    vec4 c = u_Proj * vec4(v, 1.0);
    return c.xy / c.w * 0.5 + 0.5;
}

// Profundidade de vista da cena em uv (sem hit no ceu).
bool sceneZ(vec2 uv, vec2 size, out float z) {
    float d = texelFetch(u_DepthTex, ivec2(uv * size), 0).r;
    z = viewAt(uv, d).z;
    return d < 1.0;
}

// SSR: marcha em espaco de vista com passo crescente e refinamento binario. a = confianca.
// Hit so ao cruzar a superficie (amostra anterior na frente) e confirmado apos o refinamento; raio que passa
// por tras de um objeto proximo segue marchando em vez de virar um reflexo esticado.
vec4 traceSsr(vec3 origin, vec3 dir, float dither, vec2 size, out float hitDist) {
    hitDist = 0.0;
#if WATER_SSR == 0
    return vec4(0.0); // sem SSR: so o ceu de fallback
#endif
    float backward = smoothstep(0.5, 0.9, dir.z); // rumo a camera: tela so tem as faces da frente
    if (backward >= 1.0) return vec4(0.0);
    float stepLen = 0.12 + 0.01 * length(origin);
    vec3 p = origin + dir * stepLen * dither;
    bool prevFront = true;
    for (int i = 0; i < SSR_STEPS; ++i) {
        vec3 prev = p;
        p += dir * stepLen;
        if (p.z > -0.06) break;
        vec2 uv = toScreen(p);
        if (clamp01(uv) != uv) break;
        float sz;
        bool behind = sceneZ(uv, size, sz) && sz - p.z > 0.0;
        if (behind && prevFront) {
            vec3 a = prev, b = p;
            for (int k = 0; k < SSR_REFINE; ++k) {
                vec3 m = 0.5 * (a + b);
                float mz;
                if (sceneZ(toScreen(m), size, mz) && mz - m.z > 0.0) b = m; else a = m;
            }
            float bz;
            vec2 buv = toScreen(b);
            if (sceneZ(buv, size, bz) && abs(bz - b.z) < 0.3 + 0.02 * -b.z + 0.15 * stepLen) {
                vec2 edge = min(buv, 1.0 - buv);
                hitDist = length(b - origin);
                return vec4(texture(u_HdrTex, buv).rgb, smoothstep(0.0, 0.08, min(edge.x, edge.y)) * (1.0 - backward));
            }
        }
        prevFront = !behind;
        stepLen *= 1.22;
    }
    return vec4(0.0);
}

// O pixel mostra algo por tras da agua: exclui margem seca, parte emersa de entidades, gelo/vidro e a mao.
bool underWaterAt(ivec2 p, out float type) {
    float w = texelFetch(u_TransData, p, 0).w;
    type = floor(w);
    return (type == 1.0 || type == 4.0) && texelFetch(u_HdrTex, p, 0).a >= 0.5;
}

// Fundo difuso: desfoque que cresce com a espessura, so com pixels sob a mesma superficie de agua.
vec3 blurBottom(vec3 center, vec2 uv, vec2 size, float thickness, float tDist, float surfY) {
    float t2 = sqr(thickness);
    float radius = 0.22 * WATER_TURBIDITY * t2 / (t2 + 16.0); // em blocos
    float radiusPx = min(radius * 0.5 * u_Proj[1][1] * size.y / max(tDist, 1.0), 0.012 * size.y);
    if (radiusPx < 0.5) return center;
    float dither = ign(gl_FragCoord.xy + u_FrameOffset);
    vec3 sum = center;
    float weight = 1.0;
    for (int i = 0; i < BLUR_SAMPLES; ++i) {
        float a = (float(i) + dither) * 2.39996323 + tau * dither;
        vec2 p = uv * size + vec2(cos(a), sin(a)) * radiusPx * sqrt((float(i) + 0.5) / float(BLUR_SAMPLES));
        if (any(lessThan(p, vec2(0.0))) || any(greaterThanEqual(p, size))) continue;
        ivec2 q = ivec2(p);
        float type;
        if (!underWaterAt(q, type) || type != 1.0) continue;
        vec3 s = viewAt((vec2(q) + 0.5) / size, texelFetch(u_TransDepth, q, 0).r);
        if (abs((mat3(u_InvView) * s).y - surfY) > 0.3) continue; // outra lamina d'agua
        sum += texelFetch(u_HdrTex, q, 0).rgb;
        weight += 1.0;
    }
    return sum / weight;
}

// Camada frontal dos blocos de mod sobre o translucido resolvido, com nevoa pela distancia do proprio bloco.
vec4 withFront(vec3 color, ivec2 px, vec3 rayDirW) {
    vec2 td = texelFetch(u_FbFrontTd, px, 0).rg;
    float fa = 1.0 - td.x;
    if (fa > 0.002) {
        float d = td.y / fa;
        mat2x3 fog = u_Underwater == 1 ? underwaterFog(rayDirW, d)
                   : u_FogMode > 0 ? vanilla_fog(d)
                   : air_fog_analytic(u_CamPos.y, rayDirW, d, max(eye_skylight, linear_step(16.0, 64.0, d)),
                                      get_fog_params(get_weather()));
        color = color * (1.0 - fa) + texelFetch(u_FbFront, px, 0).rgb * fog[1] + fog[0] * fa;
    }
    return vec4(max0(color), 1.0);
}

void main() {
    ivec2 px = ivec2(gl_FragCoord.xy);
    vec2 size = vec2(textureSize(u_HdrTex, 0));
    vec3 bg = texelFetch(u_HdrTex, px, 0).rgb;
    vec4 data = texelFetch(u_TransData, px, 0);
    // alpha 0 = mao (marcada pelo composite; a profundidade da mao nao serve debaixo d'agua por causa do overlay).
    if (abs(data.w) < 0.5 || texelFetch(u_HdrTex, px, 0).a < 0.5) {
        fragColor = vec4(bg, 1.0);
        return;
    }
    vec4 surf = texelFetch(u_TransColor, px, 0);
    float type = floor(abs(data.w));
    float sl, bl;
    if (type < 1.5) { // agua: sl15 * 32 + bl30 (ver terrain_sh_water.frag)
        float lqw = floor((abs(data.w) - type) / 0.9 * 512.0 + 0.5);
        sl = floor(lqw / 32.0) / 15.0;
        bl = mod(lqw, 32.0) / 30.0;
    } else {
        float lq = floor((abs(data.w) - type) / 0.9 * 256.0 + 0.5);
        sl = floor(lq / 16.0) / 15.0;
        bl = mod(lq, 16.0) / 15.0;
    }
    bool fromBelow = data.w < 0.0; // superficie da agua vista de baixo
    bool lodWater = type > 3.5; // fora da projecao real: distancias vem de u_LodWaterDist
    bool isWater = type < 1.5 || lodWater;
    bool vanilla = u_FogMode > 0; // fora do Photon: nevoa/ceu vanilla

    vec2 lodDist = lodWater ? texelFetch(u_LodWaterDist, px, 0).xy : vec2(0.0);
    vec3 viewPos = lodWater ? normalize(viewAt(v_Uv, 1.0)) * lodDist.x
                            : viewAt(v_Uv, texelFetch(u_TransDepth, px, 0).r);
    float tDist = length(viewPos);
    vec3 viewDir = viewPos / max(tDist, 1e-4);
    vec3 rayDirW = normalize(mat3(u_InvView) * viewDir);

    vec3 N = normalize(data.xyz);
    vec3 an = abs(N);
    vec3 geoN = an.y >= max(an.x, an.z) ? vec3(0.0, sign(N.y), 0.0)
              : (an.x >= an.z ? vec3(sign(N.x), 0.0, 0.0) : vec3(0.0, 0.0, sign(N.z)));
    if (isWater && !fromBelow && geoN.y == 0.0) {
        // Lateral: a onda nao pode virar a normal para longe da camera (F = 1 e reflexo escuro na borda da onda).
        N = normalize(N - rayDirW * max(0.15 - dot(N, -rayDirW), 0.0));
    }
    vec3 Nv = normalize(mat3(u_View) * N);
    vec3 geoNv = mat3(u_View) * geoN;

    // Debaixo d'agua, faces de agua que dao para bolsoes de ar (tunel de vidro): o composite ja aplicou a nevoa.
    if (isWater && !fromBelow && u_Underwater == 1) {
        fragColor = withFront(bg, px, rayDirW);
        return;
    }
    if (fromBelow && u_Underwater == 1) {
        // Superficie vista de baixo: janela de Snell, reflexao interna total e nevoa da agua ate a superficie.
        vec3 Nw = dot(N, rayDirW) > 0.0 ? -N : N;
        vec3 Rv = reflect(viewDir, mat3(u_View) * Nw);
        float hitDist;
        vec4 ssr = traceSsr(viewPos, Rv, ign(gl_FragCoord.xy + u_FrameOffset), size, hitDist);
        vec3 RvW = mat3(u_InvView) * Rv;
        mat2x3 rf = underwaterFog(RvW, hitDist); // agua no caminho superficie -> objeto refletido
        vec3 reflection = mix(underwaterFog(RvW, 1e4)[0], ssr.rgb * rf[1] + rf[0], ssr.a);
        vec3 c = reflection;
        vec3 Tdir = refract(rayDirW, Nw, 1.333);
        if (dot(Tdir, Tdir) > 0.0) {
            // Refracao em espaco de tela (como no Photon): so a inclinacao das ondas desloca a amostra.
            vec2 uv = v_Uv + (Nv.xy - geoNv.xy) * 0.7 / max(tDist, 1.0);
            if (clamp01(uv) != uv) uv = v_Uv;
            float Fu = 0.02 + 0.98 * pow5(1.0 - clamp01(dot(Tdir, -Nw)));
            c = texture(u_HdrTex, uv).rgb * (1.0 - Fu) + reflection * Fu;
        }
        mat2x3 uf = underwaterFog(rayDirW, tDist);
        fragColor = withFront(max0(c * uf[1] + uf[0]), px, rayDirW);
        return;
    }

    // Turbidez, reflexo e refracao reforcados so na superficie de cima: tuneis secos e aquarios veem pelas outras faces.
    bool top = isWater && !fromBelow && geoN.y > 0.5;

    // Refracao: desloca pela inclinacao das ondas, so se o ponto refratado ainda estiver atras da superficie.
    float oDepth = texelFetch(u_DepthTex, px, 0).r;
    float oDist = oDepth < 1.0 ? length(viewAt(v_Uv, oDepth)) : 1e3;
    vec2 refrUv = v_Uv + (Nv.xy - geoNv.xy) * clamp(oDist - tDist, 0.0, top ? 4.0 : 2.0) * REFRACTION_STRENGTH / max(tDist, 1.0);
    float rDepth = texture(u_DepthTex, refrUv).r;
    float rDist = rDepth < 1.0 ? length(viewAt(refrUv, rDepth)) : 1e3;
    if (clamp01(refrUv) != refrUv || rDist < tDist) { refrUv = v_Uv; rDist = oDist; }
    float refrType;
    if (top && !underWaterAt(ivec2(refrUv * size), refrType)) { refrUv = v_Uv; rDist = oDist; }
    vec3 refracted = texture(u_HdrTex, refrUv).rgb;
    float bDepth = min(texture(u_BackDepth, refrUv).r, texture(u_BackDepth, v_Uv).r); // saida da agua mais proxima (a refracao pode cair fora dela)
    float bDist = bDepth < 1.0 ? length(viewAt(refrUv, bDepth)) : 1e3;
    if (bDist <= tDist) bDist = rDist;
    float thickness = max(min(bDist, rDist) - tDist, 0.0);
    if (!lodWater && rDist >= 999.0) {
        // Agua real sobre o LOD (borda dos chunks reais / dither): o fundo esta so na distancia do LOD.
        float sa = texelFetch(u_SceneColor, px, 0).a;
        // A face de saida da agua limita o caminho: sem ela, o LOD vira "fundo" a centenas de blocos e fica preto.
        if (sa < -0.5) thickness = max(min(-sa, bDist) - tDist, 0.0);
    }
    if (lodWater) {
        // Agua distante (draw_distant_water do Photon): sem refracao, espessura ate o fundo do LOD.
        refracted = bg;
        thickness = lodDist.y;
    } else if (top && WATER_TURBIDITY > 0.0) {
        refracted = blurBottom(refracted, refrUv, size, thickness, tDist, (mat3(u_InvView) * viewPos).y);
    }

    // Laterais (cortinas de agua, paredes): sem face de saida valida a espessura explode e a absorcao vira preto.
    if (isWater && !lodWater && !top && thickness > 6.0) thickness = 1.5; // valor tipico de uma lamina, sem degrau para o vizinho

    // Reflexo: SSR com ceu (ocluido pelo skylight) quando o raio sai da tela.
    vec3 Rv = reflect(viewDir, Nv);
    vec3 Rw = mat3(u_InvView) * Rv;
    float hitDist = 0.0;
    // Agua do LOD: a cena so tem profundidade dos chunks reais, entao o reflexo e so do ceu.
    vec4 ssr = lodWater ? vec4(0.0) : traceSsr(viewPos, Rv, ign(gl_FragCoord.xy + u_FrameOffset), size, hitDist);
    vec3 skyDir = normalize(vec3(Rw.x, max(Rw.y, 0.02), Rw.z));
    vec3 sky = (vanilla ? vanilla_fog(1e4)[0] : atmosphere_scattering(skyDir, sun_color, sun_dir, moon_color, moon_dir)) * sqr(sl);
    vec3 reflection = mix(sky, ssr.rgb, ssr.a);

    float NoV = clamp01(dot(N, -rayDirW));
    float f0 = isWater ? 0.02 : 0.04;
    float F = (type > 2.5 && !lodWater) ? 0.0 : f0 + (1.0 - f0) * pow5(1.0 - NoV);
    if (top) F = 0.03 + 0.97 * sqr(sqr(1.0 - NoV));

    float skylight = max(eye_skylight, linear_step(16.0, 64.0, tDist));
    mat2x3 fog = vanilla ? vanilla_fog(tDist)
                         : air_fog_analytic(u_CamPos.y, rayDirW, tDist, skylight, get_fog_params(get_weather()));

    vec3 color;
    if (isWater) {
        float turbidity = top ? WATER_TURBIDITY : 0.0;
        float scattering = WATER_SCATTERING + 0.025 * turbidity;
        vec3 ext = WATER_ABSORPTION * (1.0 + 0.15 * turbidity) + scattering;
        float dist = max(thickness, 2.0 - cube(sl)); // distancia minima: agua sempre visivel
        vec3 T = exp(-ext * dist);
        vec3 albedo = scattering / ext;
        vec3 msf = 0.84 * albedo;
        float LoV = dot(ph_light_dir(), rayDirW);
        // Luz direta pela superficie (sombra da superficie) atenuada pela profundidade media; ceu isotropico.
        vec3 direct = light_color * surf.a * exp(-ext * 0.5 * dist) * smoothstep(0.0, 0.25, sl)
                    * (0.7 * henyey_greenstein_phase(LoV, 0.4) + 0.3 * isotropic_phase);
        // light_ambient do Photon: ceu + luz de bloco (blocklight_scale 6, cor padrao da luz de bloco).
        vec3 ambient = (sky_color * sl + 1.41 * 6.0 * from_srgb(vec3(1.0, 0.75, 0.63)) * sqr(bl)) * isotropic_phase;
        float brightness = (1.0 - exp(-0.33 * dist)) * max(bl, sl); // brightness_control do Photon
        vec3 under = refracted * T + (direct + ambient) * (1.0 - T) * albedo * (1.0 + msf / (1.0 - msf))
                   * (1.0 + 6.0 * sqr(T)) * brightness;
        color = under * (1.0 - F) + (reflection * F + surf.rgb) * fog[1] + fog[0] * F;
    } else {
        float alpha = surf.a;
        color = refracted * (1.0 - alpha) * (1.0 - F) + (surf.rgb + reflection * F) * fog[1] + fog[0] * alpha;
    }
    bool bad = any(isnan(color)) || any(isinf(color)); // NaN/Inf viram preto no tonemap: cai para o fundo sem agua
    if (u_Debug == 8) { // F7: R = fresnel, G = espessura/16, B = luz do ceu; magenta = NaN/Inf
        fragColor = vec4(bad ? vec3(1.0, 0.0, 1.0) : vec3(F, clamp01(thickness / 16.0), sl), 1.0);
        return;
    }
    if (bad) color = bg;
    fragColor = withFront(max0(color), px, rayDirW);
}
