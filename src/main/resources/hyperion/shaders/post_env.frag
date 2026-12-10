#version 330 core

uniform sampler2D u_DepthTex;
uniform sampler2D u_SceneTex;
uniform mat4 u_InvProj;
uniform mat4 u_Proj;
uniform mat4 u_InvView;
uniform int u_EnableClouds;
uniform vec2 u_TexelSize;
uniform float u_FrameOffset;
uniform float u_VlSkyDist;

in vec2 v_Uv;
flat in vec3 v_SunColor;
flat in vec3 v_MoonColor;
flat in vec3 v_LightColor;
flat in vec3 v_SkyColor;

layout(location = 0) out vec4 o_Cloud; // rgb = espalhamento das nuvens, a = transmitancia
layout(location = 1) out vec4 o_Ao;    // r = AO (GTAO), g = 1 se o pixel ve o ceu, b = ambient SSS

#define sun_color v_SunColor
#define moon_color v_MoonColor
#define sky_color v_SkyColor

#include "ph_common.glsl"
#include "ph_uniforms.glsl"
#include "ph_atmosphere.glsl"
#include "ph_weather.glsl"
#include "ph_clouds.glsl"
#include "ph_vl.glsl"

vec3 getViewPos(vec2 uv, float d) {
    vec4 ndc = vec4(uv * 2.0 - 1.0, d * 2.0 - 1.0, 1.0);
    vec4 vp = u_InvProj * ndc;
    return vp.xyz / vp.w;
}

// GTAO do Photon Shaders v1.4 (lighting/ao/gtao.glsl), com normal reconstruida da profundidade. Uso pessoal.
#ifndef GTAO_ENABLED
#define GTAO_ENABLED 1
#endif
#ifndef GTAO_SLICES
#define GTAO_SLICES 2
#endif
const int GTAO_HORIZON_STEPS = 3;
const float GTAO_RADIUS = 2.0;
const float GTAO_FALLOFF_START = 0.75;

vec2 viewToScreen(vec3 v) {
    vec4 c = u_Proj * vec4(v, 1.0);
    return c.xy / c.w * 0.5 + 0.5;
}

float fast_acos(float x) {
    float res = (0.0464619 * abs(x) - 0.201877) * abs(x) + 1.57018;
    res *= sqrt(1.0 - abs(x));
    return x >= 0.0 ? res : pi - res;
}

float integrate_arc(vec2 h, float n, float cos_n) {
    vec2 tmp = cos_n + 2.0 * h * sin(n) - cos(2.0 * h - n);
    return 0.25 * (tmp.x + tmp.y);
}

// Posicao de vista no centro exato de um texel de profundidade (evita deslocar a posicao para fora do plano).
vec3 texelViewPos(ivec2 t, out float d) {
    vec2 size = vec2(textureSize(u_DepthTex, 0));
    t = clamp(t, ivec2(0), ivec2(size) - 1);
    d = texelFetch(u_DepthTex, t, 0).r;
    return getViewPos((vec2(t) + 0.5) / size, d);
}

vec3 reconstructNormal(ivec2 ct, vec3 viewPos) {
    float d;
    vec3 pxL = texelViewPos(ct - ivec2(1, 0), d);
    vec3 pxR = texelViewPos(ct + ivec2(1, 0), d);
    vec3 pxD = texelViewPos(ct - ivec2(0, 1), d);
    vec3 pxU = texelViewPos(ct + ivec2(0, 1), d);
    vec3 dx = abs(pxR.z - viewPos.z) < abs(viewPos.z - pxL.z) ? (pxR - viewPos) : (viewPos - pxL);
    vec3 dy = abs(pxU.z - viewPos.z) < abs(viewPos.z - pxD.z) ? (pxU - viewPos) : (viewPos - pxD);
    vec3 cr = cross(dx, dy);
    float cl = dot(cr, cr);
    return cl > 1e-30 ? cr * inversesqrt(cl) : normalize(-viewPos);
}

float maxHorizonAngle(vec3 sliceDir, vec3 viewerDir, vec2 uv, ivec2 ct, vec3 viewPos, float radius, float dither) {
    vec2 size = vec2(textureSize(u_DepthTex, 0));
    float stepSize = (GTAO_RADIUS / float(GTAO_HORIZON_STEPS)) * radius;
    vec2 rayStep = viewToScreen(viewPos + sliceDir * stepSize) - uv;
    vec2 rayPos = uv + rayStep * (dither + max(1.0 / size.x, 1.0 / size.y) / max(length(rayStep), 1e-6));
    float maxCos = -1.0;
    for (int i = 0; i < GTAO_HORIZON_STEPS; ++i, rayPos += rayStep) {
        ivec2 t = ivec2(clamp01(rayPos) * size);
        if (t == ct) continue;
        float d;
        vec3 offset = texelViewPos(t, d) - viewPos;
        if (d >= 1.0) continue;
        float lenSq = dot(offset, offset);
        float norm = inversesqrt(lenSq);
        float falloff = linear_step(GTAO_FALLOFF_START * GTAO_RADIUS, GTAO_RADIUS, lenSq * norm / radius);
        float cosTheta = mix(dot(viewerDir, offset) * norm, -1.0, falloff);
        maxCos = max(cosTheta, maxCos);
    }
    return fast_acos(clamp(maxCos, -1.0, 1.0));
}

// Retorna (ao, ambient_sss).
vec2 computeGtao(vec2 uv, ivec2 ct, vec3 viewPos, vec3 viewNormal, vec2 dither) {
    float ao = 0.0, ambientSss = 0.0;
    vec3 viewerDir = normalize(-viewPos);
    vec3 viewerRight = normalize(cross(vec3(0.0, 1.0, 0.0), viewerDir));
    vec3 viewerUp = cross(viewerDir, viewerRight);
    mat3 localToView = mat3(viewerRight, viewerUp, viewerDir);
    float radius = max(0.25 + 0.75 * smoothstep(0.0, 81.0, dot(viewPos, viewPos)), 0.5);

    for (int i = 0; i < GTAO_SLICES; ++i) {
        float sliceAngle = (float(i) + dither.x) * (pi / float(GTAO_SLICES));
        vec3 sliceDir = vec3(cos(sliceAngle), sin(sliceAngle), 0.0);
        vec3 viewSliceDir = localToView * sliceDir;
        vec3 orthoDir = viewSliceDir - dot(viewSliceDir, viewerDir) * viewerDir;
        vec3 axis = cross(viewSliceDir, viewerDir);
        vec3 projNormal = viewNormal - axis * dot(viewNormal, axis);
        float lenSq = max(dot(projNormal, projNormal), 1e-6);
        float norm = inversesqrt(lenSq);
        float sgnGamma = sign(dot(orthoDir, projNormal));
        float cosGamma = clamp01(dot(projNormal, viewerDir) * norm);
        float gamma = sgnGamma * fast_acos(cosGamma);

        vec2 h;
        h.x = maxHorizonAngle(-viewSliceDir, viewerDir, uv, ct, viewPos, radius, dither.y);
        h.y = maxHorizonAngle(viewSliceDir, viewerDir, uv, ct, viewPos, radius, dither.y);
        ambientSss += max0(h.y - half_pi) * rcp_pi;
        h = gamma + clamp(vec2(-1.0, 1.0) * h - gamma, -half_pi, half_pi);
        ao += integrate_arc(h, gamma, cosGamma) * lenSq * norm;
    }
    const float albedo = 0.2; // multibounce
    ao /= float(GTAO_SLICES);
    ambientSss /= float(GTAO_SLICES);
    ao /= albedo * ao + (1.0 - albedo);
    return clamp01(vec2(ao, ambientSss));
}

void main() {
    // Texel de resolucao cheia representado por este pixel de meia resolucao (profundidade e posicao coerentes).
    vec2 fullSize = vec2(textureSize(u_DepthTex, 0));
    ivec2 ct = min(ivec2(v_Uv * fullSize), ivec2(fullSize) - 1);
    vec2 cuv = (vec2(ct) + 0.5) / fullSize;
    float depth;
    vec3 viewPos = texelViewPos(ct, depth);
    float sceneAlpha = texelFetch(u_SceneTex, ct, 0).a;
    bool isSolid = depth < 1.0;
    bool isLod = !isSolid && sceneAlpha < -0.5;

    vec2 ao = vec2(1.0, 0.0);
#if GTAO_ENABLED
    if (isSolid) {
        vec2 dither = vec2(ign(gl_FragCoord.xy + u_FrameOffset), ign(gl_FragCoord.xy + vec2(47.0, 17.0) + u_FrameOffset));
        ao = computeGtao(cuv, ct, viewPos, reconstructNormal(ct, viewPos), dither);
    }
#endif
    vec4 rayView = u_InvProj * vec4(v_Uv * 2.0 - 1.0, 1.0, 1.0);
    vec3 rayDir = normalize((u_InvView * vec4(normalize(rayView.xyz / rayView.w), 0.0)).xyz);
    float vlDist = isSolid ? length(viewPos) : (isLod ? -sceneAlpha : u_VlSkyDist);
    float vl = vl_visibility(rayDir, vlDist, u_CamPos.y, ign(gl_FragCoord.xy + vec2(13.0, 71.0) + u_FrameOffset));
    o_Ao = vec4(ao.x, (isSolid || isLod) ? 0.0 : 1.0, ao.y, vl);

    vec4 cloudOut = vec4(0.0, 0.0, 0.0, 1.0);
    if (u_EnableClouds == 1) {
        float terrainDist = isSolid ? length(viewPos) * CLOUDS_SCALE : (isLod ? -sceneAlpha * CLOUDS_SCALE : -1.0);
        vec3 viewer = vec3(0.0, planet_radius + CLOUDS_SCALE * (u_CamPos.y - 63.0), 0.0);
        CloudParams cp = get_cloud_params(get_weather());
        cloudOut = draw_cumulus(viewer, rayDir, terrainDist, ign(gl_FragCoord.xy + u_FrameOffset), cp);
    }
    o_Cloud = cloudOut;
}
