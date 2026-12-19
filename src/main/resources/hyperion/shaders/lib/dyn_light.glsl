// Luz dinamica de itens luminosos (HandheldLight): ate 8 fontes pontuais relativas a camera.
#define DYN_LIGHT_MAX 8
uniform int u_DynLightCount;
uniform vec4 u_DynLightPos[DYN_LIGHT_MAX];   // xyz relativo a camera, w = nivel (0..15)
uniform vec3 u_DynLightColor[DYN_LIGHT_MAX]; // sRGB, componente maxima 1

vec3 dyn_color = vec3(1.0); // cor da fonte dominante no ultimo dyn_light

// Nivel (0..1, como ph_light_level) da luz dinamica em rel_pos: queda linear de 1 nivel por bloco, como a vanilla.
float dyn_light(vec3 rel_pos, vec3 N) {
    float best = -1.0;
    for (int i = 0; i < u_DynLightCount; i++) {
        vec3 d = u_DynLightPos[i].xyz - rel_pos;
        float dist = length(d);
        float facing = dist > 1e-3 ? dot(N, d) / dist : 1.0;
        float l = clamp((u_DynLightPos[i].w - dist - 0.75 * (1.0 - facing)) / 15.0, 0.0, 1.0);
        dyn_color = mix(dyn_color, u_DynLightColor[i], clamp((l - best) * 7.5 + 0.5, 0.0, 1.0));
        best = max(best, l);
    }
    return max(best, 0.0);
}

// Coordenada x do lightmap vanilla com a luz dinamica (sem shaders do Photon: luz sem cor).
float dyn_lightmap_x(float coord, vec3 rel_pos, vec3 N) {
    if (u_DynLightCount == 0) return coord;
    return max(coord, (dyn_light(rel_pos, N) * 15.0 + 0.5) / 16.0);
}

vec3 dyn_geo_normal(vec3 rel_pos) {
    vec3 cr = cross(dFdx(rel_pos), dFdy(rel_pos));
    float lenSq = dot(cr, cr);
    return lenSq > 1e-30 ? cr * inversesqrt(lenSq) : vec3(0.0, 1.0, 0.0);
}
