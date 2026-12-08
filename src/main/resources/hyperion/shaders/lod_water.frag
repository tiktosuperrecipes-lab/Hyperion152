#version 330 core

// Superficie da agua do LOD no G-buffer da agua (equivalente ao dh_water do Photon): grava normal das ondas,
// brilho do sol e luz como a agua real; distancia e espessura ate o fundo vao a parte (fora da projecao real).
// post_water.frag resolve absorcao, reflexo do ceu e especular igual a agua dos chunks reais.

uniform float u_FadeNearStart;
uniform vec3 u_LightDir;
uniform float u_DayFactor;
uniform float u_Time;
uniform vec3 u_CamPos;          // camera mod 256: mesma fase das ondas da agua real
uniform mat4 u_ModelView;
uniform sampler2D u_SceneColor; // alpha < 0 = distancia do LOD opaco (fundo/margem)
uniform sampler2D u_SceneDepth; // profundidade da geometria real
uniform float u_RealP10;        // projecao real: profundidade -> distancia de vista
uniform float u_RealP14;

in vec4 v_Color;
in float v_Dist;
in vec3 v_RelPos;
flat in int v_Packed;

layout(location = 0) out vec4 o_Color;   // rgb = brilho do sol, a = visibilidade do sol
layout(location = 1) out vec4 o_Data;    // normal das ondas, w = 4 (agua do LOD) + 0.9 * sl15 * 16 / 256
layout(location = 2) out vec4 o_LodDist; // x = distancia ate a superficie, y = espessura ate o fundo

#include "ph_common.glsl"
#include "ph_lighting.glsl"
#include "ph_shadows.glsl"
#include "ph_water.glsl"
#include "lod_mask.glsl"

void main() {
    if (lod_in_real_chunk(v_RelPos)) discard;
    if (v_Dist < u_FadeNearStart) discard;

    ivec2 px = ivec2(gl_FragCoord.xy);
    float dist = length(v_RelPos);
    float viewZ = -(u_ModelView * vec4(v_RelPos, 1.0)).z;

    // Oclusao manual: a profundidade do LOD nao esta no depth buffer da cena.
    float layer = 1e3;
    float d = texelFetch(u_SceneDepth, px, 0).r;
    if (d < 1.0) {
        float realZ = u_RealP14 / (d * 2.0 - 1.0 + u_RealP10);
        if (realZ < viewZ - 0.05) discard; // chunk real na frente
        layer = (realZ - viewZ) * dist / max(viewZ, 1e-3);
    } else {
        float a = texelFetch(u_SceneColor, px, 0).a;
        if (a < -0.5) {
            float lodDist = -a;
            if (lodDist < dist - (0.5 + 0.002 * dist)) discard; // terreno LOD na frente
            layer = max(lodDist - dist, 0.0);
        }
    }

    float sl = float(v_Packed & 15) / 15.0;
    vec3 N = vec3(0.0, 1.0, 0.0);
    vec3 V = normalize(-v_RelPos);
    vec3 rippleN = ph_water_normal(v_RelPos + u_CamPos, N, V, sl, u_Time);

    float shadow = ph_cloud_shadow(v_RelPos);
    vec3 H = normalize(u_LightDir + V);
    const float specN = 1800.0;
    float Fs = 0.02 + 0.98 * pow5(1.0 - clamp01(dot(V, H)));
    float spec = (specN + 8.0) / (8.0 * pi) * pow(clamp01(dot(rippleN, H)), specN) * Fs
               * clamp01(dot(rippleN, u_LightDir)) * shadow;

    float lq = 0.9 * (float(v_Packed & 15) * 16.0) / 256.0;
    o_Color = vec4(ph_light_color() * spec, shadow);
    o_Data = vec4(rippleN, 4.0 + lq);
    o_LodDist = vec4(dist, layer, 0.0, 0.0);
}
