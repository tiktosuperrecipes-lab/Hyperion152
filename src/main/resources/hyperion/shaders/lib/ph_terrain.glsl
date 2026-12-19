#define MAT_GRASS_SIDE_CODE 253
// Entradas e sombreamento comum do terreno (opaco/cutout/fallback/agua) com a iluminacao do Photon.

uniform sampler2D u_BlockAtlas;
uniform vec3 u_LightDir;
uniform float u_DayFactor;
uniform vec4 u_FogColor;
uniform float u_FogStart;
uniform float u_FogEnd;

in vec2 v_TexCoord;
in vec4 v_Color;
in vec2 v_LightCoord;
in vec3 v_RelPos;
in vec3 v_WorldPos;
in float v_FogDist;
flat in int v_Mat;

layout(location = 0) out vec4 fragColor;

vec3 ph_geo_normal() {
    vec3 cr = cross(dFdx(v_RelPos), dFdy(v_RelPos));
    float lenSq = dot(cr, cr);
    return lenSq > 1e-30 ? cr * inversesqrt(lenSq) : vec3(0.0, 1.0, 0.0);
}

// Sombreamento de face do vanilla embutido na cor do vertice (0.5 baixo, 0.8 N/S, 0.6 L/O).
float ph_vanilla_face_shade(vec3 N) {
    vec3 a = abs(N);
    if (a.y > 0.98) return N.y > 0.0 ? 1.0 : 0.5;
    if (a.z > 0.98) return 0.8;
    if (a.x > 0.98) return 0.6;
    return 1.0;
}

vec3 ph_apply_vanilla_fog(vec3 hdr) {
    float fogRange = max(0.0001, u_FogEnd - u_FogStart);
    float fogFactor = clamp((u_FogEnd - v_FogDist) / fogRange, 0.0, 1.0);
    return mix(ph_from_vanilla(u_FogColor.rgb), hdr, fogFactor);
}

// Sombras (PCSS + translucidos + nuvens) e iluminacao difusa de uma superficie.
vec3 ph_light_surface(PhMaterial m, vec3 N, vec3 V, float bl, float sl) {
    float NoL = dot(N, u_LightDir);
    ph_sample_block_tint(v_RelPos, N);
    bl = ph_apply_dyn_light(v_RelPos, N, bl);
    float cloud = ph_cloud_shadow(v_RelPos);
    PhShadow sh = ph_filtered_shadows(v_RelPos, v_WorldPos, N, u_LightDir, NoL, sl, m.sss, cloud);
    float sss_vis = mix(linear_step(0.80, 0.93, sl), 1.0, sh.map_weight);
    return ph_diffuse(m, N, u_LightDir, V, bl, sl, 1.0, sh.color, sh.sss_depth * sh.map_weight, sss_vis, cloud, u_DayFactor);
}

// Iluminacao completa de uma cor ja tingida (textura * cor do vertice). Retorna HDR linear Rec.2020.
vec3 ph_shade_terrain_color(vec3 rgb, int code) {
    vec3 N = ph_geo_normal();
    vec3 V = normalize(-v_RelPos);
    float bl = ph_light_level(v_LightCoord.x);
    float sl = ph_light_level(v_LightCoord.y);

    float shade = (code >= 2 && code <= 4) ? 1.0 : ph_vanilla_face_shade(N);
    vec3 srgb = clamp01(rgb / shade);

    if (code >= 251 && code <= 254 && code != MAT_GRASS_SIDE_CODE) {
        // Fullbright (luz de bloco e do ceu 15/15): mods desenham assim o que nao deve ser iluminado (feixes etc.).
        if (v_LightCoord.x > 0.95 && v_LightCoord.y > 0.95) return ph_from_vanilla(rgb);
        // Fallback: emissor pelo bloco real (252); 254 = sem marca, heuristica pela luz do vertice.
        float sat = abs(v_Color.g - v_Color.r) + abs(v_Color.g - v_Color.b);
        bool emits = code == 252 || (code == 254 && bl > 0.9);
        code = emits ? 36 : (sat > 0.03 ? 14 : 0);
    }

    PhMaterial m = ph_material(code, srgb, fract(v_WorldPos - N * 0.01));
    return ph_apply_vanilla_fog(ph_light_surface(m, N, V, bl, sl));
}

vec3 ph_shade_terrain(vec4 tex) {
    return ph_shade_terrain_color(tex.rgb * v_Color.rgb, v_Mat);
}
