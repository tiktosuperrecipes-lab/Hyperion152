#version 330 core

// TAA do Photon Shaders v1.4 (c4_taa_exposure, sem TAAU): reprojecao pelo fragmento mais proximo,
// historico Catmull-Rom, clipping de vizinhanca/variancia em YCoCg e rejeicao fora do centro. Uso pessoal.
uniform sampler2D u_Current;   // HDR do composite
uniform sampler2D u_DepthTex;
uniform sampler2D u_SceneTex;  // alpha: distancia do LOD
uniform sampler2D u_History;   // rgb = historico, a = idade do pixel
uniform mat4 u_InvProj;
uniform mat4 u_InvView;
uniform mat4 u_PrevViewProj;
uniform vec3 u_CamDelta;       // camera atual - camera anterior
uniform int u_Reset;
uniform sampler2D u_HandDepth; // mao: sem reprojecao (move junto com a camera)
uniform int u_HasHand;

in vec2 v_Uv;
out vec4 fragColor;

#include "ph_common.glsl"

const float TAA_OFFCENTER_REJECTION = 0.25;

vec3 rgb_to_ycocg(vec3 c) {
    return vec3(0.25 * c.r + 0.5 * c.g + 0.25 * c.b, 0.5 * c.r - 0.5 * c.b, -0.25 * c.r + 0.5 * c.g - 0.25 * c.b);
}
vec3 ycocg_to_rgb(vec3 c) {
    float t = c.x - c.z;
    return vec3(t + c.y, c.x + c.z, t - c.y);
}
vec3 reinhard(vec3 c) { return c / (c + 1.0); }
vec3 reinhard_inverse(vec3 c) { return c / max(1.0 - c, vec3(1e-4)); }

vec3 fetch_ycocg(ivec2 t) {
    ivec2 maxT = textureSize(u_Current, 0) - 1;
    return rgb_to_ycocg(reinhard(max0(texelFetch(u_Current, clamp(t, ivec2(0), maxT), 0).rgb)));
}

vec3 clip_aabb(vec3 h, vec3 mn, vec3 mx) {
    vec3 p = 0.5 * (mx + mn);
    vec3 e = 0.5 * (mx - mn);
    vec3 v = h - p;
    vec3 a = abs(v / max(e, vec3(1e-3)));
    float m = max(a.x, max(a.y, a.z));
    return m > 1.0 ? p + v / m : h;
}

vec3 catmull_rom_rgb(sampler2D s, vec2 coord, float sharpness) {
    vec2 res = vec2(textureSize(s, 0));
    vec2 px = 1.0 / res;
    vec2 position = res * coord;
    vec2 center = floor(position - 0.5) + 0.5;
    vec2 f = position - center;
    vec2 f2 = f * f;
    vec2 f3 = f * f2;
    vec2 w0 = -sharpness * f3 + 2.0 * sharpness * f2 - sharpness * f;
    vec2 w1 = (2.0 - sharpness) * f3 - (3.0 - sharpness) * f2 + 1.0;
    vec2 w2 = -(2.0 - sharpness) * f3 + (3.0 - 2.0 * sharpness) * f2 + sharpness * f;
    vec2 w3 = sharpness * f3 - sharpness * f2;
    vec2 w12 = w1 + w2;
    vec2 tc12 = px * (center + w2 / w12);
    vec2 tc0 = px * (center - 1.0);
    vec2 tc3 = px * (center + 2.0);
    vec4 c = vec4(texture(s, vec2(tc12.x, tc0.y)).rgb, 1.0) * (w12.x * w0.y)
           + vec4(texture(s, vec2(tc0.x, tc12.y)).rgb, 1.0) * (w0.x * w12.y)
           + vec4(texture(s, tc12).rgb, 1.0) * (w12.x * w12.y)
           + vec4(texture(s, vec2(tc3.x, tc12.y)).rgb, 1.0) * (w3.x * w12.y)
           + vec4(texture(s, vec2(tc12.x, tc3.y)).rgb, 1.0) * (w12.x * w3.y);
    return c.rgb / c.a;
}

void main() {
    ivec2 texel = ivec2(gl_FragCoord.xy);
    vec2 size = vec2(textureSize(u_Current, 0));
    ivec2 maxT = ivec2(size) - 1;

    // Fragmento mais proximo numa cruz diagonal (bordas sem fantasma).
    vec3 closest = vec3(texel, texelFetch(u_DepthTex, texel, 0).x);
    for (int k = 0; k < 4; ++k) {
        ivec2 t = clamp(texel + ivec2((k & 1) * 2 - 1, (k >> 1) * 2 - 1), ivec2(0), maxT);
        float d = texelFetch(u_DepthTex, t, 0).x;
        if (d < closest.z) closest = vec3(t, d);
    }
    vec2 cuv = (closest.xy + 0.5) / size;

    vec4 vp = u_InvProj * vec4(cuv * 2.0 - 1.0, closest.z * 2.0 - 1.0, 1.0);
    vec3 view = vp.xyz / vp.w;
    vec3 dir = (u_InvView * vec4(normalize(view), 0.0)).xyz;
    float lodAlpha = texelFetch(u_SceneTex, ivec2(closest.xy), 0).a;
    bool isSolid = closest.z < 1.0;
    bool isLod = !isSolid && lodAlpha < -0.5;

    vec4 prevClip;
    float viewDist;
    if (isSolid) {
        vec3 scenePos = (u_InvView * vec4(view, 1.0)).xyz;
        prevClip = u_PrevViewProj * vec4(scenePos + u_CamDelta, 1.0);
        viewDist = length(view);
    } else if (isLod) {
        viewDist = -lodAlpha;
        prevClip = u_PrevViewProj * vec4(dir * viewDist + u_CamDelta, 1.0);
    } else {
        prevClip = u_PrevViewProj * vec4(dir, 0.0);
        viewDist = 1e5;
    }
    vec2 prevUv = prevClip.w > 1e-5 ? prevClip.xy / prevClip.w * 0.5 + 0.5 : vec2(-1.0);
    vec2 previous_uv = v_Uv - (cuv - prevUv);

    vec3 current = max0(texelFetch(u_Current, texel, 0).rgb);
    bool isHand = u_HasHand == 1 && texelFetch(u_HandDepth, texel, 0).r < 1.0;
    bool inBounds = clamp01(previous_uv) == previous_uv && u_Reset == 0 && !isHand;
    if (!inBounds) {
        fragColor = vec4(current, 1.0);
        return;
    }

    vec3 history = max0(catmull_rom_rgb(u_History, previous_uv, 0.6));
    float pixel_age = max0(texelFetch(u_History, ivec2(previous_uv * size), 0).a + 1.0);
    float distance_factor = 1.0 - exp2(-0.025 * viewDist);
    float alpha = max(1.0 / pixel_age, mix(0.35, 0.10, distance_factor));

    // Clipping de vizinhanca + variancia.
    vec3 a = fetch_ycocg(texel + ivec2(-1, 1)), b = fetch_ycocg(texel + ivec2(0, 1)), c = fetch_ycocg(texel + ivec2(1, 1));
    vec3 d = fetch_ycocg(texel + ivec2(-1, 0)), e = rgb_to_ycocg(reinhard(current)), f = fetch_ycocg(texel + ivec2(1, 0));
    vec3 g = fetch_ycocg(texel + ivec2(-1, -1)), h = fetch_ycocg(texel + ivec2(0, -1)), i = fetch_ycocg(texel + ivec2(1, -1));
    vec3 mn = min(b, min(d, min(e, min(f, h))));
    mn = 0.5 * (mn + min(mn, min(a, min(c, min(g, i)))));
    vec3 mx = max(b, max(d, max(e, max(f, h))));
    mx = 0.5 * (mx + max(mx, max(a, max(c, max(g, i)))));
    vec3 mu = (a + b + c + d + e + f + g + h + i) / 9.0;
    vec3 m2 = (a * a + b * b + c * c + d * d + e * e + f * f + g * g + h * h + i * i) / 9.0;
    vec3 sigma = sqrt(max(m2 - mu * mu, vec3(0.0)));
    float gamma = mix(0.75, 1.25, linear_step(0.25, 1.0, distance_factor));
    mn = max(mn, mu - gamma * sigma);
    mx = min(mx, mu + gamma * sigma);

    vec3 hist = ycocg_to_rgb(clip_aabb(rgb_to_ycocg(reinhard(history)), mn, mx));

    vec2 pixel_offset = 1.0 - abs(2.0 * fract(size * previous_uv) - 1.0);
    float offcenter = sqrt(pixel_offset.x * pixel_offset.y) * TAA_OFFCENTER_REJECTION + (1.0 - TAA_OFFCENTER_REJECTION);
    alpha = 1.0 - (1.0 - alpha) * offcenter;

    vec3 result = reinhard_inverse(mix(hist, reinhard(current), alpha));
    fragColor = vec4(result, pixel_age * offcenter);
}
