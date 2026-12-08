// Nevoa da agua com a camera submersa (water_fog_simple do Photon). Requer light_color, sky_color, ph_fog.
// water_fog_simple do Photon com os coeficientes de submerso (WATER_*_UNDERWATER), no lugar da nevoa vanilla.
const vec3 UW_ABSORPTION = vec3(0.20, 0.08, 0.04) * rec709_to_rec2020;
const float UW_SCATTERING = 0.03;
mat2x3 underwaterFog(vec3 rayDir, float dist) {
    vec3 ext = UW_ABSORPTION + UW_SCATTERING;
    vec3 albedo = UW_SCATTERING / ext;
    vec3 msf = 0.84 * albedo;
    float sl = eye_skylight;
    vec3 T = exp(-ext * max(dist, 2.0 - cube(sl)));
    float LoV = dot(rayDir, ph_light_dir());
    vec3 s = light_color * exp(-ext * 15.0 * sl) * smoothstep(0.0, 0.25, sl)
           * (0.7 * henyey_greenstein_phase(LoV, 0.4) + 0.3 * isotropic_phase);
    s += sky_color * sl * isotropic_phase;
    s *= (1.0 - T) * albedo * (1.0 + msf / (1.0 - msf));
    return mat2x3(s, T);
}
