#version 330 core

uniform sampler2D u_Lightmap;
uniform vec4 u_FogColor;
uniform float u_FogStart;
uniform float u_FogEnd;
uniform float u_FadeNearStart;
uniform float u_FadeNearEnd;

in vec4 v_Color;
in float v_Dist;

out vec4 fragColor;

void main() {
    if (v_Dist < u_FadeNearStart) {
        discard;
    }

    float nearAlpha = clamp((v_Dist - u_FadeNearStart) / max(1.0, u_FadeNearEnd - u_FadeNearStart), 0.0, 1.0);
    float fogRange = max(1.0, u_FogEnd - u_FogStart);
    float fogFactor = clamp((u_FogEnd - v_Dist) / fogRange, 0.0, 1.0);

    vec3 skyTint = texture(u_Lightmap, vec2(0.03125, 0.96875)).rgb;
    vec3 litColor = v_Color.rgb * skyTint * 0.90;
    vec3 rgb = mix(u_FogColor.rgb, litColor, fogFactor);
    fragColor = vec4(rgb, v_Color.a * nearAlpha);
}