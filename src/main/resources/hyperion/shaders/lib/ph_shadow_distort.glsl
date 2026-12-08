// Distorcao do shadow map do Photon Shaders v1.4 (shadows/distortion.glsl): resolucao concentrada perto do jogador.
const float PH_SHADOW_DISTORTION = 0.85;

float ph_shadow_distortion_factor(vec2 p) {
    vec2 q = p * p;
    return sqrt(sqrt(dot(q, q))) * PH_SHADOW_DISTORTION + (1.0 - PH_SHADOW_DISTORTION);
}

vec2 ph_distort_shadow(vec2 p) { return p / ph_shadow_distortion_factor(p); }
