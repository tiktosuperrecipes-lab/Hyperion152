// Sol, lua e estrelas portados do Photon Shaders v1.4 (sixthsurge e contribuidores).
// Uso pessoal; licenca em /hyperion/photon/LICENSE.txt.
// Requer: sun_color e moon_color definidos pelo shader que inclui.

const float sun_luminance = 1.0 / (tau * (1.0 - cos(sun_angular_radius)));
const float moon_luminance = 6.0;

vec3 draw_sun(vec3 ray_dir) {
    float nu = dot(ray_dir, sun_dir);
    const vec3 alpha = vec3(0.429, 0.522, 0.614);
    float center_to_edge = max0(sun_angular_radius - acos(clamp(nu, -1.0, 1.0)));
    vec3 limb_darkening = pow(vec3(1.0 - sqr(1.0 - center_to_edge)), 0.5 * alpha);
    return sun_luminance * sun_color * step(0.0, center_to_edge) * limb_darkening;
}

vec4 draw_moon(vec3 ray_dir) {
    const vec3 lit_color = vec3(0.75, 0.80, 1.00);
    const vec3 glow_color = vec3(0.70, 0.83, 1.00);
    vec3 md = moon_dir;
    float MoV = dot(ray_dir, md);
    if (MoV < cos(moon_angular_radius)) return vec4(0.0);

    float dist = clamp01(acos(clamp(MoV, -1.0, 1.0)) / moon_angular_radius);
    vec3 tangent = abs(md.y) > 0.999 ? vec3(1.0, 0.0, 0.0) : normalize(cross(vec3(0.0, 1.0, 0.0), md));
    vec3 bitangent = normalize(cross(tangent, md));
    mat3 tbn = mat3(tangent, bitangent, md);
    vec2 offset = fract(((ray_dir - md) * tbn).xy + 0.5);
    vec3 noise = texture(u_NoiseTex, 2.0 * offset).xyz;
    float moon_texture = pow1d5(noise.x) * 0.75 + 0.6 * cube(noise.y) - 0.1 * noise.z;

    float moon_dist = intersect_sphere(-md, ray_dir, moon_angular_radius).x;
    vec3 moon_normal = normalize(ray_dir * moon_dist - md);
    float light_angle = 0.125 * tau * u_MoonPhase;
    vec3 left_dir = normalize(cross(vec3(0.0, 1.0, 0.0), ray_dir));
    vec3 ldir = cos(light_angle) * -ray_dir + sin(light_angle) * left_dir;
    float moon_shadow = dampen(max0(dot(moon_normal, ldir)));
    float edge_glow = sqr(sqr(sqr(dist)));

    vec3 color = max(moon_shadow * lit_color * (1.0 + 4.0 * edge_glow), 0.5 * glow_color * (0.1 + 0.1 * edge_glow))
               * (0.2 + 0.8 * moon_texture);
    return vec4(moon_luminance * sqr(color), 1.0);
}

vec3 unstable_star_field(vec2 coord, float star_threshold) {
    vec4 noise = hash4(coord);
    float star = pow16(linear_step(star_threshold, 1.0, noise.x));
    vec3 color = blackbody(mix(4500.0, 8500.0, noise.y));
    star *= 1.0 - noise.z * cos(u_FrameTime * 2.0 + tau * noise.w);
    return star * color;
}

vec3 stable_star_field(vec2 coord, float star_threshold) {
    coord = abs(coord) + 33.3 * step(0.0, coord);
    vec2 i = floor(coord);
    vec2 f = coord - i;
    f = f * f * (3.0 - 2.0 * f);
    return unstable_star_field(i, star_threshold) * (1.0 - f.x) * (1.0 - f.y)
         + unstable_star_field(i + vec2(1.0, 0.0), star_threshold) * f.x * (1.0 - f.y)
         + unstable_star_field(i + vec2(0.0, 1.0), star_threshold) * f.y * (1.0 - f.x)
         + unstable_star_field(i + vec2(1.0, 1.0), star_threshold) * f.x * f.y;
}

vec3 draw_stars(vec3 celestial_dir) {
    float star_threshold = 1.0 - 0.025 * smoothstep(-0.2, 0.05, -sun_dir.y);
    vec2 coord = celestial_dir.xy / (abs(celestial_dir.z) + length(celestial_dir.xy)) + 41.21 * sign(celestial_dir.z);
    return stable_star_field(coord * 600.0, star_threshold);
}

// Ceu limpo (sem nuvens/nevoa): estrelas giram junto com a orbita do sol.
vec3 draw_sky_photon(vec3 ray_dir, vec3 atmosphere) {
    vec3 cz = sun_dir;
    vec3 cx = u_OrbitAxis;
    vec3 cy = cross(cz, cx);
    vec3 sky = draw_stars(vec3(dot(ray_dir, cx), dot(ray_dir, cy), dot(ray_dir, cz)));
    sky += draw_sun(ray_dir);
    vec4 moon = draw_moon(ray_dir);
    sky = sky * (1.0 - moon.a) + moon.rgb;
    sky *= atmosphere_transmittance(ray_dir.y, planet_radius) * (1.0 - rain_strength);
    return sky + atmosphere;
}
