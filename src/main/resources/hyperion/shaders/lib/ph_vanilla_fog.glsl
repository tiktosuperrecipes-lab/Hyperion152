// Fora do Photon (agua, lava, Nether, End): nevoa vanilla com os parametros GL do quadro, em HDR linear.
// Requer: ph_common.glsl.
uniform int u_FogMode;     // 0 nenhuma, 1 linear, 2 exp, 3 exp2
uniform vec4 u_FogParams;  // inicio, fim, densidade, meio (0 ar, 1 agua, 2 lava)
uniform vec3 u_FogColor;   // sRGB vanilla

const vec3 WATER_FOG_ABSORPTION = vec3(0.16, 0.045, 0.02);

bool vanilla_fog_underwater() { return u_FogMode > 0 && u_FogParams.w > 0.5 && u_FogParams.w < 1.5; }

// [0] = espalhamento, [1] = transmitancia (mesma forma da nevoa aerea do Photon).
mat2x3 vanilla_fog(float dist) {
    if (u_FogMode == 0) return mat2x3(vec3(0.0), vec3(1.0));
    vec3 fog_col = pow(max(u_FogColor, vec3(0.0)), vec3(2.2)) * rec709_to_rec2020 * 1.5;
    float f;
    if (u_FogMode == 1) f = linear_step(u_FogParams.x, u_FogParams.y, dist);
    else if (u_FogMode == 2) f = 1.0 - exp(-u_FogParams.z * dist);
    else f = 1.0 - exp(-sqr(u_FogParams.z * dist));
    vec3 T = vec3(1.0 - f);
    if (vanilla_fog_underwater()) T *= exp(-WATER_FOG_ABSORPTION * dist); // absorcao por canal como no Photon
    return mat2x3(fog_col * (1.0 - T), T);
}
