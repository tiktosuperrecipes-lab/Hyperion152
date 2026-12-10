#version 330 compatibility

// Blocos fallback (display lists do RenderBlocks: escadas, cercas, quartzo, mods...) no shadow map.
// A modelview contem so a translacao regiao - camera, entao gl_ModelViewMatrix * gl_Vertex = posicao relativa.
uniform mat4 u_ShadowMatrix;

out vec2 v_TexCoord;
out vec3 v_ShadowPos; // clip sem distorcao (para corrigir a profundidade por fragmento)
out vec2 v_DistXY;

#include "ph_shadow_distort.glsl"

void main() {
    vec4 p = u_ShadowMatrix * vec4((gl_ModelViewMatrix * gl_Vertex).xyz, 1.0);
    v_ShadowPos = p.xyz;
    p.xy = ph_distort_shadow(p.xy);
    v_DistXY = p.xy;
    gl_Position = p;
    v_TexCoord = gl_MultiTexCoord0.xy;
}
