#version 330 core

uniform sampler2D u_BlockAtlas;

in vec2 v_TexCoord;

void main() {
    if (texture(u_BlockAtlas, v_TexCoord).a < 0.1) {
        discard;
    }
}