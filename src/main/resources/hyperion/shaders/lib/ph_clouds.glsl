// Nuvens cumulus volumetricas portadas do Photon Shaders v1.4 (sixthsurge e contribuidores).
// Uso pessoal; licenca em /hyperion/photon/LICENSE.txt.
// Requer: sun_color, moon_color e sky_color definidos pelo shader que inclui.
// Passos reduzidos (sem TAA) para caber no passe em meia resolucao.

uniform sampler3D u_WorleyBubbly;
uniform sampler3D u_WorleySwirley;

const float CLOUDS_SCALE = 10.0;
#ifndef CLOUDS_STEPS_HORIZON
#define CLOUDS_STEPS_HORIZON 32
#endif
#ifndef CLOUDS_STEPS_ZENITH
#define CLOUDS_STEPS_ZENITH 16
#endif
// Base em Y = 63 + 2000/10 = 263, acima do limite de construcao (256): o terreno nunca fica dentro da camada.
const float clouds_cumulus_radius = planet_radius + 2000.0;
const float clouds_cumulus_thickness = 1200.0;
const float clouds_cumulus_top_radius = clouds_cumulus_radius + clouds_cumulus_thickness;
const vec2 cu_wind_velocity = vec2(21.650635, 12.5); // 25 m/s a 30 graus

struct CloudParams {
    vec2 coverage;
    vec2 detail;
    vec2 edge;
    float alt_scale;
    float blend;
    float extinction;
    float scattering;
    float shadow;
};

CloudParams get_cloud_params(vec3 weather) {
    float temperature = weather.x, humidity = weather.y, wind = weather.z;
    CloudParams p;
    p.blend = clamp01(dampen(linear_step(0.5, 1.0, 1.0 - temperature)) * dampen(1.0 - wind));

    float temperature_weight = 1.0 - 0.15 * linear_step(0.6, 1.0, temperature);
    float humidity_weight = 0.4 * humidity + 0.5 * sqr(humidity);
    vec2 local_variation = vec2(-0.1, 1.0) * (0.1 + 0.1 * wind);
    p.coverage = clamp01(temperature_weight * humidity_weight + local_variation + 0.3 * sqr(p.blend));

    float torn = linear_step(0.66, 0.9, wind) * (1.0 - p.blend);
    p.detail = mix(vec2(0.33, 0.40) * (1.0 + 0.5 * torn), vec2(0.07, 0.10), vec2(sqr(p.blend), p.blend));
    p.edge = mix(vec2(3.0, 12.0), vec2(2.0, 7.0), sqr(p.blend));
    float dynamic_thickness = mix(0.5, 1.0, smoothstep(0.4, 0.6, dot(p.coverage, vec2(0.25, 0.75))));
    p.alt_scale = 0.8 / (dynamic_thickness * clouds_cumulus_thickness);

    // Sombra da camada media (altocumulus/altostratus) sobre os cumulus.
    float l1_blend = cubic_smooth(linear_step(0.5, 0.66, 1.0 - temperature));
    vec2 l1_ac = (linear_step(0.4, 1.0, humidity) * 0.5 + 0.5) * linear_step(0.4, 0.66, wind)
               * linear_step(1.0, 0.8, temperature) * vec2(0.5, 1.5);
    vec2 l1_as = vec2(linear_step(0.25, 0.45, wind * humidity));
    vec2 l1_coverage = clamp01(mix(l1_ac, l1_as, l1_blend));
    float day_u = clamp01(abs(sun_dir.y) / 0.3);
    float day_factor = day_u * day_u * (3.0 - 2.0 * day_u);
    p.shadow = linear_step(0.7, 1.0, dot(l1_coverage, vec2(0.25, 0.75)) * (1.0 + l1_blend)) * dampen(day_factor);

    p.extinction = mix(0.05, 0.1, smoothstep(0.0, 0.3, abs(sun_dir.y))) * (1.0 - 0.33 * rain_strength) * (1.0 - 0.6 * p.shadow);
    p.extinction *= 1.0 - 0.4 * linear_step(0.8, 1.0, p.coverage.y - p.coverage.y * p.blend);
    p.extinction *= 1.0 - 0.5 * p.blend;
    p.scattering = p.extinction * mix(1.0, 0.66, rain_strength);
    return p;
}

float clouds_phase_single(float c) {
    return 0.8 * max(klein_nishina_phase(c, 2600.0), henyey_greenstein_phase(c, 0.8))
         + 0.2 * henyey_greenstein_phase(c, -0.2);
}

float clouds_phase_multi(float c, vec3 g) {
    return 0.65 * henyey_greenstein_phase(c, g.x)
         + 0.10 * henyey_greenstein_phase(c, g.y)
         + 0.25 * henyey_greenstein_phase(c, -g.z);
}

float clouds_powder_effect(float density, float c) {
    float powder = pi * density / (density + 0.15);
    return mix(powder, 1.0, 0.8 * sqr(c * 0.5 + 0.5));
}

float clouds_cumulus_local_coverage(vec2 pos, CloudParams p) {
    pos += u_CamPos.xz * CLOUDS_SCALE + cu_wind_velocity * world_age;
    vec2 noise = vec2(texture(u_NoiseTex, 0.000002 * pos).x, texture(u_NoiseTex, 0.000027 * pos).w);

    float coverage_cu = 0.0, coverage_st = 0.0;
    if (p.blend < 1.0 - eps) {
        coverage_cu = mix(p.coverage.x, p.coverage.y, noise.x);
        coverage_cu = linear_step(1.0 - coverage_cu, 1.0, noise.y);
    }
    if (p.blend > eps) {
        coverage_st = cubic_smooth(linear_step(0.9 - p.coverage.x, 1.0, 2.0 * noise.x * p.coverage.y));
        coverage_st = 0.5 * coverage_st + coverage_st * linear_step(0.3, 0.6, noise.y);
        coverage_st = coverage_st / (coverage_st + 1.0);
    }
    return mix(coverage_cu, coverage_st, p.blend);
}

float clouds_cumulus_density(vec3 pos, CloudParams p) {
    float r = length(pos);
    if (r < clouds_cumulus_radius || r > clouds_cumulus_top_radius) return 0.0;

    float density = clouds_cumulus_local_coverage(pos.xz, p);
    float af = (r - clouds_cumulus_radius) * p.alt_scale;
    if (p.blend > eps) {
        float st = clamp01(density * dampen(clamp01(2.0 * af) * linear_step(0.0, 0.1, af) * linear_step(0.0, 0.6, 1.0 - af)));
        density = mix(density, st, p.blend);
    }
    density -= smoothstep(0.2, 1.0, af) * (0.6 - 0.3 * p.blend);
    density *= smoothstep(0.0, 0.2, af);
    if (density < eps) return 0.0;

    // Detalhe Worley (altura relativa ao planeta para manter precisao em float).
    vec3 wind = vec3(cu_wind_velocity.x * world_age, 0.0, cu_wind_velocity.y * world_age);
    vec3 wpos = vec3(pos.x + u_CamPos.x * CLOUDS_SCALE, r - planet_radius, pos.z + u_CamPos.z * CLOUDS_SCALE) + wind;
    float worley_0 = texture(u_WorleyBubbly, (wpos + 0.2 * wind) * 0.0009).x;
    float worley_1 = texture(u_WorleySwirley, (wpos + 0.4 * wind) * 0.005).x;

    float detail_fade = 0.20 * smoothstep(0.85, 1.0, 1.0 - af) - 0.35 * smoothstep(0.05, 0.5, af) + 0.6;
    density -= p.detail.x * sqr(worley_0) * dampen(1.0 - density);
    density -= p.detail.y * sqr(worley_1) * dampen(1.0 - density) * detail_fade;
    density = lift(max0(density), mix(p.edge.x, p.edge.y, af));
    return density * (0.1 + 0.9 * smoothstep(0.2, 0.7, af));
}

float clouds_cumulus_optical_depth(vec3 origin, vec3 dir, float dither, int steps, CloudParams p) {
    float step_length = 0.1 * clouds_cumulus_thickness / float(steps);
    vec3 ray_pos = origin;
    vec4 ray_step = vec4(dir, 1.0) * step_length;
    float od = 0.0;
    for (int i = 0; i < steps; ++i) {
        ray_step *= 2.0;
        od += clouds_cumulus_density(ray_pos + ray_step.xyz * dither, p) * ray_step.w;
        ray_pos += ray_step.xyz;
    }
    return od;
}

vec2 clouds_cumulus_scattering(float density, float light_od, float sky_od, float ground_od,
                               float step_T, float c, float bounced, CloudParams p) {
    vec2 scattering = vec2(0.0);
    float scatter_amount = p.scattering;
    float extinct_amount = p.extinction;
    float integral = (1.0 - step_T) / p.extinction;
    float powder = clouds_powder_effect(density + density * p.blend, c);
    float falloff = 0.55 * mix(lift(clamp01(p.scattering / 0.1), 0.33), 1.0, c * 0.5 + 0.5);
    float phase = clouds_phase_single(c);
    vec3 phase_g = pow(vec3(0.6, 0.9, 0.3), vec3(1.0 + light_od));

    for (int i = 0; i < 6; ++i) {
        float sky_T = exp(-extinct_amount * sky_od);
        scattering.x += scatter_amount * exp(-extinct_amount * light_od) * phase * (1.0 - 0.5 * p.shadow);
        scattering.x += scatter_amount * exp(-extinct_amount * ground_od) * isotropic_phase * bounced;
        scattering.x += scatter_amount * sky_T * isotropic_phase * p.shadow * 0.5;
        scattering.y += scatter_amount * sky_T * isotropic_phase;
        scatter_amount *= falloff * powder;
        extinct_amount *= 0.4;
        phase_g *= 0.8;
        powder = mix(powder, sqrt(powder), 0.5);
        phase = clouds_phase_multi(c, phase_g);
    }
    return scattering * integral;
}

vec3 clouds_aerial_perspective(vec3 clouds_scattering, float clouds_T, vec3 origin, vec3 cloud_pos,
                               vec3 ray_dir, vec3 clear_sky) {
    vec3 ray_end = mix(origin, cloud_pos, 2.0);
    vec3 air_T;
    if (dot(origin, origin) < dot(ray_end, ray_end)) {
        air_T = clamp01(atmosphere_transmittance(origin, ray_dir) / max(atmosphere_transmittance(ray_end, ray_dir), vec3(1e-6)));
    } else {
        air_T = clamp01(atmosphere_transmittance(ray_end, -ray_dir) / max(atmosphere_transmittance(origin, -ray_dir), vec3(1e-6)));
    }
    clear_sky = mix(clear_sky, sky_color / tau, rain_strength * mix(1.0, 0.9, time_sunrise + time_sunset));
    air_T = mix(air_T, vec3(air_T.x), 0.8 * rain_strength);
    return mix((1.0 - clouds_T) * clear_sky, clouds_scattering, air_T);
}

// rgb = luz espalhada pelas nuvens, a = transmitancia. terrain_dist < 0 quando o raio ve o ceu.
vec4 draw_cumulus(vec3 viewer, vec3 ray_dir, float terrain_dist, float dither, CloudParams p) {
    const int steps_horizon = CLOUDS_STEPS_HORIZON;
    const int steps_zenith = CLOUDS_STEPS_ZENITH;
    const int light_steps = 4;
    const float max_ray_length = 2e4;
    const float min_T = 0.075;
    const vec4 no_hit = vec4(0.0, 0.0, 0.0, 1.0);

    if (p.coverage.y < eps) return no_hit;

    float r = length(viewer);
    vec2 dists = intersect_spherical_shell(viewer, ray_dir, clouds_cumulus_radius, clouds_cumulus_top_radius);
    bool planet_hit = intersect_sphere(viewer, ray_dir, min(r - 10.0, planet_radius)).y >= 0.0;
    bool terrain_hit = terrain_dist >= 0.0 && r < clouds_cumulus_radius && terrain_dist < dists.x;
    if (dists.y < 0.0 || (planet_hit && r < clouds_cumulus_radius) || terrain_hit) return no_hit;

    int steps = int(mix(float(steps_horizon), float(steps_zenith), abs(ray_dir.y)));
    float ray_length = (terrain_dist >= 0.0) ? terrain_dist : dists.y;
    ray_length = clamp(ray_length - dists.x, 0.0, max_ray_length);
    float step_length = ray_length / float(steps);
    vec3 ray_step = ray_dir * step_length;
    vec3 ray_origin = viewer + ray_dir * (dists.x + step_length * dither);

    bool moonlit = sun_dir.y < -0.04;
    vec3 ldir = moonlit ? moon_dir : sun_dir;
    float c = dot(ray_dir, ldir);
    float bounced = 0.4 * ldir.y * rcp_pi;

    vec2 scattering = vec2(0.0);
    float T = 1.0;
    for (int i = 0; i < steps; ++i) {
        if (T < min_T) break;
        vec3 ray_pos = ray_origin + ray_step * float(i);
        float density = clouds_cumulus_density(ray_pos, p);
        if (density < eps) continue;

        float af = (length(ray_pos) - clouds_cumulus_radius) / clouds_cumulus_thickness;
        density *= 1.0 - smoothstep(0.95, 1.0, distance(ray_origin, ray_pos) / max_ray_length);
        float step_T = exp(-density * p.extinction * step_length);
        vec2 h = vec2(0.5);
        float light_od = clouds_cumulus_optical_depth(ray_pos, ldir, h.x, light_steps, p);
        float sky_od = clouds_cumulus_optical_depth(ray_pos, vec3(0.0, 1.0, 0.0), h.y, 1, p);
        float ground_od = mix(density, 1.0, clamp01(af * 2.0 - 1.0)) * af * clouds_cumulus_thickness;

        scattering += clouds_cumulus_scattering(density, light_od, sky_od, ground_od, step_T, c, bounced, p) * T;
        T *= step_T;
    }
    if (T > 0.999) return no_hit;

    vec3 light = sunlight_color * atmosphere_transmittance(ray_origin, ldir);
    light = atmosphere_post_processing(light) * (moonlit ? moon_color : sun_color);
    float clouds_T = linear_step(min_T, 1.0, T);
    vec3 result = scattering.x * light + scattering.y * sky_color;
    vec3 clear_sky = atmosphere_scattering(ray_dir, sun_color, sun_dir, moon_color, moon_dir);
    result = clouds_aerial_perspective(result, clouds_T, viewer, ray_origin, ray_dir, clear_sky);
    return vec4(max0(result), clouds_T);
}
