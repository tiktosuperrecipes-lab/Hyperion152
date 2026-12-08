#version 330 core

// Quad de tela + cores de luz do quadro (constantes por quadro, calculadas uma vez por vertice).
// Formulas de cor de luz portadas do Photon Shaders v1.4 (uso pessoal).

layout(location = 0) in vec2 a_Pos;

out vec2 v_Uv;
flat out vec3 v_SunColor;
flat out vec3 v_MoonColor;
flat out vec3 v_LightColor;
flat out vec3 v_SkyColor;

#include "ph_common.glsl"
#include "ph_uniforms.glsl"
#include "ph_atmosphere.glsl"

const float moon_phase_brightness[8] = float[8](1.0, 0.875, 0.75, 0.625, 0.5, 0.75, 0.875, 1.0);

float sun_exposure() {
    float blue_hour = linear_step(0.05, 1.0, exp(-190.0 * sqr(sun_dir.y + 0.09604)));
    return 7.0 * (1.0 + 0.5 * (time_sunset + time_sunrise) + 40.0 * blue_hour);
}

vec3 sun_tint() {
    float blue_hour = linear_step(0.05, 1.0, exp(-190.0 * sqr(sun_dir.y + 0.09604)));
    vec3 morning_evening = mix(vec3(1.0), vec3(1.05, 0.84, 0.93) * 1.2, sqr(pulse(sun_dir.y, 0.17, 0.40)));
    vec3 blue_hour_tint = mix(vec3(1.0), vec3(0.95, 0.80, 1.0), blue_hour);
    return morning_evening * blue_hour_tint;
}

float moon_exposure() {
    float time_boost = 1.0 + 0.33 / clamp01(1.25 * max(-sun_dir.y, 0.1));
    return 0.66 * moon_phase_brightness[int(u_MoonPhase) & 7] * time_boost;
}

void main() {
    v_Uv = a_Pos * 0.5 + 0.5;
    gl_Position = vec4(a_Pos, 0.0, 1.0);

    vec3 sun_color = sun_exposure() * sun_tint();
    vec3 moon_color = moon_exposure() * from_srgb(vec3(0.75, 0.83, 1.0));

    vec3 light_dir = ph_light_dir();
    vec3 light_color = sunlight_color * atmosphere_transmittance(light_dir.y, planet_radius);
    light_color = atmosphere_post_processing(light_color);
    light_color *= sun_dir.y >= 0.0 ? sun_color : moon_color;
    light_color *= clamp01(50.0 * light_dir.y);
    light_color *= 1.0 - 0.25 * pulse(abs(light_dir.y), 0.15, 0.11);

    // Direcao do ceu ambiente afastada do caminho do sol (evita o halo solar).
    vec3 axis_h = vec3(u_OrbitAxis.x, 0.0, u_OrbitAxis.z);
    axis_h = dot(axis_h, axis_h) > 1e-4 ? normalize(axis_h) : vec3(0.0, 0.0, -1.0);
    vec3 sky_dir = normalize(vec3(0.0, 1.0, 0.0) + 0.8 * axis_h);
    vec3 sky_color = atmosphere_scattering(sky_dir, sun_color, sun_dir, moon_color, moon_dir) * (tau * 1.13);
    vec3 rain_color = mix(0.033, 0.66, smoothstep(-0.1, 0.5, sun_dir.y)) * sunlight_color * vec3(0.49, 0.65, 1.0);
    sky_color = mix(sky_color, tau * rain_color, rain_strength);

    v_SunColor = sun_color;
    v_MoonColor = moon_color;
    v_LightColor = light_color;
    v_SkyColor = sky_color;
}
