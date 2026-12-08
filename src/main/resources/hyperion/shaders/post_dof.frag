#version 330 core

// Profundidade de campo: circulo de confusao de lente fina (|1 - foco/dist|), disco de 24 amostras em angulo
// de ouro; cada amostra so contribui se o proprio CoC alcanca o pixel (evita que o fundo borre o que esta em foco).
uniform sampler2D u_Src;
uniform sampler2D u_DepthTex;
uniform sampler2D u_HandDepth;
uniform sampler2D u_Focus;
uniform int u_HasHand;
uniform mat4 u_InvProj;
uniform float u_Strength;   // CoC no infinito, fracao da altura da tela
uniform float u_FrameOffset;

in vec2 v_Uv;
out vec4 fragColor;

const int DOF_SAMPLES = 24;
const float DOF_MAX = 0.02;

float ign(vec2 p) { return fract(52.9829189 * fract(0.06711056 * p.x + 0.00583715 * p.y)); }

// CoC em pixels (0 na mao).
float cocAt(vec2 uv, float focus, float px) {
    if (u_HasHand == 1 && texture(u_HandDepth, uv).r < 1.0) return 0.0;
    float d = texture(u_DepthTex, uv).r;
    float dist = 1024.0;
    if (d < 1.0) {
        vec4 v = u_InvProj * vec4(uv * 2.0 - 1.0, d * 2.0 - 1.0, 1.0);
        dist = length(v.xyz / v.w);
    }
    return min(u_Strength * abs(1.0 - focus / max(dist, 0.05)), DOF_MAX) * px;
}

void main() {
    vec2 size = vec2(textureSize(u_Src, 0));
    vec3 c = texelFetch(u_Src, ivec2(gl_FragCoord.xy), 0).rgb;
    float focus = texelFetch(u_Focus, ivec2(0), 0).r;
    float coc = cocAt(v_Uv, focus, size.y);
    if (coc < 0.5) { fragColor = vec4(c, 1.0); return; }

    float rot = 6.2831853 * ign(gl_FragCoord.xy + u_FrameOffset);
    vec3 acc = c;
    float wSum = 1.0;
    for (int i = 0; i < DOF_SAMPLES; ++i) {
        float r = sqrt((float(i) + 0.5) / float(DOF_SAMPLES)) * coc;
        float a = float(i) * 2.39996323 + rot;
        vec2 uv = v_Uv + vec2(cos(a), sin(a)) * r / size;
        if (uv != clamp(uv, vec2(0.0), vec2(1.0))) continue;
        float w = clamp(cocAt(uv, focus, size.y) - r + 1.0, 0.0, 1.0);
        acc += texture(u_Src, uv).rgb * w;
        wSum += w;
    }
    fragColor = vec4(acc / wSum, 1.0);
}
