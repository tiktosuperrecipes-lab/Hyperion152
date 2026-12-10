// Tonemap Lottes e grading portados do Photon Shaders v1.4 (sixthsurge e contribuidores).
// Uso pessoal; licenca em /hyperion/photon/LICENSE.txt.

#ifndef GRADE_SATURATION
#define GRADE_SATURATION 0.98
#endif
#ifndef GRADE_CONTRAST
#define GRADE_CONTRAST 1.05
#endif

// Lottes (2016): a = 1.5, d = 0.91, hdr_max = 8, mid_in = 0.26, mid_out = 0.32
vec3 tonemap_lottes(vec3 x) {
    return pow(x, vec3(1.5)) / (pow(x, vec3(1.365)) * 1.31211 + 0.20566);
}

vec3 grade_input(vec3 rgb) {
    rgb *= 0.83;
    float lum = dot(rgb, luminance_weights_rec2020);
    return max0(mix(vec3(lum), rgb, GRADE_SATURATION));
}

vec3 gain(vec3 x, float k) {
    vec3 a = 0.5 * pow(2.0 * mix(x, 1.0 - x, step(0.5, x)), vec3(k));
    return mix(a, 1.0 - a, step(0.5, x));
}

vec3 grade_output(vec3 rgb) {
    rgb = sqrt(rgb);
    vec3 hsl = rgb_to_hsl(rgb);
    hsl.y *= 1.0 + 0.10 * isolate_hue(hsl, 210.0, 20.0);
    rgb = gain(clamp01(hsl_to_rgb(hsl)), GRADE_CONTRAST);
    return sqr(rgb);
}

// Rec.2020 linear (HDR) -> sRGB de exibicao.
vec3 photon_display(vec3 hdr) {
    vec3 c = tonemap_lottes(grade_input(max0(hdr)));
    c = clamp01(clamp01(c) * rec2020_to_rec709);
    c = grade_output(c);
    return srgb_eotf(c);
}
