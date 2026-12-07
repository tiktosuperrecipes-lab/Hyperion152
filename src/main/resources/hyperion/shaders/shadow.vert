#version 330 core

layout(location = 0) in vec3 a_Pos;
layout(location = 1) in vec2 a_TexCoord;

uniform mat4 u_ShadowMatrix;
uniform vec3 u_RegionOffset;

out vec2 v_TexCoord;

void main() {
    gl_Position = u_ShadowMatrix * vec4(a_Pos + u_RegionOffset, 1.0);
    v_TexCoord = a_TexCoord;
}