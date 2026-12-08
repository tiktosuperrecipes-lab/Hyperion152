#version 330 core

layout(location = 0) in vec3 a_Pos;
layout(location = 1) in vec4 a_Color;

uniform mat4 u_ModelView;
uniform mat4 u_Projection;
uniform vec3 u_RegionOffset;

out vec4 v_Color;
out float v_Dist;
out vec3 v_RelPos;
flat out int v_Packed;

void main() {
    vec3 relPos = a_Pos + u_RegionOffset;
    vec4 viewPos = u_ModelView * vec4(relPos, 1.0);
    gl_Position = u_Projection * viewPos;

    v_Color = a_Color;
    v_Dist = length(relPos.xz);
    v_RelPos = relPos;
    v_Packed = int(a_Color.a * 255.0 + 0.5);
}