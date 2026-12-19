#version 330 compatibility

uniform sampler2D u_BlockAtlas; // textura vanilla ligada na unidade 0
uniform vec3 u_LightDir;
uniform float u_DayFactor;
uniform vec3 u_CamPos;          // posicao da camera (mod 256)
uniform int u_Hand;

in vec2 v_TexCoord;
in vec4 v_Color;
in vec2 v_LightCoord;
in vec3 v_RelPos;
in vec3 v_Normal;

out vec4 fragColor;

#include "ph_common.glsl"
#include "ph_lighting.glsl"
#define PH_SHADOW_NO_EDGE // entidades fora da grade de blocos: sem a correcao de borda
#include "ph_shadows.glsl"

void main() {
    vec4 tex = texture(u_BlockAtlas, v_TexCoord) * v_Color;
    if (tex.a < 0.004) discard;

    // Fullbright (lightmap 15/15) sem ser a mao: feixes e partes brilhantes de mods, cor vanilla sem iluminacao.
    if (u_Hand == 0 && v_LightCoord.x > 0.95 && v_LightCoord.y > 0.95) {
        fragColor = tex;
        return;
    }

    // Mao: a posicao de vista e a da propria mao; trata como estando na camera.
    vec3 rel = u_Hand == 1 ? v_RelPos * 0.25 : v_RelPos;
    vec3 V = u_Hand == 1 ? vec3(0.0, 1.0, 0.0) : normalize(-v_RelPos);
    float nl = dot(v_Normal, v_Normal);
    vec3 N = nl > 1e-6 ? v_Normal * inversesqrt(nl) : V;
    if (u_Hand == 0) N = faceforward(N, -V, N);

    float bl = ph_light_level(v_LightCoord.x);
    float sl = ph_light_level(v_LightCoord.y);
    PhMaterial m = ph_material(0, clamp01(tex.rgb), vec3(0.5));
    ph_sample_block_tint(rel, N);
    bl = ph_apply_dyn_light(rel, N, bl);

    float NoL = dot(N, u_LightDir);
    float cloud = ph_cloud_shadow(rel);
    PhShadow sh = ph_filtered_shadows(rel, rel + u_CamPos, N, u_LightDir, NoL, sl, 0.0, cloud);
    float sss_vis = mix(linear_step(0.80, 0.93, sl), 1.0, sh.map_weight);
    vec3 hdr = ph_diffuse(m, N, u_LightDir, V, bl, sl, 1.0, sh.color, 0.0, sss_vis, cloud, u_DayFactor);

    // Codifica no espaco vanilla (alpha <= 1): o composite aplica linearize() = pow(c, 2.2) * Rec.2020 * 1.5.
    vec3 enc = pow(max(hdr * rec2020_to_rec709 / PH_VANILLA_EXPOSURE, vec3(0.0)), vec3(1.0 / 2.2));
    fragColor = vec4(enc, tex.a);
}
