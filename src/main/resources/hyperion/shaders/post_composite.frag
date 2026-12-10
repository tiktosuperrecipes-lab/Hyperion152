#version 330 core

uniform sampler2D u_SceneTex;
uniform sampler2D u_DepthTex;
uniform sampler2D u_CloudTex;
uniform sampler2D u_AoTex;
uniform mat4 u_InvProj;
uniform mat4 u_InvView;
uniform int u_PhotonActive;
uniform vec2 u_EnvTexel;
uniform float u_FarDist;
uniform int u_VlActive;
uniform sampler2D u_HandDepth; // profundidade da cena depois da mao (so a mao)
uniform int u_HasHand;
uniform int u_Debug; // DebugView (F7): 1 = sem AO, 5 = sem nevoa/nuvens no terreno
uniform float u_FrameOffset;
uniform int u_Dimension;
uniform mat4 u_Proj;
uniform mat4 u_View;
uniform vec3 u_LightDir;      // direcao da luz das sombras (ShadowRenderer)
uniform mat4 u_ShadowMatrix;
uniform float u_ShadowDist;
uniform int u_ShadowValid;
uniform sampler2D u_TransData;  // G-buffer translucido (PostWater): w = tipo + luz
uniform sampler2D u_TransDepth;
uniform int u_HasTrans;
uniform sampler2D u_FbCovTex;   // cobertura (a^2) dos translucidos fallback de mod, rgb linear pre-multiplicado na cena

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
#include "ph_sky.glsl"
#include "ph_weather.glsl"
#include "ph_fog.glsl"
#include "ph_sky_extras.glsl"
#include "ph_vanilla_fog.glsl"
#include "ph_shadow_distort.glsl"
#include "ph_underwater.glsl"

// Peso do shadow map no terreno (get_shadow_distance_fade do Photon, igual ao de ph_shadows).
float shadowMapWeight(vec3 rel) {
    if (u_ShadowValid != 1) return 0.0;
    vec2 scr = ph_distort_shadow((u_ShadowMatrix * vec4(rel, 1.0)).xy);
    float e = max(max(abs(scr.x), abs(scr.y)), dot(rel, rel) / (u_ShadowDist * u_ShadowDist));
    e *= e; e *= e; e *= e; e *= e; e *= e;
    return 1.0 - linear_step(0.1, 1.0, e);
}

vec3 viewToScreen(vec3 v) { vec4 c = u_Proj * vec4(v, 1.0); return (c.xyz / c.w) * 0.5 + 0.5; }
float linearViewDepth(float d) {
    vec2 zw = (d * 2.0 - 1.0) * u_InvProj[2].zw + u_InvProj[3].zw;
    return -zw.x / zw.y;
}

// Sombras distantes por raymarch na tela (raymarch_shadow do Photon, SHADOW_SSRT_STEPS = 10). 1 = iluminado.
float ssrtShadow(vec3 originScreen, vec3 originView, vec3 dirView, float dither) {
    const int STEPS = 10;
    vec3 dirScreen = normalize(viewToScreen(originView + dirView) - originScreen);
    float rayLen = min_of(abs(sign(dirScreen) - originScreen) / max(abs(dirScreen), vec3(eps)));
    rayLen = min(rayLen, max(0.1, exp(-max0(length(originView) * 0.025 - 1.0))));
    float stepLen = rayLen / (exp2(float(STEPS)) - 1.0);
    vec2 res = vec2(textureSize(u_DepthTex, 0));
    vec3 pos = originScreen + length(1.0 / res) * dirScreen;
    for (int i = 0; i < STEPS; ++i) {
        stepLen *= 2.0;
        vec3 st = dirScreen * stepLen;
        vec3 dp = pos + dither * st;
        pos += st;
        if (clamp01(dp) != dp) break;
        float d = texelFetch(u_DepthTex, ivec2(dp.xy * res), 0).x;
        float dz = linearViewDepth(dp.z) - linearViewDepth(d);
        if (d < dp.z && abs(10.0 - dz) < 10.0) return 0.0;
    }
    return 1.0;
}

// Cena vanilla (LDR, sRGB) -> radiancia linear Rec.2020 na escala do ceu do Photon.
const float SCENE_EXPOSURE = 1.5;

vec3 linearize(vec3 c) {
    return pow(max(c, vec3(0.0)), vec3(2.2)) * rec709_to_rec2020 * SCENE_EXPOSURE;
}

// x = AO, y = visibilidade do sol da luz volumetrica.
vec2 sampleAoBilateral(vec2 off, float centerDepth, float tapWeight, inout float wSum) {
    vec2 nuv = clamp(v_Uv + off, vec2(0.001), vec2(0.999));
    float nd = texture(u_DepthTex, nuv).r;
    float w = exp(-abs(nd - centerDepth) * 1800.0) * tapWeight;
    wSum += w;
    return texture(u_AoTex, nuv).ra * w;
}

// Upsample bilinear das nuvens (meia resolucao) que so mistura texels do mesmo tipo (ceu x terreno),
// evitando halos nas silhuetas.
vec4 sampleClouds(bool wantSky) {
    vec2 size = vec2(textureSize(u_CloudTex, 0));
    vec2 p = v_Uv * size - 0.5;
    ivec2 base = ivec2(floor(p));
    ivec2 maxI = ivec2(size) - 1;
    vec4 acc = vec4(0.0);
    float wSum = 0.0;
    // Reconstrucao gaussiana 4x4: suaviza o ruido do dither do raymarch em meia resolucao.
    for (int k = 0; k < 16; ++k) {
        ivec2 c = base + ivec2(k & 3, k >> 2) - 1;
        ivec2 cc = clamp(c, ivec2(0), maxI);
        vec2 d = vec2(c) - p;
        float wb = exp(-0.9 * dot(d, d));
        float skyFlag = texelFetch(u_AoTex, cc, 0).g;
        float w = wb * ((wantSky ? skyFlag : 1.0 - skyFlag) + 1e-3);
        acc += texelFetch(u_CloudTex, cc, 0) * w;
        wSum += w;
    }
    vec4 clouds = acc / max(wSum, 1e-6);
    clouds.rgb += u_Lightning * 4.0 * isotropic_phase * (1.0 - clouds.a); // clarao de relampago
    return clouds;
}

vec3 applyVanillaFog(vec3 color, float dist) {
    mat2x3 fog = vanilla_fog(dist);
    return color * fog[1] + fog[0];
}

void main() {
    vec4 sceneSample = texture(u_SceneTex, v_Uv);
    float depth = texture(u_DepthTex, v_Uv).r;
    // Debaixo d'agua o overlay vanilla grava profundidade na tela toda durante a passada da mao: so conta como mao
    // o pixel com alpha vanilla (0..1) sobre algo solido; terreno/LOD (alpha fora de 0..1) e ceu seguem o fluxo normal.
    bool overlayOnly = u_Underwater == 1 && (sceneSample.a > 1.05 || sceneSample.a < 0.0 || depth >= 1.0);
    if (u_HasHand == 1 && !overlayOnly && texture(u_HandDepth, v_Uv).r < 1.0) {
        // Mao: ja iluminada pelo entity_sh (codificada no espaco vanilla); sem nevoa/AO/nuvens. alpha 0 = mao (post_water).
        fragColor = vec4(linearize(sceneSample.rgb), 0.0);
        return;
    }

    bool isSolid = depth < 1.0;
    bool isLod = !isSolid && (sceneSample.a < -0.5);
    bool isSky = !isSolid && !isLod;

    vec4 rayView = u_InvProj * vec4(v_Uv * 2.0 - 1.0, 1.0, 1.0);
    vec3 rayDir = normalize((u_InvView * vec4(normalize(rayView.xyz / rayView.w), 0.0)).xyz);

    // Terreno/LOD ja chegam em HDR linear Rec.2020 (alpha > 1.05 ou distancia do LOD); o resto e vanilla sRGB.
    bool isLinear = isLod || sceneSample.a > 1.05;
    vec3 color = isLinear ? sceneSample.rgb : linearize(sceneSample.rgb);
    float dist = 1e6;
    float vlVis = texture(u_AoTex, v_Uv).a;

    if (isSolid) {
        float wSum = 1.0;
        vec2 aoSum = texture(u_AoTex, v_Uv).ra;
        aoSum += sampleAoBilateral(vec2( u_EnvTexel.x, 0.0), depth, 1.0, wSum);
        aoSum += sampleAoBilateral(vec2(-u_EnvTexel.x, 0.0), depth, 1.0, wSum);
        aoSum += sampleAoBilateral(vec2(0.0,  u_EnvTexel.y), depth, 1.0, wSum);
        aoSum += sampleAoBilateral(vec2(0.0, -u_EnvTexel.y), depth, 1.0, wSum);
        aoSum += sampleAoBilateral(vec2( u_EnvTexel.x,  u_EnvTexel.y), depth, 0.7, wSum);
        aoSum += sampleAoBilateral(vec2(-u_EnvTexel.x,  u_EnvTexel.y), depth, 0.7, wSum);
        aoSum += sampleAoBilateral(vec2( u_EnvTexel.x, -u_EnvTexel.y), depth, 0.7, wSum);
        aoSum += sampleAoBilateral(vec2(-u_EnvTexel.x, -u_EnvTexel.y), depth, 0.7, wSum);
        float ao = aoSum.x / wSum;
        vlVis = aoSum.y / wSum;
        vec4 vp = u_InvProj * vec4(v_Uv * 2.0 - 1.0, depth * 2.0 - 1.0, 1.0);
        vec3 viewPos = vp.xyz / vp.w;
        dist = length(viewPos);

        // Alpha do terreno: fracoes de sol e emissao (ph_output). AO so no ambiente, como no Photon.
        // So 4..5.5 e empacotado; overlays vanilla com blend (ex.: agua na tela) misturam o alpha e invalidam as fracoes.
        float packedFrac = (isLinear && sceneSample.a >= 4.0 && sceneSample.a < 5.5) ? floor((sceneSample.a - 4.0) * 256.0 + 0.5) : 0.0;
        float sunFrac = floor(packedFrac / 16.0) / 15.0;
        float emFrac = mod(packedFrac, 16.0) / 15.0;
        float lightMul = u_Debug != 1 ? mix(ao, 1.0, clamp01(sunFrac + emFrac)) : 1.0;
        // Fora do shadow map: sombras SSRT do Photon sobre a parte do sol.
        if (sunFrac > 0.0 && u_Debug != 2) {
            vec3 rel = (u_InvView * vec4(viewPos, 1.0)).xyz;
            float w = 1.0 - shadowMapWeight(rel);
            if (w > 0.0) {
                float dither = ign(gl_FragCoord.xy + u_FrameOffset);
                vec3 jitter = 0.03 * (vec3(ign(gl_FragCoord.xy.yx + 17.0 * u_FrameOffset), dither, fract(dither * 7.13)) * 2.0 - 1.0);
                vec3 dirView = normalize(mat3(u_View) * u_LightDir + jitter);
                lightMul -= sunFrac * w * (1.0 - ssrtShadow(vec3(v_Uv, depth), viewPos, dirView, dither));
            }
        }
        color *= max(lightMul, 0.0);
        if (u_Debug == 6) { fragColor = vec4(vec3(isLinear && sceneSample.a < 5.5 ? sunFrac : 0.5), 1.0); return; } // diagnostico
    } else if (isLod) {
        dist = -sceneSample.a;
    }

    if (u_Underwater == 1) {
        // Nevoa so ate a superficie: atras dela (ar) o post_water resolve a superficie vista de baixo.
        bool behindSurface = u_HasTrans == 1 && texture(u_TransData, v_Uv).w < -0.5
                          && texture(u_TransDepth, v_Uv).r < depth;
        if (!behindSurface) {
            mat2x3 fog = underwaterFog(rayDir, isSky ? 1e4 : dist);
            color = color * fog[1] + fog[0];
        } else if (isSky && u_Dimension == 0) {
            // Ceu do Photon pela janela de Snell (o vanilla desenha o proprio ceu com a camera na agua).
            color = draw_sky_photon(rayDir, atmosphere_scattering(rayDir, sun_color, sun_dir, moon_color, moon_dir));
            vec4 clouds = sampleClouds(true);
            color = color * clouds.a + clouds.rgb;
        }
    } else if (u_PhotonActive == 1) {
        vec3 weather = get_weather();
        FogParams fp = get_fog_params(weather);
        float sunVis = u_VlActive == 1 ? vlVis : -1.0;
        float far = u_FarDist;
        float edge = isSky ? 1.0 : smoothstep(far * 0.82, far, dist);

        vec3 sky = vec3(0.0);
        if (edge > 0.0) {
            vec3 atmosphere = atmosphere_scattering(rayDir, sun_color, sun_dir, moon_color, moon_dir);
            sky = draw_sky_photon(rayDir, atmosphere);
            vec4 cirrus = draw_cirrus(rayDir, weather);
            sky = sky * cirrus.a + cirrus.rgb;
            sky += draw_aurora(rayDir, ign(gl_FragCoord.xy + u_FrameOffset));
            vec4 clouds = sampleClouds(true);
            sky = sky * clouds.a + clouds.rgb;
            mat2x3 skyFog = air_fog_vl(u_CamPos.y, rayDir, far, 1.0, fp, sunVis);
            sky = sky * skyFog[1] + skyFog[0];
            sky = draw_rainbows(sky, rayDir, 1e4, weather);
            float cave = linear_step(63.0, 50.0, u_CamPos.y) * (1.0 - eye_skylight);
            sky *= 1.0 - cave * smoothstep(-0.1, 0.1, 0.4 - rayDir.y);
        }

        if (isSky) {
            // Chuva/particulas sem profundidade sobre o ceu: rgb pre-multiplicado, alpha = a^2.
            float fbCov = sqrt(clamp01(texture(u_FbCovTex, v_Uv).r));
            if (fbCov > 0.004) {
                // Bloco translucido de mod (fallback) sobre o ceu: ja em HDR linear, so compoe sobre o ceu.
                color = sky * (1.0 - fbCov) + sceneSample.rgb;
            } else {
                float cov = sqrt(clamp01(sceneSample.a));
                vec3 overlay = cov > 0.004 ? linearize(sceneSample.rgb / cov) * cov : vec3(0.0);
                color = sky * (1.0 - cov) + overlay;
            }
        } else {
            if (u_Debug != 5) {
                vec4 clouds = sampleClouds(false);
                color = color * clouds.a + clouds.rgb;
                float skylight = max(eye_skylight, linear_step(16.0, 64.0, dist));
                mat2x3 fog = air_fog_vl(u_CamPos.y, rayDir, dist, skylight, fp, sunVis);
                color = color * fog[1] + fog[0];
                color = draw_rainbows(color, rayDir, dist, weather);
            }
            color = mix(color, sky, edge);
        }
    } else if (u_FogMode > 0) {
        if (isSky) {
            if (u_Dimension == 1) color = draw_end_sky(rayDir);
            else if (u_FogParams.w > 0.5) color = applyVanillaFog(color, 1e4);
        } else {
            color = applyVanillaFog(color, dist);
        }
    }

    // Saida HDR linear: TAA, exposicao, bloom e tonemap vem depois.
    fragColor = vec4(max(color, vec3(0.0)), 1.0);
}
