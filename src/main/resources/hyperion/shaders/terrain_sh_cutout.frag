#version 330 core

uniform float u_AlphaCutoff;
uniform int u_FallbackTrans; // 1 = fallback no passe translucido (alpha real para o blend)
uniform int u_FbSplit;              // 1 = G-buffer translucido desta frame disponivel (camada frontal)
uniform sampler2D u_FbTransDepth;   // profundidade do translucido mais proximo (PostWater)
uniform sampler2D u_FbTransData;    // w = tipo do translucido (0 = nenhum, 4 = agua do LOD)

#include "ph_common.glsl"
#include "ph_lighting.glsl"
#include "ph_shadows.glsl"
#include "ph_terrain.glsl"
#include "lod_mask.glsl"

layout(location = 1) out vec4 fragCov; // cobertura (blend -> a^2) do fallback translucido, lida no composite
layout(location = 2) out vec4 fragFront;   // frente da agua/gelo: rgb pre-multiplicado pelo blend
layout(location = 3) out vec4 fragFrontTd; // blend: r = transmitancia (limpo em 1), g = distancia ponderada

void main() {
    if (ign(gl_FragCoord.xy + u_FrameOffset) > real_terrain_fade(v_RelPos)) discard; // borda -> LOD (TAA resolve)
    vec4 tex = texture(u_BlockAtlas, v_TexCoord);
    if (tex.a < u_AlphaCutoff) {
        discard;
    }
    fragColor = ph_output(ph_shade_terrain(tex), u_FallbackTrans == 1 ? tex.a * v_Color.a : PH_LINEAR_FLAG);
    bool fb = u_FallbackTrans == 1 && u_PhLinear == 1;
    bool front = false;
    if (fb && u_FbSplit == 1) {
        ivec2 p = ivec2(gl_FragCoord.xy);
        float tw = abs(texelFetch(u_FbTransData, p, 0).w);
        front = tw >= 0.5 && (tw >= 4.0 || gl_FragCoord.z < texelFetch(u_FbTransDepth, p, 0).r);
    }
    float a = fragColor.a;
    fragCov = vec4(fb && !front ? a : 0.0);
    fragFront = front ? vec4(fragColor.rgb, a) : vec4(0.0);
    fragFrontTd = vec4(0.0, length(v_RelPos), 0.0, front ? a : 0.0);
    if (front) fragColor.a = 0.0; // a cena fica intacta: o post_water compoe esta camada por cima
}
