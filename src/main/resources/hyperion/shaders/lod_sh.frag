#version 330 core

uniform sampler2D u_Lightmap;
uniform vec4 u_FogColor;
uniform float u_FogStart;
uniform float u_FogEnd;
uniform float u_FadeNearStart;
uniform float u_FadeNearEnd;
uniform vec3 u_LightDir;
uniform float u_SunStrength;
uniform float u_DayFactor;
uniform int u_EncodeDist;

in vec4 v_Color;
in float v_Dist;
in vec3 v_RelPos;

out vec4 fragColor;

void main() {
    if (v_Dist < u_FadeNearStart) {
        discard;
    }
    if (u_EncodeDist == 1 && v_Dist < u_FadeNearEnd) {
        discard;
    }
    if (u_EncodeDist == 2 && v_Dist >= u_FadeNearEnd) {
        discard;
    }

    vec3 d1 = dFdx(v_RelPos);
    vec3 d2 = dFdy(v_RelPos);
    vec3 cr = cross(d1, d2);
    float crLenSq = dot(cr, cr);
    vec3 N = crLenSq > 1e-8 ? cr * inversesqrt(crLenSq) : vec3(0.0, 1.0, 0.0);

    float faceSun = smoothstep(0.05, 0.26, dot(N, u_LightDir));
    vec3 shadowCol = vec3(0.45, 0.56, 0.82);
    vec3 sunCol = vec3(1.42, 1.30, 1.08);
    vec3 sunTint = mix(shadowCol, sunCol, faceSun * u_SunStrength);
    vec3 nightCol = mix(vec3(0.55, 0.64, 0.86), vec3(0.90, 0.96, 1.15), faceSun * u_SunStrength);
    vec3 dirTint = mix(nightCol, sunTint, u_DayFactor);

    vec3 skyTint = texture(u_Lightmap, vec2(0.03125, 0.96875)).rgb;
    vec3 lit = v_Color.rgb * skyTint * dirTint;

    float nearAlpha = clamp((v_Dist - u_FadeNearStart) / max(1.0, u_FadeNearEnd - u_FadeNearStart), 0.0, 1.0);
    float fogRange = max(1.0, u_FogEnd - u_FogStart);
    float fogFactor = clamp((u_FogEnd - v_Dist) / fogRange, 0.0, 1.0);

    vec3 rgb = mix(u_FogColor.rgb, lit, fogFactor);
    float outAlpha = u_EncodeDist == 1 ? -length(v_RelPos) : (v_Color.a * nearAlpha);
    fragColor = vec4(rgb, outAlpha);
}