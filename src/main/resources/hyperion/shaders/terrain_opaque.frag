#version 330 core

uniform sampler2D u_BlockAtlas;
uniform sampler2D u_Lightmap;
uniform vec4 u_FogColor;
uniform float u_FogStart;
uniform float u_FogEnd;

in vec2 v_TexCoord;
in vec4 v_Color;
in vec2 v_LightCoord;
in vec3 v_RelPos;
in float v_FogDist;

#include "dyn_light.glsl"
flat in int v_Mat;

#include "grass_side.glsl"

out vec4 fragColor;

void main() {
    vec3 dynN = dyn_geo_normal(v_RelPos);
    vec4 tex = texture(u_BlockAtlas, v_TexCoord);
    vec3 light = texture(u_Lightmap, vec2(dyn_lightmap_x(v_LightCoord.x, v_RelPos, dynN), v_LightCoord.y)).rgb;
    bool grassSide = v_Mat == MAT_GRASS_SIDE;
    vec3 baseRgb = (grassSide ? grass_side_color(tex.rgb) : tex.rgb * v_Color.rgb) * light;

    float fogRange = max(0.0001, u_FogEnd - u_FogStart);
    float fogFactor = clamp((u_FogEnd - v_FogDist) / fogRange, 0.0, 1.0);
    fragColor = vec4(mix(u_FogColor.rgb, baseRgb, fogFactor), grassSide ? tex.a : tex.a * v_Color.a);
}