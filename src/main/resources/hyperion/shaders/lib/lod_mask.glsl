// Campo da borda do terreno real (RealChunkMask): 64x64 chunks centrados no chunk da camera, filtro linear entre
// os centros. Valor = distancia em blocos ate a borda (> 0 dentro do terreno real, < 0 fora).
uniform sampler2D u_RealMask;
uniform int u_RealMaskOn;
uniform vec2 u_RealMaskShift; // camera - origem do chunk central (xz)

const float REAL_FADE_LENGTH = 16.0; // terreno real some com dither de 16 blocos ate a borda
const float LOD_OVERDRAW = 28.0;     // LOD desenhado por baixo ate aqui dentro do terreno real

float real_edge_dist(vec3 relPos) {
    vec2 c = (relPos.xz + u_RealMaskShift) / 16.0 + 32.0;
    return texture(u_RealMask, c / 64.0).r * 127.5 - 64.0;
}

bool lod_in_real_chunk(vec3 relPos) {
    return u_RealMaskOn != 0 && real_edge_dist(relPos) > LOD_OVERDRAW;
}

// Terreno real: fracao que fica (comparar com o dither temporal).
float real_terrain_fade(vec3 relPos) {
    return u_RealMaskOn != 0 ? smoothstep(0.0, REAL_FADE_LENGTH, real_edge_dist(relPos)) : 1.0;
}
