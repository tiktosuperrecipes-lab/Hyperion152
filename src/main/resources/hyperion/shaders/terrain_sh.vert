#version 330 core

layout(location = 0) in vec3 a_Pos;
layout(location = 1) in vec2 a_TexCoord;
layout(location = 2) in vec4 a_Color;
layout(location = 3) in vec4 a_Light;

uniform mat4 u_ModelView;
uniform mat4 u_Projection;
uniform vec3 u_RegionOffset;
uniform vec3 u_CamPos;

out vec2 v_TexCoord;
out vec4 v_Color;
out vec2 v_LightCoord;
out vec3 v_RelPos;
out vec3 v_WorldPos;
out float v_FogDist;
flat out int v_Mat;

void main() {
    vec3 relPos = a_Pos + u_RegionOffset;
    vec4 viewPos = u_ModelView * vec4(relPos, 1.0);
    gl_Position = u_Projection * viewPos;

    v_TexCoord = a_TexCoord;
    v_Color = a_Color;
    v_LightCoord = a_Light.xy;
    v_RelPos = relPos;
    v_WorldPos = relPos + u_CamPos;
    v_FogDist = length(viewPos.xyz);
    v_Mat = int(a_Light.z * 255.0 + 0.5);
}