#version 330 core

layout(location = 0) in vec3 a_Pos;
layout(location = 1) in vec2 a_TexCoord;
layout(location = 2) in vec4 a_Color;
layout(location = 3) in vec4 a_Light;

uniform mat4 u_ShadowMatrix;
uniform vec3 u_RegionOffset;
uniform int u_ShadowDistort; // 1 = shadow map (0 no passe de faces de tras da agua, que usa a MVP da camera)

out vec2 v_TexCoord;
out vec4 v_Color;
flat out int v_Mat;

#include "ph_shadow_distort.glsl"

void main() {
    vec4 p = u_ShadowMatrix * vec4(a_Pos + u_RegionOffset, 1.0);
    if (u_ShadowDistort == 1) p.xy = ph_distort_shadow(p.xy);
    gl_Position = p;
    v_TexCoord = a_TexCoord;
    v_Color = a_Color;
    v_Mat = int(a_Light.z * 255.0 + 0.5);
}
