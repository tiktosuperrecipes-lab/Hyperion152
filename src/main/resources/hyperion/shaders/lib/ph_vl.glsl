// Luz volumetrica (VL) e raios crepusculares no estilo do Photon: visibilidade media do sol ao longo do raio,
// ponderada pela densidade da nevoa aerea, a partir do shadow map (opacos) e do mapa de sombra das nuvens.
// O resultado escala so o termo de sol de air_fog_vl (ph_fog.glsl).

uniform sampler2DShadow u_VlShadow;
uniform sampler2D u_VlCloudShadow;
uniform mat4 u_VlShadowMatrix;

#include "ph_shadow_distort.glsl"
uniform vec3 u_VlLightDir;
uniform int u_VlActive;

#ifndef VL_STEPS
#define VL_STEPS 12
#endif
const float VL_MAX_DIST = 384.0;

float vl_cloud_shadow(vec3 rel) {
    vec3 L = u_VlLightDir;
    float fade = smoothstep(0.05, 0.15, L.y);
    if (fade <= 0.0) return 1.0;
    vec2 q = (rel.xz - L.xz * (rel.y / L.y)) / 256.0;
    q /= 1.0 + length(q);
    return mix(1.0, texture(u_VlCloudShadow, q * 0.5 + 0.5).r, 0.8 * fade);
}

// dir: direcao de mundo do raio; len: distancia ate a superficie (ou o ceu); cam_y: altura da camera.
float vl_visibility(vec3 dir, float len, float cam_y, float dither) {
    if (u_VlActive == 0) return 1.0;
    len = min(len, VL_MAX_DIST);
    float vis = 0.0, wsum = 0.0;
    for (int i = 0; i < VL_STEPS; ++i) {
        float x = (float(i) + dither) / float(VL_STEPS);
        float t = len * x * x;               // mais amostras perto da camera
        vec3 p = dir * t;
        float y = cam_y + p.y;
        float w = (exp2(-max0(y - 70.0) / 7.0) + 0.3 * exp2(-max0(y - 93.0) / 30.0)) * x;
        vec3 sp = (u_VlShadowMatrix * vec4(p, 1.0)).xyz;
        sp.xy = ph_distort_shadow(sp.xy);
        sp = sp * 0.5 + 0.5;
        float s = (clamp01(sp) == sp) ? texture(u_VlShadow, sp) : eye_skylight;
        vis += w * s * vl_cloud_shadow(p);
        wsum += w;
    }
    return wsum > 0.0 ? vis / wsum : 1.0;
}
