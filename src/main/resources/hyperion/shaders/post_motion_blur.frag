#version 330 core

// Motion blur de camera (como o do Photon): velocidade por reprojecao para o quadro anterior, 8 amostras com dither.
uniform sampler2D u_Src;
uniform sampler2D u_DepthTex;
uniform sampler2D u_SceneTex;   // alpha < -0.5 = distancia do LOD
uniform sampler2D u_HandDepth;
uniform int u_HasHand;
uniform mat4 u_InvProj;
uniform mat4 u_InvView;
uniform mat4 u_PrevViewProj;
uniform vec3 u_CamDelta;
uniform float u_Strength;       // fracao do movimento do quadro (obturador)
uniform float u_FrameOffset;

in vec2 v_Uv;
out vec4 fragColor;

const int MB_SAMPLES = 8;
const float MB_MAX = 0.05;

float ign(vec2 p) { return fract(52.9829189 * fract(0.06711056 * p.x + 0.00583715 * p.y)); }

bool isHand(vec2 uv) { return u_HasHand == 1 && texture(u_HandDepth, uv).r < 1.0; }

void main() {
    ivec2 px = ivec2(gl_FragCoord.xy);
    vec3 c = texelFetch(u_Src, px, 0).rgb;
    fragColor = vec4(c, 1.0);
    if (isHand(v_Uv)) return;

    float d = texelFetch(u_DepthTex, px, 0).r;
    vec4 vp = u_InvProj * vec4(v_Uv * 2.0 - 1.0, d * 2.0 - 1.0, 1.0);
    vec3 view = vp.xyz / vp.w;
    vec3 dir = (u_InvView * vec4(normalize(view), 0.0)).xyz;
    float lodA = texelFetch(u_SceneTex, px, 0).a;
    vec4 prevClip;
    if (d < 1.0) prevClip = u_PrevViewProj * vec4((u_InvView * vec4(view, 1.0)).xyz + u_CamDelta, 1.0);
    else if (lodA < -0.5) prevClip = u_PrevViewProj * vec4(dir * -lodA + u_CamDelta, 1.0);
    else prevClip = u_PrevViewProj * vec4(dir, 0.0);
    if (prevClip.w <= 1e-5) return;

    vec2 vel = (v_Uv - (prevClip.xy / prevClip.w * 0.5 + 0.5)) * u_Strength;
    float len = length(vel);
    if (len > MB_MAX) vel *= MB_MAX / len;
    vec2 size = vec2(textureSize(u_Src, 0));
    if (length(vel * size) < 0.75) return;

    float dither = ign(gl_FragCoord.xy + u_FrameOffset);
    vec3 acc = vec3(0.0);
    for (int i = 0; i < MB_SAMPLES; ++i) {
        vec2 uv = clamp(v_Uv + vel * ((float(i) + dither) / float(MB_SAMPLES) - 0.5), vec2(0.0), vec2(1.0));
        acc += isHand(uv) ? c : texture(u_Src, uv).rgb;
    }
    fragColor = vec4(acc / float(MB_SAMPLES), 1.0);
}
