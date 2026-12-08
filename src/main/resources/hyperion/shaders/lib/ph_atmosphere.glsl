// Atmosfera portada do Photon Shaders v1.4 (sixthsurge e contribuidores).
// Uso pessoal; licenca em /hyperion/photon/LICENSE.txt.
//
// Funcoes de mapeamento da LUT baseadas na implementacao de Eric Bruneton (2017):
// Copyright (c) 2017 Eric Bruneton. All rights reserved.
// Redistribution and use in source and binary forms, with or without modification, are permitted
// provided that the following conditions are met:
// 1. Redistributions of source code must retain the above copyright notice, this list of conditions
//    and the following disclaimer.
// 2. Redistributions in binary form must reproduce the above copyright notice, this list of
//    conditions and the following disclaimer in the documentation and/or other materials provided
//    with the distribution.
// 3. Neither the name of the copyright holder nor the names of its contributors may be used to
//    endorse or promote products derived from this software without specific prior written permission.
// THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS" AND ANY EXPRESS OR
// IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE IMPLIED WARRANTIES OF MERCHANTABILITY AND
// FITNESS FOR A PARTICULAR PURPOSE ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDER OR
// CONTRIBUTORS BE LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL
// DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES; LOSS OF USE,
// DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER
// IN CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF
// THE USE OF THIS SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.

const vec3 sunlight_color = vec3(1.051, 0.985, 0.940);
const float sun_angular_radius = 2.0 * degree;
const float moon_angular_radius = 3.0 * degree;

const ivec3 scattering_res = ivec3(16, 64, 32);
const float min_mu_s = -0.35;
const float planet_radius = 6371e3;
const float atmosphere_inner_radius = planet_radius - 1e3;
const float atmosphere_outer_radius = planet_radius + 110e3;
const float atmosphere_thickness = atmosphere_outer_radius - atmosphere_inner_radius;
const float atmosphere_inner_radius_sq = atmosphere_inner_radius * atmosphere_inner_radius;
const float atmosphere_outer_radius_sq = atmosphere_outer_radius * atmosphere_outer_radius;

const vec2 air_scale_heights = vec2(8.4e3, 1.25e3);
const vec3 air_rayleigh_coefficient = vec3(8.059375432e-06, 1.671209429e-05, 4.080133294e-05) * rec709_to_rec2020;
const vec3 air_mie_coefficient = vec3(1.666442358e-06, 1.812685127e-06, 1.958927896e-06) * rec709_to_rec2020;
const vec3 air_ozone_coefficient = vec3(8.304280072e-07, 1.314911970e-06, 5.440679729e-08) * rec709_to_rec2020;
const mat3 air_extinction_coefficients = mat3(air_rayleigh_coefficient, air_mie_coefficient, air_ozone_coefficient);

float get_uv_from_unit_range(float v, int res) {
    return v * (1.0 - 1.0 / float(res)) + 0.5 / float(res);
}

vec3 atmosphere_mie_phase_sun(float nu) {
    return vec3(nvidia_phase_area(nu, 0.85, 1.0, sun_angular_radius),
                nvidia_phase_area(nu, 0.86, 1.0, sun_angular_radius),
                nvidia_phase_area(nu, 0.87, 1.0, sun_angular_radius)) * 0.2;
}

vec3 atmosphere_mie_phase_moon(float nu) {
    float t = u_MoonPhase / 4.0;
    t = t > 1.0 ? 2.0 - t : t;
    t = sqr(1.0 - t) * 0.04 + 0.96;
    const float r = 2.0 * moon_angular_radius;
    return vec3(nvidia_phase_area(nu, 0.895 * t, 1.0, r),
                nvidia_phase_area(nu, 0.900 * t, 1.0, r),
                nvidia_phase_area(nu, 0.905 * t, 1.0, r)) * 1.02;
}

vec3 atmosphere_post_processing(vec3 atmosphere) {
    float boost = 0.10 + 0.20 * exp(-150.0 * sqr(sun_dir.y + 0.07283));
    return mix(vec3(dot(atmosphere, luminance_weights_rec2020)), atmosphere, 1.0 + boost);
}

float scattering_u_nu(float nu, float mu, float mu_s) {
    float half_range = sqrt((1.0 - mu * mu) * (1.0 - mu_s * mu_s));
    float nu_min = mu * mu_s - half_range;
    float nu_max = mu * mu_s + half_range;
    float u = (nu_min == nu_max) ? nu_min : (nu - nu_min) / (nu_max - nu_min);
    return get_uv_from_unit_range(u, scattering_res.x);
}

float scattering_u_mu_s(float mu_s) {
    const float H = sqrt(atmosphere_outer_radius_sq - atmosphere_inner_radius_sq);
    const float d_min = atmosphere_thickness;
    const float d_max = H;
    float D = intersect_sphere(min_mu_s, atmosphere_inner_radius, atmosphere_outer_radius).y;
    float A = (D - d_min) / (d_max - d_min);
    float d = intersect_sphere(mu_s, atmosphere_inner_radius, atmosphere_outer_radius).y;
    float a = (d - d_min) / (d_max - d_min);
    return get_uv_from_unit_range(max0(1.0 - a / A) / (1.0 + a), scattering_res.z);
}

// Ceu (Rayleigh + Mie) iluminado por sol e lua, a partir da LUT pre-computada do Photon.
vec3 atmosphere_scattering(vec3 ray_dir, vec3 sun_col, vec3 sun_d, vec3 moon_col, vec3 moon_d) {
    float mu = ray_dir.y;
    float nu_sun = dot(ray_dir, sun_d);
    float nu_moon = dot(ray_dir, moon_d);
    float mu_sun = sun_d.y;
    float mu_moon = moon_d.y;

    float horizon_mu = mix(-0.01, 0.03, clamp01(smoothstep(-0.05, 0.1, mu_sun) + smoothstep(0.05, 0.1, mu_moon)));
    mu = max(mu, horizon_mu);

    float u_nu_sun = scattering_u_nu(nu_sun, mu, mu_sun);
    float u_nu_moon = scattering_u_nu(nu_moon, mu, mu_moon);

    if (mu > 0.0) mu *= sqrt(sqrt(mu));

    const float r = planet_radius;
    const float H = sqrt(atmosphere_outer_radius_sq - atmosphere_inner_radius_sq);
    const float rho = sqrt(max(planet_radius * planet_radius - atmosphere_inner_radius_sq, 0.0));
    float rmu = r * mu;
    float discriminant = rmu * rmu - r * r + atmosphere_inner_radius_sq;
    float u_mu;
    if (mu < 0.0 && discriminant >= 0.0) {
        float d = -rmu - sqrt(max0(discriminant));
        float d_min = r - atmosphere_inner_radius;
        float d_max = rho;
        u_mu = d_max == d_min ? 0.0 : (d - d_min) / (d_max - d_min);
        u_mu = 0.5 - 0.5 * get_uv_from_unit_range(u_mu, scattering_res.y / 2);
    } else {
        float d = -rmu + sqrt(discriminant + H * H);
        float d_min = atmosphere_outer_radius - r;
        float d_max = rho + H;
        u_mu = (d - d_min) / (d_max - d_min);
        u_mu = 0.5 + 0.5 * get_uv_from_unit_range(u_mu, scattering_res.y / 2);
    }

    float u_mu_sun = scattering_u_mu_s(mu_sun);
    float u_mu_moon = scattering_u_mu_s(mu_moon);

    vec3 sc = textureLod(u_ScatterLut, vec3(u_nu_sun * 0.5, u_mu, u_mu_sun), 0.0).rgb;
    vec3 sm = textureLod(u_ScatterLut, vec3(u_nu_sun * 0.5 + 0.5, u_mu, u_mu_sun), 0.0).rgb;
    vec3 mc = textureLod(u_ScatterLut, vec3(u_nu_moon * 0.5, u_mu, u_mu_moon), 0.0).rgb;
    vec3 mm = textureLod(u_ScatterLut, vec3(u_nu_moon * 0.5 + 0.5, u_mu, u_mu_moon), 0.0).rgb;

    vec3 atmosphere = (sc + sm * atmosphere_mie_phase_sun(nu_sun)) * sun_col
                    + (mc + mm * atmosphere_mie_phase_moon(nu_moon)) * moon_col;
    return atmosphere_post_processing(atmosphere);
}

float chapman_function_approx(float x, float cos_theta) {
    float c = sqrt(half_pi * x);
    if (cos_theta >= 0.0) {
        return c / ((c - 1.0) * cos_theta + 1.0);
    }
    float sin_theta = sqrt(clamp01(1.0 - sqr(cos_theta)));
    return c / ((c - 1.0) * cos_theta - 1.0) + 2.0 * c * exp(x - x * sin_theta) * sqrt(sin_theta);
}

vec3 atmosphere_transmittance(float mu, float r) {
    if (intersect_sphere(mu, max(r, planet_radius + 10.0), planet_radius).x >= 0.0) return vec3(0.0);
    const vec2 rcp_scale_heights = 1.0 / air_scale_heights;
    const vec2 scaled_planet_radius = planet_radius * rcp_scale_heights;
    vec2 density = exp(r * -rcp_scale_heights + scaled_planet_radius);
    vec2 airmass = air_scale_heights * density;
    airmass.x *= chapman_function_approx(r * rcp_scale_heights.x, mu);
    airmass.y *= chapman_function_approx(r * rcp_scale_heights.y, mu);
    return clamp01(exp(-(air_extinction_coefficients * airmass.xyx)));
}

vec3 atmosphere_transmittance(vec3 ray_origin, vec3 ray_dir) {
    float r_sq = dot(ray_origin, ray_origin);
    float rcp_r = inversesqrt(r_sq);
    float mu = dot(ray_origin, ray_dir) * rcp_r;
    return atmosphere_transmittance(mu, r_sq * rcp_r);
}
