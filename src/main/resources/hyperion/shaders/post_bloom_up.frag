#version 330 core

// Upsample do bloom (c14_c18): amostra bilinear do nivel menor; a mistura dst*(1-w) + src*w e feita por blending.
uniform sampler2D u_Src;

in vec2 v_Uv;
out vec4 fragColor;

void main() {
    fragColor = vec4(texture(u_Src, v_Uv).rgb, 1.0);
}
