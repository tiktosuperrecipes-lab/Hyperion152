// Extras do ceu portados do Photon Shaders v1.4 (uso pessoal; licenca em /hyperion/photon/LICENSE.txt):
// cirrus (camada fina 2D), aurora (volume emissivo, menos passos), arco-iris e clarao de relampago.
// Requer: ph_common, ph_uniforms, ph_atmosphere, ph_weather; light_color, sky_color, sun_color, moon_color.

uniform float u_Lightning; // clarao de relampago (0..1, queda de 0.75 s)
#ifndef SKY_CIRRUS
#define SKY_CIRRUS 1
#endif
#ifndef SKY_AURORA
#define SKY_AURORA 1
#endif
#ifndef SKY_RAINBOW
#define SKY_RAINBOW 1
#endif
uniform int u_SkyExtras;   // 0 = sem cirrus/aurora/arco-iris (opcoes)

const float clouds_cirrus_radius = planet_radius + 6000.0;
const float clouds_cirrus_thickness = 600.0;
const float clouds_cirrus_extinction = 0.15;
const vec2 ci_wind_velocity = vec2(34.641016, 20.0); // 40 m/s a 30 graus

float ph_world_day() { return floor(world_age / 1200.0); }

float clouds_cirrus_amount(vec3 weather) {
    float tw = 0.6 - 0.4 * sqr(linear_step(0.5, 0.9, weather.x)) + 0.4 * (1.0 - linear_step(0.0, 0.2, weather.x));
    float hw = 1.0 - 0.5 * linear_step(0.5, 0.75, weather.y);
    return clamp01(0.5 * tw * hw + 0.5 * rain_strength);
}

// rgb = espalhamento, a = transmitancia.
vec4 draw_cirrus(vec3 ray_dir, vec3 weather) {
    float amount = clouds_cirrus_amount(weather);
    if (u_SkyExtras == 0 || SKY_CIRRUS == 0 || ray_dir.y < 0.0 || amount < 0.01) return vec4(0.0, 0.0, 0.0, 1.0);
    float t = intersect_sphere(ray_dir.y, planet_radius, clouds_cirrus_radius).y;
    vec2 coord = ray_dir.xz * t + u_CamPos.xz * 10.0 + ci_wind_velocity * world_age;

    vec2 warp = texture(u_NoiseTex, 0.00002 * coord).yz - 0.5;
    float d = 0.7 * texture(u_NoiseTex, 0.000001 * coord + 0.004 * warp).x
            + 0.3 * texture(u_NoiseTex, 0.000008 * coord + 0.008 * warp).x;
    d = linear_step(0.7 - amount, 1.0, d);
    vec2 dc = coord + 0.3 * ci_wind_velocity * world_age;
    d -= 0.2 * texture(u_NoiseTex, dc * 0.00002 + 0.1 * warp).x;
    d -= 0.12 * texture(u_NoiseTex, dc * 0.00004 + 0.4 * warp).x;
    float day_u = clamp01(abs(sun_dir.y) / 0.3);
    d = mix(1.0, 0.75, cubic_smooth(day_u)) * cube(max0(d)) * 0.5;
    d *= linear_step(0.0, 0.08, ray_dir.y) * (1.0 - smoothstep(0.6, 1.0, t / 8e4));
    if (d < 1e-4) return vec4(0.0, 0.0, 0.0, 1.0);

    // Media de sqr(forma vertical) na camada = 1/3; caminho limitado como no Photon.
    float path = min(clouds_cirrus_thickness / max(ray_dir.y, 0.05), 1e3);
    float T = exp(-d * clouds_cirrus_extinction * path / 3.0);
    vec3 ldir = ph_light_dir();
    float c = dot(ray_dir, ldir);
    float phase = 0.7 * henyey_greenstein_phase(c, 0.7) + 0.3 * henyey_greenstein_phase(c, -0.2);
    vec3 light = sunlight_color * atmosphere_transmittance(ldir.y, clouds_cirrus_radius)
               * (sun_dir.y >= 0.0 ? sun_color : moon_color);
    vec3 s = (1.0 - T) * (light * phase * 1.6 * (1.0 - 0.8 * rain_strength) + sky_color * (0.5 * rcp_pi));
    s += u_Lightning * 4.0 * (1.0 - T) * (0.25 * rcp_pi);
    return vec4(s, T);
}

// ---- aurora ----
mat2x3 aurora_colors() {
    const mat2x3 table[6] = mat2x3[6](
        mat2x3(vec3(0.00, 1.00, 0.25), vec3(0.50, 0.70, 1.00)),
        mat2x3(vec3(0.00, 1.00, 0.25), vec3(0.50, 0.70, 1.00)),
        mat2x3(vec3(1.00, 0.00, 0.00), vec3(1.00, 0.50, 0.70)),
        mat2x3(vec3(1.00, 0.25, 1.00), vec3(0.25, 0.25, 1.00)),
        mat2x3(vec3(1.00, 0.50, 1.00), vec3(0.50, 0.70, 1.00)),
        mat2x3(vec3(1.00, 0.10, 0.00), vec3(1.00, 1.00, 0.25))
    );
    return table[int(hash1(ph_world_day() + 0.37) * 5.999)];
}

// Neve no bioma (temperatura < 0.15) e 1 dia em 5, so a noite (AURORA_SNOW = RARELY).
float aurora_amount() {
    float night = smoothstep(0.0, 0.2, -sun_dir.y);
    float snowy = linear_step(-0.6, -0.75, u_Biome.x);
    float rarely = step(0.8, hash1(ph_world_day() + 7.13));
    return night * snowy * rarely * (1.0 - rain_strength);
}

vec3 draw_aurora(vec3 ray_dir, float dither) {
    const int steps = 24;
    const float bottom = 1000.0, top = 3000.0, radius = 20000.0;
    float amount = aurora_amount();
    if (u_SkyExtras == 0 || SKY_AURORA == 0 || amount < 0.01 || ray_dir.y <= 0.0) return vec3(0.0);
    float d0 = bottom / ray_dir.y;
    float d1 = min(radius / max(length(ray_dir.xz), 1e-4), top / ray_dir.y);
    if (d0 > d1) return vec3(0.0);
    float step_length = (d1 - d0) / float(steps);
    vec3 pos = ray_dir * (d0 + step_length * dither);
    vec3 dstep = ray_dir * step_length;
    mat2x3 cols = aurora_colors();
    vec2 w0 = 0.005 * vec2(0.7, 0.1) * u_FrameTime, w1 = 0.008 * vec2(-0.1, -0.7) * u_FrameTime;
    vec3 emission = vec3(0.0);
    for (int i = 0; i < steps; ++i, pos += dstep) {
        float af = linear_step(bottom, top, pos.y);
        float fade = cube(1.0 - af) * linear_step(0.0, 0.025, af);
        float w = texture(u_NoiseTex, pos.xz * 0.00003 + w0).y + texture(u_NoiseTex, pos.xz * 0.00003 + w1).y;
        float shape = linear_step(1.0, 2.0, w) * fade;
        float r = length(pos.xz);
        float dist_fade = (1.0 - cube(r / radius)) * (1.0 - exp2(-0.001 * r));
        emission += mix(cols[0], cols[1], clamp01(dampen(af))) * (shape * dist_fade * step_length);
    }
    return 0.001 * emission * amount;
}

// ---- arco-iris ----
const vec3 rainbow_colors[9] = vec3[9](
    vec3(0.0), vec3(0.62743, 0.06903, 0.01637), vec3(0.79207, 0.52882, 0.06038),
    vec3(0.95671, 0.98861, 0.10440), vec3(0.32929, 0.91958, 0.08803), vec3(0.14214, 0.28723, 0.92209),
    vec3(0.04335, 0.01136, 0.89568), vec3(0.67078, 0.08039, 0.91205), vec3(0.0)
);

vec3 draw_single_rainbow(float angle, float a0, float a1) {
    float p = (angle - a0) / (a1 - a0);
    if (p < 0.0 || p > 1.0) return vec3(0.0);
    float i;
    float f = modf(p * 8.0 - 0.5, i);
    int k = clamp(int(i), 0, 7);
    return mix(rainbow_colors[k], rainbow_colors[k + 1], f) * (p - p * dampen(p));
}

vec3 draw_rainbows(vec3 color, vec3 dir, float dist, vec3 weather) {
    float amount = max(wetness, 0.5 * linear_step(0.6, 1.0, weather.y)) * (1.0 - rain_strength);
    if (u_SkyExtras == 0 || SKY_RAINBOW == 0 || amount < 1e-3 || sun_dir.y < 0.0) return color;
    float a = acos(clamp01(-dot(dir, sun_dir)));
    vec3 r1 = draw_single_rainbow(a, 44.0 * degree, 40.0 * degree);
    vec3 r2 = draw_single_rainbow(a, 45.5 * degree, 48.5 * degree);
    vec3 tr = mix(vec3(1.0, 0.75, 0.5), vec3(1.0), dampen(max0(dir.y)));
    vec3 rb = light_color * 0.1 * (3.0 * r1 + 0.5 * r2) * sqr(tr);
    return color + rb * amount * smoothstep(500.0, 600.0, dist) * smoothstep(0.0, 0.05, dir.y);
}

// ---- ceu do End: fundo roxo escuro, faixa de nebulosa (galaxia) e estrelas fixas ----
vec3 draw_end_sky(vec3 dir) {
    vec3 w = dir * dir; // projecao triplanar (sem costura)
    float neb = texture(u_NoiseTex, dir.xy * 0.7).x * w.z + texture(u_NoiseTex, dir.zy * 0.7).x * w.x
              + texture(u_NoiseTex, dir.xz * 0.7).x * w.y;
    float fine = texture(u_NoiseTex, dir.xz * 2.3 + dir.y).x;
    float band = exp(-18.0 * sqr(dot(dir, vec3(0.3, 0.8, 0.52))));
    vec3 neb_col = mix(vec3(0.40, 0.12, 0.65), vec3(0.08, 0.22, 0.60), neb);
    vec3 c = vec3(0.010, 0.006, 0.016) + neb_col * band * sqr(neb) * mix(0.6, 1.4, fine) * 0.06;
    vec2 coord = dir.xy / (abs(dir.z) + length(dir.xy)) + 41.21 * sign(dir.z);
    c += stable_star_field(coord * 600.0, 0.975) * (0.15 + 1.5 * band);
    return c;
}
