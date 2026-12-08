#version 330 core

// Downsample do bloom do Photon (c5_c10_bloom_downsample): 9 taps na resolucao da origem.
uniform sampler2D u_Src;

in vec2 v_Uv;
out vec4 fragColor;

void main() {
    vec2 px = 1.0 / vec2(textureSize(u_Src, 0));
    vec3 c = texture(u_Src, v_Uv).rgb * 0.125;
    c += texture(u_Src, v_Uv + vec2( 1.0,  1.0) * px).rgb * 0.125;
    c += texture(u_Src, v_Uv + vec2(-1.0,  1.0) * px).rgb * 0.125;
    c += texture(u_Src, v_Uv + vec2( 1.0, -1.0) * px).rgb * 0.125;
    c += texture(u_Src, v_Uv + vec2(-1.0, -1.0) * px).rgb * 0.125;
    c += texture(u_Src, v_Uv + vec2( 2.0,  0.0) * px).rgb * 0.0625;
    c += texture(u_Src, v_Uv + vec2(-2.0,  0.0) * px).rgb * 0.0625;
    c += texture(u_Src, v_Uv + vec2( 0.0,  2.0) * px).rgb * 0.0625;
    c += texture(u_Src, v_Uv + vec2( 0.0, -2.0) * px).rgb * 0.0625;
    fragColor = vec4(min(c, vec3(6.0e4)), 1.0);
}
