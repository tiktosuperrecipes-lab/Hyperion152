#version 330 core

// Bloom + exposicao + tonemap/grading do Photon (c19_color_grading). Alpha = luma para o FXAA.
uniform sampler2D u_Hdr;
uniform sampler2D u_Bloom;
uniform sampler2D u_Exposure;
uniform float u_FrameOffset;

in vec2 v_Uv;
out vec4 fragColor;

#include "ph_common.glsl"
#include "ph_grade.glsl"

#ifndef BLOOM_ENABLED
#define BLOOM_ENABLED 1
#endif
#ifndef BLOOM_INTENSITY
#define BLOOM_INTENSITY 0.12
#endif

void main() {
    vec3 color = max0(texture(u_Hdr, v_Uv).rgb);
#if BLOOM_ENABLED
    vec3 bloom = texture(u_Bloom, v_Uv).rgb;
    color = mix(color, bloom, BLOOM_INTENSITY);
#endif
    color *= texelFetch(u_Exposure, ivec2(0), 0).r;
    color = photon_display(color);
    color = clamp01(color + (ign(gl_FragCoord.xy + u_FrameOffset) - 0.5) / 255.0);
    fragColor = vec4(color, dot(color, vec3(0.299, 0.587, 0.114)));
}
