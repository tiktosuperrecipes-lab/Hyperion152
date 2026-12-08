#version 330 core

// Mapa de sombra das nuvens (render_cloud_shadow_map do Photon, so cumulus), centrado na camera:
// texel -> ponto no plano da altura da camera, projecao compactada x/(1+|x|) como no Photon.
uniform vec3 u_CloudShadowDir;
uniform int u_EnableClouds;

in vec2 v_Uv;

out vec4 fragColor;

// Cores nao usadas pela densidade (so pelo espalhamento das nuvens).
#define sun_color vec3(0.0)
#define moon_color vec3(0.0)
#define light_color vec3(0.0)
#define sky_color vec3(0.0)

#include "ph_common.glsl"
#include "ph_uniforms.glsl"
#include "ph_atmosphere.glsl"
#include "ph_weather.glsl"
#include "ph_clouds.glsl"

void main() {
    vec3 L = u_CloudShadowDir;
    if (u_EnableClouds != 1 || L.y < 0.02) {
        fragColor = vec4(1.0);
        return;
    }
    vec2 q = v_Uv * 2.0 - 1.0;
    q /= max(1.0 - length(q), 1e-3);
    vec2 p = q * 256.0;

    vec3 origin = vec3(p.x * CLOUDS_SCALE, planet_radius + CLOUDS_SCALE * (u_CamPos.y - 63.0), p.y * CLOUDS_SCALE);
    CloudParams cp = get_cloud_params(get_weather());
    float t = intersect_sphere(origin, L, clouds_cumulus_radius + 0.25 * clouds_cumulus_thickness).y;
    float density = t > 0.0 ? clouds_cumulus_density(origin + L * t, cp) : 0.0;
    float shadow = exp(-0.25 * cp.extinction * clouds_cumulus_thickness / (abs(L.y) + eps) * density);
    fragColor = vec4(shadow, shadow, shadow, 1.0);
}
