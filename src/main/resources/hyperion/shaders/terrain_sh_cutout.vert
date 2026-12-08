#version 330 core

layout(location = 0) in vec3 a_Pos;
layout(location = 1) in vec2 a_TexCoord;
layout(location = 2) in vec4 a_Color;
layout(location = 3) in vec4 a_Light;

uniform mat4 u_ModelView;
uniform mat4 u_Projection;
uniform vec3 u_RegionOffset;
uniform vec3 u_CamPos;
uniform float u_Time;

out vec2 v_TexCoord;
out vec4 v_Color;
out vec2 v_LightCoord;
out vec3 v_RelPos;
out vec3 v_WorldPos;
out float v_FogDist;
flat out int v_Mat;

void main() {
    vec3 baseRel = a_Pos + u_RegionOffset;
    vec3 worldPos = baseRel + u_CamPos;

    float sat = abs(a_Color.g - a_Color.r) + abs(a_Color.g - a_Color.b);
    float isCross = step(0.05, 0.45 - abs(fract(a_Pos.x) - 0.5));
    float isFoliage = max(step(0.03, sat), isCross);
    float skyWave = smoothstep(0.30, 0.90, a_Light.y);

    float phase = worldPos.x * 1.45 + worldPos.z * 1.25 + worldPos.y * 0.85;
    float w1 = sin(u_Time * 2.4 + phase) + 0.35 * sin(u_Time * 4.7 + phase * 1.7);
    float w2 = cos(u_Time * 1.9 + phase * 0.9) + 0.35 * cos(u_Time * 3.9 + phase * 1.4);
    vec3 wind = vec3(w1 * 0.055, 0.0, w2 * 0.045) * (isFoliage * skyWave);

    vec3 relPos = baseRel + wind;
    vec4 viewPos = u_ModelView * vec4(relPos, 1.0);
    gl_Position = u_Projection * viewPos;

    v_TexCoord = a_TexCoord;
    v_Color = a_Color;
    v_LightCoord = a_Light.xy;
    v_RelPos = relPos;
    v_WorldPos = worldPos;
    v_FogDist = length(viewPos.xyz);
    v_Mat = int(a_Light.z * 255.0 + 0.5);
}