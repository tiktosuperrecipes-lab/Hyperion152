#version 330 core

// Exposicao automatica "simple" do Photon (c4_taa_exposure.vsh): media do mip, calibracao de fotometro, adaptacao temporal.
uniform sampler2D u_Lum;
uniform sampler2D u_PrevExposure;
uniform float u_Dt;
uniform int u_Reset;
uniform float u_LumTopLevel;

out vec4 fragColor;

#ifndef AUTO_EXPOSURE_BIAS
#define AUTO_EXPOSURE_BIAS 0.0
#endif
const float AUTO_EXPOSURE_MIN = -2.0;
const float AUTO_EXPOSURE_MAX = 0.0;
const float RATE_DIM_TO_BRIGHT = 2.0;
const float RATE_BRIGHT_TO_DIM = 1.0;
const float calibration = exp2(AUTO_EXPOSURE_BIAS) * 12.5 / 100.0 / 1.2;

void main() {
    float min_lum = calibration * exp2(AUTO_EXPOSURE_MIN);
    float max_lum = calibration * exp2(AUTO_EXPOSURE_MAX);
    float lum = clamp(textureLod(u_Lum, vec2(0.5), u_LumTopLevel).r, min_lum, max_lum);
    float target = calibration / lum;
    float prev = texelFetch(u_PrevExposure, ivec2(0), 0).r;
    if (u_Reset == 1 || isnan(prev) || isinf(prev) || prev <= 0.0) prev = target;
    float rate = target < prev ? RATE_DIM_TO_BRIGHT : RATE_BRIGHT_TO_DIM;
    float exposure = mix(target, prev, exp(-rate * u_Dt));
    fragColor = vec4(exposure, 0.0, 0.0, 1.0);
}
