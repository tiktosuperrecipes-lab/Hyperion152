#version 330 core

#include "ph_common.glsl"
#include "ph_lighting.glsl"
#include "ph_shadows.glsl"
#include "ph_terrain.glsl"
#include "lod_mask.glsl"
#include "grass_side.glsl"

void main() {
    if (ign(gl_FragCoord.xy + u_FrameOffset) > real_terrain_fade(v_RelPos)) discard; // borda -> LOD (TAA resolve)
    vec4 tex = texture(u_BlockAtlas, v_TexCoord);
    bool grassSide = v_Mat == MAT_GRASS_SIDE;
    vec3 rgb = grassSide ? grass_side_color(tex.rgb) : tex.rgb * v_Color.rgb;
    fragColor = ph_output(ph_shade_terrain_color(rgb, grassSide ? 0 : v_Mat), PH_LINEAR_FLAG);
}
