// Sombras no estilo do Photon Shaders v1.4 (shadows/pcss.glsl + cloud_shadows.glsl), adaptadas ao shadow map
// ortografico do Hyperion, com a distorcao do Photon. Uso pessoal.
//   u_ShadowMap       : profundidade com translucidos (shadowtex0, comparacao)
//   u_ShadowMapOpaque : profundidade so opacos (shadowtex1, comparacao)
//   u_ShadowDepth     : shadowtex1 sem comparacao (busca de bloqueadores / profundidade do SSS)
//   u_ShadowColor     : tinta linear dos translucidos

uniform sampler2DShadow u_ShadowMap;
uniform sampler2DShadow u_ShadowMapOpaque;
uniform sampler2D u_ShadowDepth;
uniform sampler2D u_ShadowColor;
uniform sampler2D u_CloudShadow;
uniform mat4 u_ShadowMatrix;
uniform int u_ShadowValid;
uniform float u_ShadowDist;       // meia largura do shadow map (blocos)
uniform float u_ShadowRes;
uniform float u_ShadowDepthRange; // blocos por unidade de profundidade
uniform vec3 u_CloudShadowDir;    // direcao da luz usada no mapa de sombra das nuvens
uniform float u_FrameOffset;      // 5.588238 * (quadro & 63): dither temporal para o TAA
uniform int u_Debug;              // DebugView (F7): 2 = sem sombras do sol, 3 = sem sombra das nuvens

#include "ph_shadow_distort.glsl"

const float PH_CLOUD_SHADOW_EXTENT = 256.0;
#ifndef PH_CLOUD_SHADOW_INTENSITY
#define PH_CLOUD_SHADOW_INTENSITY 0.8
#endif
const float PH_BLOCKER_SEARCH_RADIUS = 0.5; // blocos
#ifndef PH_PENUMBRA_SCALE
#define PH_PENUMBRA_SCALE 0.06
#endif
#ifndef PH_SHADOW_SAMPLES
#define PH_SHADOW_SAMPLES 12
#endif // limite de amostras do filtro PCF (minimo 6)

struct PhShadow {
    vec3 color;      // visibilidade da luz direta (colorida pelos translucidos)
    float sss_depth; // distancia percorrida dentro do bloqueador (blocos)
    float map_weight;// 1 = dentro do shadow map, 0 = mascara pelo skylight
};

vec2 ph_vogel_disc(int i, int n, float phi) {
    float r = sqrt((float(i) + 0.5) / float(n));
    float theta = float(i) * 2.39996323 + phi;
    return r * vec2(cos(theta), sin(theta));
}

float ph_cloud_shadow(vec3 rel_pos) {
    if (u_Debug == 3) return 1.0;
    vec3 L = u_CloudShadowDir;
    float fade = smoothstep(0.05, 0.15, L.y);
    if (fade <= 0.0) return 1.0;
    vec2 p = rel_pos.xz - L.xz * (rel_pos.y / L.y);
    vec2 q = p / PH_CLOUD_SHADOW_EXTENT;
    q /= 1.0 + length(q);
    float s = texture(u_CloudShadow, q * 0.5 + 0.5).r;
    s = s * fade + (1.0 - fade);
    return s * PH_CLOUD_SHADOW_INTENSITY + (1.0 - PH_CLOUD_SHADOW_INTENSITY);
}

PhShadow ph_filtered_shadows(vec3 rel_pos, vec3 world_pos, vec3 N, vec3 L, float NoL, float sl,
                             float sss_amount, float cloud_shadow) {
    PhShadow r;
    float lightmap_shadow = linear_step(0.80, 0.93, sl);
    r.color = vec3(lightmap_shadow);
    r.sss_depth = 0.0;
    r.map_weight = 0.0;
    if (u_Debug == 2) { r.color = vec3(1.0); return r; }

    if (u_ShadowValid != 1 || sl <= 0.001) return r;

    float dist = length(rel_pos);
    float res = max(256.0, u_ShadowRes);
    float blocks_to_clip = 1.0 / u_ShadowDist;

    // Vies do Photon/Complementary (sem peter-panning) + correcao de vazamento de luz.
    vec3 bias = 0.25 * N * clamp01(0.12 + 0.01 * dist) * (2.0 - clamp01(NoL));
    vec3 edge = 0.1 - 0.2 * fract(world_pos + N * 0.01);
    edge -= edge * sl;
#ifdef PH_SHADOW_NO_EDGE
    edge = vec3(0.0);
#endif

    vec3 clip = (u_ShadowMatrix * vec4(rel_pos + bias + edge, 1.0)).xyz;
    vec2 clipT = (u_ShadowMatrix * vec4(rel_pos + bias, 1.0)).xy;
    vec2 scr = ph_distort_shadow(clip.xy);

    // Fade para as sombras distantes (get_shadow_distance_fade do Photon).
    float edge_d = max(max(abs(scr.x), abs(scr.y)), dist * dist / (u_ShadowDist * u_ShadowDist));
    edge_d *= edge_d; edge_d *= edge_d; edge_d *= edge_d; edge_d *= edge_d; edge_d *= edge_d;
    float dist_fade = 1.0 - linear_step(0.1, 1.0, edge_d);
    if (dist_fade <= 0.001 || abs(clip.z) >= 1.0) return r;

    float ref_z = clip.z * 0.5 + 0.5 - 0.00004 * (1.0 + 2.0 * (1.0 - clamp01(NoL)));
    float dither = ign(gl_FragCoord.xy + u_FrameOffset);

    // Busca de bloqueadores (profundidade media + profundidade do SSS), em clip nao distorcido.
    int search_steps = sss_amount > 0.0 ? 12 : 3;
    float search_r = PH_BLOCKER_SEARCH_RADIUS * blocks_to_clip * (0.5 + 0.5 * linear_step(0.2, 0.4, L.y));
    float depth_sum = 0.0, weight_sum = 0.0, sss_sum = 0.0;
    for (int i = 0; i < search_steps; ++i) {
        vec2 uv = ph_distort_shadow(clip.xy + ph_vogel_disc(i, search_steps, dither * tau) * search_r) * 0.5 + 0.5;
        float d = texelFetch(u_ShadowDepth, clamp(ivec2(uv * res), ivec2(0), ivec2(res - 1.0)), 0).x;
        float w = step(d, ref_z);
        depth_sum += w * d;
        weight_sum += w;
        sss_sum += max0(ref_z - d);
    }
    r.map_weight = dist_fade;
    r.sss_depth = sss_sum * u_ShadowDepthRange / float(search_steps);

    vec3 visible = vec3(1.0);
    if (NoL < 1e-3) {
        visible = vec3(0.0);
    } else if (weight_sum > 0.0) {
        float blocker = depth_sum / weight_sum;
        float penumbra = PH_PENUMBRA_SCALE * (ref_z - blocker) * u_ShadowDepthRange;
        penumbra *= 5.0 - 4.0 * cloud_shadow; // penumbra maior sob nuvens (aspecto nublado)
        penumbra = min(penumbra, PH_BLOCKER_SEARCH_RADIUS) * blocks_to_clip;

        // Raio minimo = 1 texel do mapa distorcido (anti-aliasing), como no Photon.
        float min_radius = 2.0 / res * ph_shadow_distortion_factor(clip.xy);
        float radius = max(penumbra, min_radius);
        int steps = min(6 + int(sqr(radius / min_radius)), PH_SHADOW_SAMPLES);

        float shadow = 0.0;
        vec3 color_sum = vec3(0.0);
        for (int i = 0; i < 4; ++i) {
            vec2 off = ph_vogel_disc(i, steps, dither * tau) * radius;
            shadow += texture(u_ShadowMapOpaque, vec3(ph_distort_shadow(clip.xy + off) * 0.5 + 0.5, ref_z));
            vec2 uvT = ph_distort_shadow(clipT + off) * 0.5 + 0.5;
            float litT = texture(u_ShadowMap, vec3(uvT, ref_z));
            color_sum += mix(texture(u_ShadowColor, uvT).rgb, vec3(1.0), litT);
        }
        vec3 color = color_sum * 0.25;
        if (shadow > 4.0 - eps) {
            visible = color;
        } else if (shadow < eps) {
            visible = vec3(0.0);
        } else {
            for (int i = 4; i < steps; ++i) {
                vec2 off = ph_vogel_disc(i, steps, dither * tau) * radius;
                shadow += texture(u_ShadowMapOpaque, vec3(ph_distort_shadow(clip.xy + off) * 0.5 + 0.5, ref_z));
            }
            float sharpen = 0.4 * max0((min_radius - penumbra) / min_radius);
            visible = linear_step(sharpen, 1.0 - sharpen, shadow / float(steps)) * color;
        }
    } else {
        // Sem bloqueador opaco: so a tinta dos translucidos.
        vec2 uvT = ph_distort_shadow(clipT) * 0.5 + 0.5;
        float litT = texture(u_ShadowMap, vec3(uvT, ref_z));
        visible = mix(texture(u_ShadowColor, uvT).rgb, vec3(1.0), litT);
    }

    visible *= smoothstep(0.0, 0.2, sl);
    r.color = mix(r.color, visible, dist_fade);
    return r;
}
