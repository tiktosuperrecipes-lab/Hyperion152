// Iluminacao difusa no estilo do Photon Shaders v1.4 (get_diffuse_lighting, sss_approx, emissao por material),
// adaptada ao formato de vertice do Hyperion. Uso pessoal.

uniform sampler2D u_PhColors; // 8x1: sol, lua, luz direta, ceu ambiente, SH L1 do ceu (4 coef.), linear Rec.2020
uniform sampler3D u_LightVolume;    // cor da luz de bloco (BlockLightVolume): rgb sRGB * a, a = confianca
uniform vec3 u_LightVolumeOrigin;   // canto minimo relativo a camera
uniform int u_LightVolumeValid;
uniform float u_LightVolumeSize;    // aresta do volume em blocos
uniform sampler3D u_LightVolumeFar; // cascata grossa (mesmo formato)
uniform vec3 u_LightVolumeFarOrigin;
uniform float u_LightVolumeFarSize;
uniform int u_LightVolumeFarValid;
#include "dyn_light.glsl"
uniform int u_PhLinear;       // 1 = saida HDR linear para o pos-processamento

#ifndef PH_EMISSION_SCALE
#define PH_EMISSION_SCALE 40.0
#endif
#ifndef PH_BLOCKLIGHT_SCALE
#define PH_BLOCKLIGHT_SCALE 6.0
#endif
const float PH_VANILLA_EXPOSURE = 1.5; // mesma escala do vanilla linearizado no composite
const float PH_LINEAR_FLAG = 4.0;      // alpha > 1.05 => pixel ja em HDR linear

struct PhMaterial {
    vec3 albedo;
    vec3 emission;
    float sss;
    float sheen;
    float metal;
};

vec3 ph_light_color() { return texelFetch(u_PhColors, ivec2(2, 0), 0).rgb; }
vec3 ph_sky_color() { return texelFetch(u_PhColors, ivec2(3, 0), 0).rgb; }

// Irradiancia do ceu na normal (SH L1 calculado em post_phcolors), escalada para o brilho de ph_sky_color no zenite.
vec3 ph_sky_irradiance(vec3 N) {
    vec3 c0 = texelFetch(u_PhColors, ivec2(4, 0), 0).rgb, c1 = texelFetch(u_PhColors, ivec2(5, 0), 0).rgb;
    vec3 c2 = texelFetch(u_PhColors, ivec2(6, 0), 0).rgb, c3 = texelFetch(u_PhColors, ivec2(7, 0), 0).rgb;
    vec3 e = 0.886227 * c0 + 1.023328 * (c1 * N.y + c2 * N.z + c3 * N.x);
    vec3 up = 0.886227 * c0 + 1.023328 * c1;
    float k = dot(ph_sky_color(), luminance_weights_rec2020) / max(dot(up, luminance_weights_rec2020), 1e-5);
    return max(e, vec3(0.0)) * k;
}

// Cor da luz de bloco (sRGB); ph_sample_block_tint troca pela cor do volume quando disponivel.
vec3 ph_block_tint = vec3(1.0, 0.75, 0.63);
float ph_sun_fraction = 0.0;      // fracao da luz do sol/lua no ultimo ph_diffuse
float ph_emission_fraction = 0.0; // fracao da emissao no ultimo ph_diffuse

void ph_sample_block_tint(vec3 rel_pos, vec3 N) {
    vec3 p = rel_pos + N * 0.5;
    vec4 v = vec4(0.0);
    if (u_LightVolumeFarValid == 1) { // cascata grossa (2 blocos por celula) alem do volume fino
        vec3 uf = (p - u_LightVolumeFarOrigin) / u_LightVolumeFarSize;
        if (clamp01(uf) == uf) v = texture(u_LightVolumeFar, uf.xzy);
    }
    if (u_LightVolumeValid == 1) {
        vec3 uvw = (p - u_LightVolumeOrigin) / u_LightVolumeSize;
        if (clamp01(uvw) == uvw) {
            vec3 e = min(uvw, 1.0 - uvw) * u_LightVolumeSize; // blocos ate a borda: transicao suave para o grosso
            float w = u_LightVolumeFarValid == 1 ? clamp(min(e.x, min(e.y, e.z)) / 4.0, 0.0, 1.0) : 1.0;
            v = mix(v, texture(u_LightVolume, uvw.xzy), w); // volume: x, depois z, depois y
        }
    }
    ph_block_tint = mix(ph_block_tint, v.rgb / max(v.a, 1e-3), v.a); // rgb pre-multiplicado pela confianca
}

// Luz dinamica sobre a luz de bloco: a cor so troca onde a fonte dinamica supera a luz ja colocada.
float ph_apply_dyn_light(vec3 rel_pos, vec3 N, float bl) {
    if (u_DynLightCount == 0) return bl;
    float dl = min(dyn_light(rel_pos, N), 13.5 / 15.0); // teto: fora da faixa pow12 reservada a propria fonte
    ph_block_tint = mix(ph_block_tint, dyn_color, clamp((dl - bl) * 7.5 + 0.5, 0.0, 1.0) * step(0.0, dl - 0.5 / 15.0));
    return max(bl, dl);
}

float ph_light_level(float coord) { return linear_step(1.0 / 32.0, 31.0 / 32.0, coord); }

float ph_pow8(float x) { x *= x; x *= x; return x * x; }
float ph_pow12(float x) { x *= x; x *= x; return x * x * x; }

vec3 ph_from_vanilla(vec3 srgb) { return from_srgb(max(srgb, vec3(0.0))) * PH_VANILLA_EXPOSURE; }

// Codigos = mascaras de material do Photon (block.properties - 10000), gerados por id em MeshGeometry.
PhMaterial ph_material(int code, vec3 srgb, vec3 block_pos) {
    PhMaterial m;
    m.albedo = from_srgb(srgb);
    m.emission = vec3(0.0);
    m.sss = 0.0;
    m.sheen = 0.0;
    m.metal = 0.0;
    if (code <= 0) return m;

    vec3 hsl = rgb_to_hsl(srgb);
    vec3 asq = sqrt(max(m.albedo, vec3(0.0)));
    if (code >= 2 && code <= 4) { m.sss = 0.5; m.sheen = 1.0; }
    else if (code == 5)  { m.sss = 1.0; m.sheen = 0.5; }
    else if (code == 8)  m.sss = 0.75;
    else if (code == 14) m.sss = 0.6;
    else if (code == 15) m.sss = 0.1;
    else if (code == 12 || code == 18) m.metal = 1.0;
    else if (code == 32) m.emission = asq * (0.1 + 0.9 * cube(hsl.z));
    else if (code == 35) m.emission = 0.85 * asq * hsl.z * linear_step(0.4, 0.6, 0.2 * hsl.y + 0.55 * hsl.z);
    else if (code == 36) m.emission = 0.85 * asq * linear_step(0.78, 0.85, hsl.z);
    else if (code == 39) m.emission = 2.0 * asq * (0.2 + 0.8 * isolate_hue(hsl, 30.0, 15.0)) * step(0.4, hsl.y) * hsl.z;
    else if (code == 40) m.emission = 0.6 * asq * (0.1 + 0.9 * cube(hsl.z));
    else if (code == 42) m.emission = 0.8 * asq * step(0.73, 0.8 * hsl.z);
    else if (code == 47) m.emission = 0.75 * asq * isolate_hue(hsl, 310.0, 50.0);
    else if (code == 58) m.emission = 0.33 * asq;
    else if (code == 62) m.emission = vec3(0.06); // portal: escala de exposicao do Hyperion (1.0 estoura em branco)
    else if (code == 63) m.emission = vec3(1.0);
    return m;
}

// SSS aproximado (sss_approx do Photon com profundidade vinda da busca de bloqueadores).
vec3 ph_sss(PhMaterial m, float nu, float NoL, float depth) {
    if (m.sss < 1e-3 && m.sheen < 1e-3) return vec3(0.0);
    vec3 coeff = m.albedo * inversesqrt(dot(m.albedo, luminance_weights_rec2020) + eps);
    coeff = 0.75 * clamp01(coeff);
    coeff = (1.0 - coeff) * 14.0 / max(m.sss, 1e-3);
    float phase = mix(isotropic_phase, henyey_greenstein_phase(nu, 0.7), 0.33);
    vec3 sss = 5.0 * phase * exp2(-coeff * depth) * dampen(m.sss) * pi;
    vec3 sheen = 0.8 * exp2(-coeff * depth) * henyey_greenstein_phase(nu, 0.5)
        * linear_step(-0.8, -0.2, nu) * m.sheen / max(m.albedo, vec3(0.02));
    return (sss + sheen) * (clamp01(NoL) * 0.8 + 0.2);
}

// N: normal geometrica; L: direcao da luz; V: fragmento -> camera; bl/sl: niveis 0..1.
// shadow: visibilidade colorida; sss_depth/sss_vis: profundidade e visibilidade do SSS; cloud: sombra das nuvens.
vec3 ph_diffuse(PhMaterial m, vec3 N, vec3 L, vec3 V, float bl, float sl, float ao, vec3 shadow,
                float sss_depth, float sss_vis, float cloud, float day) {
    vec3 light_color = ph_light_color();
    vec3 sky_color = ph_sky_color();
    float NoL = dot(N, L);
    float nu = -dot(L, V);
    float directional = (0.9 + 0.1 * N.x) * (0.8 + 0.2 * abs(N.y));

    float f = ph_pow8(bl) + 0.18 * sqr(bl) + 0.16 * dampen(bl);
    f *= mix(cube(ao), 1.0, clamp01(f));
    f *= 1.0 - 0.2 * day * sl - 0.2 * sl;
    f += min(2.7 * ph_pow12(bl), 0.9);
    f *= smoothstep(0.0, 0.125, bl);
    vec3 lighting = f * directional * PH_BLOCKLIGHT_SCALE * from_srgb(ph_block_tint);

    vec3 skylight_up = sky_color * ao;
    vec3 skylight = mix(skylight_up, ph_sky_irradiance(N) * ao, sqr(sl));
    skylight = mix(skylight, 0.5 * skylight_up * ao, m.sss);
    lighting += skylight * sqr(sl);

    float diffuse = lift(max0(NoL), 0.25) * (1.0 - 0.5 * m.sss) * sqr(ao);
    float shadow_max = max(shadow.r, max(shadow.g, shadow.b));
    float bounced = 0.033 * (1.0 - shadow_max) * (1.0 - 0.1 * max0(N.y)) * pow1d5(ao) * pow4(sl);
    vec3 sss = ph_sss(m, nu, NoL, sss_depth) * sss_vis;
    vec3 sun = (diffuse * shadow + bounced + sss) * light_color * cloud;
    vec3 emis = m.emission * PH_EMISSION_SCALE;
    lighting += sun + emis;
    lighting += 0.15 * directional * ao * (1.0 - sqr(sl));
    float total = max(dot(lighting, luminance_weights_rec2020), 1e-6);
    ph_sun_fraction = clamp01(dot(sun, luminance_weights_rec2020) / total);
    ph_emission_fraction = clamp01(dot(emis, luminance_weights_rec2020) / total);

    return max0(lighting) * m.albedo * rcp_pi * (1.0 - 0.5 * m.metal);
}

vec4 ph_output(vec3 hdr, float alpha) {
    // Terreno: alpha = PH_LINEAR_FLAG + (sol*16 + emissao)/256 (4 bits cada, exato em RGBA16F), para o composite
    // aplicar o AO so no ambiente e as sombras SSRT so na luz do sol.
    if (u_PhLinear == 1) {
        if (alpha != PH_LINEAR_FLAG) return vec4(hdr, alpha);
        float q = floor(ph_sun_fraction * 15.0 + 0.5) * 16.0 + floor(ph_emission_fraction * 15.0 + 0.5);
        return vec4(hdr, alpha + q / 256.0);
    }
    vec3 c = max(hdr * rec2020_to_rec709, vec3(0.0));
    return vec4(pow(c / (1.0 + c), vec3(1.0 / 2.2)), clamp01(alpha));
}
