#version 330 core

// Gaussiana binomial de 9 taps do bloom do Photon (c12/c13), separavel.
uniform sampler2D u_Src;
uniform vec2 u_Dir; // (1,0) ou (0,1)

in vec2 v_Uv;
out vec4 fragColor;

const float W[5] = float[5](0.2734375, 0.21875, 0.109375, 0.03125, 0.00390625);

void main() {
    ivec2 size = textureSize(u_Src, 0);
    ivec2 texel = ivec2(gl_FragCoord.xy);
    ivec2 dir = ivec2(u_Dir);
    vec3 sum = vec3(0.0);
    float wsum = 0.0;
    for (int i = -4; i <= 4; ++i) {
        ivec2 p = texel + dir * i;
        float w = W[abs(i)] * float(clamp(p, ivec2(0), size - 1) == p);
        sum += texelFetch(u_Src, clamp(p, ivec2(0), size - 1), 0).rgb * w;
        wsum += w;
    }
    fragColor = vec4(sum / wsum, 1.0);
}
