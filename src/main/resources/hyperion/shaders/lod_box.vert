#version 330 core

// Caixa de um grupo de setores do LOD, so para o teste de oclusao (LodOcclusion).
layout(location = 0) in vec3 a_Pos;

uniform mat4 u_Mvp;
uniform vec3 u_BoxMin;
uniform vec3 u_BoxMax;

void main() {
    gl_Position = u_Mvp * vec4(mix(u_BoxMin, u_BoxMax, a_Pos), 1.0);
}
