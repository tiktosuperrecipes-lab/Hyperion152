#version 330 core

#include "ph_common.glsl"
#include "ph_lighting.glsl"
#include "ph_shadows.glsl"
#include "ph_terrain.glsl"
#include "lod_mask.glsl"

void main() {
    if (ign(gl_FragCoord.xy + u_FrameOffset) > real_terrain_fade(v_RelPos)) discard; // borda -> LOD (TAA resolve)
    vec4 tex = texture(u_BlockAtlas, v_TexCoord);
    fragColor = ph_output(ph_shade_terrain(tex), PH_LINEAR_FLAG);
}
