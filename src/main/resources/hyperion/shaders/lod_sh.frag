#version 330 core

uniform vec4 u_FogColor;
uniform float u_FogStart;
uniform float u_FogEnd;
uniform float u_FadeNearStart;
uniform float u_FadeNearEnd;
uniform vec3 u_LightDir;
uniform float u_DayFactor;
uniform int u_EncodeDist;
uniform sampler2D u_LodNoise;
uniform int u_LodNoiseOn;
uniform vec3 u_NoiseOrigin; // camera mod 5: (v_RelPos + origem) == posicao no mundo mod 5

in vec4 v_Color;
in float v_Dist;
in vec3 v_RelPos;
flat in int v_Packed; // (material << 4) | luz do ceu, empacotado no LodMesher

out vec4 fragColor;

#include "ph_common.glsl"
#include "ph_lighting.glsl"
#include "ph_shadows.glsl"
#include "lod_mask.glsl"

void main() {
    if (lod_in_real_chunk(v_RelPos)) discard;
    if (v_Dist < u_FadeNearStart) {
        discard;
    }
    if (u_EncodeDist == 1 && v_Dist < u_FadeNearEnd) {
        discard;
    }
    if (u_EncodeDist >= 2 && v_Dist >= u_FadeNearEnd) {
        discard;
    }
    if (u_EncodeDist == 3) {
        fragColor = vec4(0.0, 0.0, 0.0, -length(v_RelPos));
        return;
    }

    vec3 cr = cross(dFdx(v_RelPos), dFdy(v_RelPos));
    float crLenSq = dot(cr, cr);
    vec3 N = crLenSq > 1e-30 ? cr * inversesqrt(crLenSq) : vec3(0.0, 1.0, 0.0);
    // Faces do LOD sao alinhadas aos eixos: encaixa no eixo dominante (sem ruido de derivada ao longe).
    vec3 an = abs(N);
    N = an.y >= max(an.x, an.z) ? vec3(0.0, sign(N.y), 0.0)
      : (an.x >= an.z ? vec3(sign(N.x), 0.0, 0.0) : vec3(0.0, 0.0, sign(N.z)));
    vec3 V = normalize(-v_RelPos);

    int mat = v_Packed >> 4;
    float sky = float(v_Packed & 15) / 15.0;

    vec3 albedo = clamp01(v_Color.rgb);
    if (u_LodNoiseOn == 1 && mat != 2) {
        // NOISE_ON_DH_TERRAIN (Photon dh_terrain.fsh): ruido no plano tangente da face.
        vec3 T = abs(N.y) > 0.5 ? vec3(1.0, 0.0, 0.0) : normalize(cross(vec3(0.0, 1.0, 0.0), N));
        vec3 B = normalize(cross(T, N));
        vec3 wp = v_RelPos + u_NoiseOrigin;
        vec2 uv = vec2(dot(wp, T), dot(wp, B));
        // Duas escalas (manchas grandes + detalhe de bloco), media ~1 para nao mudar o tom.
        float n1 = texture(u_LodNoise, uv * 0.2).x;
        float n2 = texture(u_LodNoise, (floor(uv) + 0.5) * 0.37).x; // constante por bloco, como textura pixelada
        float detail = mat == 1 ? 0.45 : 0.18; // copas: variacao forte de folha por bloco
        float fade = clamp(1.0 - v_Dist / 768.0, 0.35, 1.0); // ao longe some (evita cintilacao)
        albedo = clamp01(albedo * (n1 * 0.25 + 0.875) * (1.0 + (n2 - 0.5) * detail * fade));
    }

    // LOD: sem luz de bloco e sem shadow map; luz do ceu da coluna + sombra das nuvens. Folhas = material 5 (SSS).
    PhMaterial m = ph_material(mat == 1 ? 5 : 0, albedo, vec3(0.5));
    vec3 lit = ph_diffuse(m, N, u_LightDir, V, 0.0, sky, 1.0, vec3(1.0), 0.0, 1.0,
                          ph_cloud_shadow(v_RelPos), u_DayFactor);

    float nearAlpha = clamp((v_Dist - u_FadeNearStart) / max(1.0, u_FadeNearEnd - u_FadeNearStart), 0.0, 1.0);
    float fogRange = max(1.0, u_FogEnd - u_FogStart);
    float fogFactor = clamp((u_FogEnd - v_Dist) / fogRange, 0.0, 1.0);
    vec3 rgb = mix(ph_from_vanilla(u_FogColor.rgb), lit, fogFactor);

    // Com distancia codificada o fundo e preto (ceu vem do composite): a faixa proxima nao pode esmaecer.
    float outAlpha = u_EncodeDist == 1 ? -length(v_RelPos) : (u_EncodeDist == 2 ? 1.0 : nearAlpha);
    vec4 o = ph_output(rgb, outAlpha);
    fragColor = u_EncodeDist == 1 ? vec4(o.rgb, outAlpha) : o;
}
