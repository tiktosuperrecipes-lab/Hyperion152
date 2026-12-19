#version 330 core

uniform float u_Time;
uniform int u_TransPass; // 1 = G-buffer translucido (resolvido em post_water.frag)

#include "ph_common.glsl"
#include "ph_lighting.glsl"
#include "ph_shadows.glsl"
#include "ph_terrain.glsl"
#include "ph_water.glsl"
#include "ph_portal.glsl"

layout(location = 1) out vec4 o_Data; // normal de mundo, tipo + 0.9 * (sl15 * 16 + bl15) / 256

void main() {
    vec4 tex = texture(u_BlockAtlas, v_TexCoord);
    vec3 N = ph_geo_normal();
    // Sem culling no G-buffer: das faces de tras so fica a superficie de cima da agua (vista de baixo).
    if (!gl_FrontFacing && !(v_Mat == 255 && abs(N.y) > 0.5 && v_RelPos.y > 0.0)) discard;
    bool isPortal = v_Mat == 62;
    if (isPortal) tex = ph_nether_portal(N);
    vec3 V = normalize(-v_RelPos);
    float isWater = v_Mat == 255 ? 1.0 : 0.0;
    float bl = ph_light_level(v_LightCoord.x);
    float sl = ph_light_level(v_LightCoord.y);

    vec3 rippleN = isWater > 0.5 ? ph_water_normal(v_WorldPos, N, V, sl, u_Time) : N;

    float NoL = dot(N, u_LightDir);
    float cloud = ph_cloud_shadow(v_RelPos);
    PhShadow shs = ph_filtered_shadows(v_RelPos, v_WorldPos, N, u_LightDir, NoL, sl, 0.0, cloud);
    float shadow = dot(shs.color, vec3(1.0 / 3.0)) * cloud;

    vec3 texBase = tex.rgb * v_Color.rgb;
    vec3 srgb = isWater > 0.5 ? mix(texBase, vec3(0.03, 0.19, 0.30), 0.42) : texBase / ph_vanilla_face_shade(N);
    PhMaterial m = ph_material(isWater > 0.5 ? 0 : v_Mat, clamp01(srgb), fract(v_WorldPos - N * 0.01));
    ph_sample_block_tint(v_RelPos, N);
    float blDyn = ph_apply_dyn_light(v_RelPos, N, bl);
    vec3 baseCol = ph_diffuse(m, N, u_LightDir, V, blDyn, sl, 1.0, shs.color, 0.0, 1.0, cloud, u_DayFactor);

    float rawNdotV = max(dot(rippleN, V), 0.0);
    float geoNdotV = max(dot(N, V), 0.0);
    float NdotV = mix(geoNdotV, rawNdotV, 0.65);
    float fresnel = isWater > 0.5
                  ? clamp(0.03 + 0.68 * pow(1.0 - NdotV, 4.0), 0.0, 0.72)
                  : clamp(0.04 + 0.35 * pow(1.0 - NdotV, 4.0), 0.0, 0.40);

    // Reflexo do ceu (radiancia aproximada a partir do ceu ambiente do Photon) e brilho especular da luz direta.
    vec3 R = reflect(-V, rippleN);
    // Brilho do sol: Blinn-Phong normalizado e estreito (superficie quase lisa) com Fresnel de Schlick.
    vec3 H = normalize(u_LightDir + V);
    float specN = isWater > 0.5 ? 1800.0 : 300.0;
    float f0 = isWater > 0.5 ? 0.02 : 0.04;
    float Fs = f0 + (1.0 - f0) * pow5(1.0 - clamp01(dot(V, H)));
    float spec = (specN + 8.0) / (8.0 * pi) * pow(clamp01(dot(rippleN, H)), specN) * Fs
               * clamp01(dot(rippleN, u_LightDir)) * shadow;

    if (u_TransPass == 1) {
        float lq = 0.9 * (floor(sl * 15.0 + 0.5) * 16.0 + floor(bl * 15.0 + 0.5)) / 256.0;
        if (isWater > 0.5) {
            // Agua (tipo 1): bl em meio nivel (31 passos) para nao formar degraus; cabe na precisao do RGBA16F em [1, 2).
            float lqw = 0.9 * (floor(sl * 15.0 + 0.5) * 32.0 + floor(bl * 30.0 + 0.5)) / 512.0;
            fragColor = vec4(ph_light_color() * spec, shadow);
            o_Data = vec4(rippleN, (gl_FrontFacing ? 1.0 : -1.0) * (1.0 + lqw)); // negativo = superficie vista de baixo
        } else {
            float a = isPortal ? clamp01(tex.a * 1.6) : tex.a * v_Color.a; // portal mais denso
            if (a < 0.004) discard;
            fragColor = vec4((baseCol + ph_light_color() * spec) * a, a);
            o_Data = vec4(N, (isPortal ? 3.0 : 2.0) + lq); // 3 = portal: sem reflexo
        }
        return;
    }
    o_Data = vec4(0.0);

    vec3 skyReflect = ph_sky_color() * rcp_pi * (1.1 - 0.4 * clamp01(R.y)) * sqr(sl);
    vec3 waterRgb = mix(baseCol, skyReflect, fresnel * mix(0.25, 0.78, isWater))
                  + ph_light_color() * spec;

    float skyMask = smoothstep(0.08, 0.35, v_LightCoord.y);
    float outAlpha = clamp(tex.a * v_Color.a + fresnel * 0.16 * isWater * skyMask, 0.0, 0.86);
    fragColor = ph_output(ph_apply_vanilla_fog(waterRgb), outAlpha);
}
