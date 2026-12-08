#version 330 core

uniform sampler2D u_Lightmap;
uniform vec4 u_FogColor;
uniform float u_FogStart;
uniform float u_FogEnd;
uniform float u_FadeNearStart;
uniform float u_FadeNearEnd;

in vec4 v_Color;
in float v_Dist;
in vec3 v_RelPos;
flat in int v_Packed;

out vec4 fragColor;

#include "lod_mask.glsl"

void main() {
    if (lod_in_real_chunk(v_RelPos)) discard;
    if (v_Dist < u_FadeNearStart) {
        discard;
    }

    float nearAlpha = clamp((v_Dist - u_FadeNearStart) / max(1.0, u_FadeNearEnd - u_FadeNearStart), 0.0, 1.0);
    float fogRange = max(1.0, u_FogEnd - u_FogStart);
    float fogFactor = clamp((u_FogEnd - v_Dist) / fogRange, 0.0, 1.0);

    vec3 skyTint = texture(u_Lightmap, vec2(0.03125, 0.96875)).rgb;
    // Sombreamento simples de face + luz do ceu (antes embutido na cor pelo LodMesher).
    vec3 an = abs(cross(dFdx(v_RelPos), dFdy(v_RelPos)));
    float face = an.y >= max(an.x, an.z) ? 1.0 : (an.z >= an.x ? 0.86 : 0.74);
    float sky = 0.72 + 0.28 * float(v_Packed & 15) / 15.0;
    vec3 litColor = v_Color.rgb * (face * sky) * skyTint * 0.90;
    vec3 rgb = mix(u_FogColor.rgb, litColor, fogFactor);
    fragColor = vec4(rgb, nearAlpha);
}