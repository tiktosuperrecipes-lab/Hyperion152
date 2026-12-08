// Nevoa aerea analitica portada do Photon Shaders v1.4 (sixthsurge e contribuidores).
// Uso pessoal; licenca em /hyperion/photon/LICENSE.txt.
// Requer: light_color e sky_color definidos pelo shader que inclui.
// Densidades de Mie reduzidas em relacao ao Photon para nao esconder os LODs distantes.

struct FogParams {
    vec3 rayleigh;
    vec3 mie_scattering;
    vec3 mie_extinction;
};

FogParams get_fog_params(vec3 weather) {
    FogParams p;
    vec3 rayleigh = from_srgb(vec3(0.31, 0.67, 1.0)) * 0.0005;
    p.rayleigh = mix(rayleigh * (1.0 + weather.y * weather.x), rayleigh, rain_strength);

    float blue_hour = linear_step(0.05, 1.0, exp(-190.0 * sqr(sun_dir.y + 0.07283)));
    float mie = 0.0045 * time_sunrise + 0.0001 * time_noon + 0.0032 * time_sunset
              + 0.0030 * time_midnight + 0.0015 * blue_hour;
    mie = mix(mie + 0.0008 * sqr(clamp01(weather.y / 0.8)), 0.012, rain_strength);
    float albedo = mix(0.9, 0.5, rain_strength);
    p.mie_scattering = vec3(albedo * mie);
    p.mie_extinction = vec3(mie);
    return p;
}

vec2 air_fog_airmass(float origin_y, vec3 dir, float len) {
    const vec2 falloff_start = vec2(30.0, 7.0) + 63.0;
    const vec2 half_life = vec2(30.0, 7.0);
    const vec2 mul = -1.0 / half_life;
    const vec2 add = -mul * falloff_start;
    vec2 a = origin_y * mul + add;
    vec2 p2 = exp2(a);
    vec2 am;
    if (abs(dir.y) < 1e-4) {
        am = p2 * len;
    } else {
        vec2 p1 = exp2(len * dir.y * mul + a);
        am = (p1 - p2) / (log(2.0) * mul * dir.y);
    }
    return clamp(am, vec2(0.0), vec2(len)) * 0.5;
}

// x = espalhamento, y = transmitancia. sun_vis >= 0: visibilidade do sol da luz volumetrica (ph_vl.glsl),
// que substitui a mascara de skylight no termo de sol; < 0: sem VL.
mat2x3 air_fog_vl(float origin_y, vec3 dir, float len, float skylight, FogParams fp, float sun_vis) {
    vec2 airmass = air_fog_airmass(origin_y, dir, len);
    vec3 od = fp.rayleigh * airmass.x + fp.mie_extinction * airmass.y;
    vec3 transmittance = exp(-od);
    vec3 integral = (1.0 - transmittance) / max(od, vec3(eps));
    vec3 rayleigh_s = integral * airmass.x * fp.rayleigh;
    vec3 mie_s = integral * airmass.y * fp.mie_scattering;

    float LoV = dot(dir, ph_light_dir());
    vec3 sky_part = 2.0 * (rayleigh_s + mie_s) * isotropic_phase * sky_color;
    vec3 scattering = vec3(0.0);
    float amount = 1.0;
    float anisotropy = 1.0;
    for (int i = 0; i < 4; ++i) {
        float phase = 0.7 * henyey_greenstein_phase(LoV, 0.5 * anisotropy)
                    + 0.3 * henyey_greenstein_phase(LoV, -0.2 * anisotropy);
        scattering += amount * (rayleigh_s * isotropic_phase + mie_s * phase) * light_color * (1.0 - 0.9 * rain_strength);
        amount *= 0.5;
        anisotropy *= 0.7;
    }
    float sky_mask = max(skylight, eye_skylight);
    scattering = sun_vis < 0.0 ? (scattering + sky_part) * sky_mask : scattering * sun_vis + sky_part * sky_mask;
    scattering += scattering * 0.75 * linear_step(0.05, 1.0, exp(-300.0 * sqr(sun_dir.y + 0.02)));
    return mat2x3(max0(scattering), transmittance);
}

mat2x3 air_fog_analytic(float origin_y, vec3 dir, float len, float skylight, FogParams fp) {
    return air_fog_vl(origin_y, dir, len, skylight, fp, -1.0);
}
