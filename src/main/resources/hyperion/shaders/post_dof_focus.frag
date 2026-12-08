#version 330 core

// Distancia de foco (centro da tela, sem a mao) suavizada no tempo, como o centerDepthSmooth do Photon.
uniform sampler2D u_DepthTex;
uniform sampler2D u_PrevFocus;
uniform mat4 u_InvProj;
uniform float u_Blend;
uniform int u_Reset;

out vec4 fragColor;

float viewDist(vec2 uv) {
    float d = texture(u_DepthTex, uv).r;
    if (d >= 1.0) return 1024.0;
    vec4 v = u_InvProj * vec4(uv * 2.0 - 1.0, d * 2.0 - 1.0, 1.0);
    return min(length(v.xyz / v.w), 1024.0);
}

void main() {
    float f = 0.4 * viewDist(vec2(0.5))
            + 0.15 * (viewDist(vec2(0.49, 0.5)) + viewDist(vec2(0.51, 0.5)) + viewDist(vec2(0.5, 0.49)) + viewDist(vec2(0.5, 0.51)));
    float prev = texelFetch(u_PrevFocus, ivec2(0), 0).r;
    fragColor = vec4(u_Reset == 1 || prev <= 0.0 ? f : mix(prev, f, u_Blend), 0.0, 0.0, 1.0);
}
