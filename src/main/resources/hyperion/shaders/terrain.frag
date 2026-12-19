#version 330 core

uniform sampler2D u_BlockAtlas;
uniform sampler2D u_Lightmap;
uniform vec4 u_FogColor;
uniform float u_FogStart;
uniform float u_FogEnd;
uniform float u_AlphaCutoff;

in vec2 v_TexCoord;
in vec4 v_Color;
in vec2 v_LightCoord;
in vec3 v_RelPos;
in float v_FogDist;

#include "dyn_light.glsl"

out vec4 fragColor;

void main() {
    vec3 dynN = dyn_geo_normal(v_RelPos);
    vec4 tex = texture(u_BlockAtlas, v_TexCoord);
    if (tex.a < u_AlphaCutoff) {
        discard;
    }

    vec3 light = texture(u_Lightmap, vec2(dyn_lightmap_x(v_LightCoord.x, v_RelPos, dynN), v_LightCoord.y)).rgb;
    vec4 base = vec4(tex.rgb * v_Color.rgb * light, tex.a * v_Color.a);

    float fogRange = max(0.0001, u_FogEnd - u_FogStart);
    float fogFactor = clamp((u_FogEnd - v_FogDist) / fogRange, 0.0, 1.0);
    fragColor = vec4(mix(u_FogColor.rgb, base.rgb, fogFactor), base.a);
}