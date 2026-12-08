#version 330 core

uniform float u_AlphaCutoff;
uniform int u_FallbackTrans; // 1 = fallback no passe translucido (alpha real para o blend)

#include "ph_common.glsl"
#include "ph_lighting.glsl"
#include "ph_shadows.glsl"
#include "ph_terrain.glsl"
#include "lod_mask.glsl"

void main() {
    if (ign(gl_FragCoord.xy + u_FrameOffset) > real_terrain_fade(v_RelPos)) discard; // borda -> LOD (TAA resolve)
    vec4 tex = texture(u_BlockAtlas, v_TexCoord);
    if (tex.a < u_AlphaCutoff) {
        discard;
    }
    fragColor = ph_output(ph_shade_terrain(tex), u_FallbackTrans == 1 ? tex.a * v_Color.a : PH_LINEAR_FLAG);
}
