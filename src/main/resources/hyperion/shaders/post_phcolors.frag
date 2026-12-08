#version 330 core

// Cores de luz do quadro para terreno/LOD (8x1): texel 0 sol, 1 lua, 2 luz direta, 3 ceu ambiente,
// 4..7 coeficientes SH L1 da radiancia do ceu (com o chao refletindo ceu e sol), como o sky SH do Photon.
in vec2 v_Uv;
flat in vec3 v_SunColor;
flat in vec3 v_MoonColor;
flat in vec3 v_LightColor;
flat in vec3 v_SkyColor;

out vec4 fragColor;

#define sun_color v_SunColor
#define moon_color v_MoonColor
#define light_color v_LightColor
#define sky_color v_SkyColor

#include "ph_common.glsl"
#include "ph_uniforms.glsl"
#include "ph_atmosphere.glsl"

const int SH_SAMPLES = 64;
const float GROUND_ALBEDO = 0.2;

vec3 sh_coeff(int k) {
    vec3 c[4] = vec3[4](vec3(0.0), vec3(0.0), vec3(0.0), vec3(0.0));
    for (int i = 0; i < SH_SAMPLES; ++i) {
        // Esfera de Fibonacci (amostras uniformes).
        float y = 1.0 - (float(i) + 0.5) * (2.0 / float(SH_SAMPLES));
        float r = sqrt(max0(1.0 - y * y));
        float phi = float(i) * 2.39996323;
        vec3 d = vec3(r * cos(phi), y, r * sin(phi));
        vec3 basis = vec3(d.y, d.z, d.x) * 0.488603;
        if (d.y < 0.0) continue; // o hemisferio inferior (chao) entra analiticamente abaixo
        vec3 L = atmosphere_scattering(d, sun_color, sun_dir, moon_color, moon_dir);
        c[0] += L * 0.282095; c[1] += L * basis.x; c[2] += L * basis.y; c[3] += L * basis.z;
    }
    float w = 4.0 * pi / float(SH_SAMPLES);
    for (int j = 0; j < 4; ++j) c[j] *= w;

    // Chao: radiancia constante = albedo/pi * (irradiancia do ceu no zenite + luz direta).
    vec3 e_up = 0.886227 * c[0] + 1.023328 * c[1];
    vec3 Lg = GROUND_ALBEDO * rcp_pi * (e_up + light_color * max0(ph_light_dir().y));
    // Projecao analitica de radiancia constante no hemisferio inferior: c0 = Lg * 2pi * Y0, c1 (y) = -Lg * pi * 0.488603.
    c[0] += Lg * (2.0 * pi * 0.282095);
    c[1] += Lg * (-pi * 0.488603);
    return c[k];
}

void main() {
    int i = int(gl_FragCoord.x);
    vec3 c;
    if (i == 0) c = v_SunColor;
    else if (i == 1) c = v_MoonColor;
    else if (i == 2) c = v_LightColor * (1.0 - 0.8 * rain_strength);
    else if (i == 3) c = v_SkyColor;
    else c = sh_coeff(i - 4);
    fragColor = vec4(c, 1.0);
}
