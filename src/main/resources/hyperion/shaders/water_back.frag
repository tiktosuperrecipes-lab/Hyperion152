#version 330 core

// Segunda camada da agua (depth peeling): so profundidade, descartando a superficie da frente (e duplicatas
// coplanares) para obter a face de saida e assim a espessura real do volume (colunas, cachoeiras).
uniform sampler2D u_FrontDepth;

flat in int v_Mat;

void main() {
    if (v_Mat != 255) discard;
    float front = texelFetch(u_FrontDepth, ivec2(gl_FragCoord.xy), 0).r;
    if (gl_FragCoord.z <= front + 4e-7) discard;
}
