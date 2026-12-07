#version 330 core

uniform sampler2D u_BlockAtlas;
uniform sampler2D u_Lightmap;
uniform sampler2DShadow u_ShadowMap;
uniform mat4 u_ShadowMatrix;
uniform vec3 u_LightDir;
uniform float u_SunStrength;
uniform float u_DayFactor;
uniform int u_ShadowValid;
uniform float u_ShadowDist;
uniform float u_ShadowRes;
uniform vec4 u_FogColor;
uniform float u_FogStart;
uniform float u_FogEnd;

in vec2 v_TexCoord;
in vec4 v_Color;
in vec2 v_LightCoord;
in vec3 v_RelPos;
in vec3 v_WorldPos;
in float v_FogDist;

out vec4 fragColor;

void main() {
    vec4 tex = texture(u_BlockAtlas, v_TexCoord);
    vec3 mcLight = texture(u_Lightmap, v_LightCoord).rgb;

    vec3 d1 = dFdx(v_RelPos);
    vec3 d2 = dFdy(v_RelPos);
    vec3 cr = cross(d1, d2);
    float crLenSq = dot(cr, cr);
    vec3 N = crLenSq > 1e-8 ? cr * inversesqrt(crLenSq) : vec3(0.0, 1.0, 0.0);

    float dist = length(v_RelPos);
    float distFade = 1.0 - smoothstep(u_ShadowDist * 0.75, max(8.0, u_ShadowDist - 2.0), dist);
    float skyMask = smoothstep(0.08, 0.35, v_LightCoord.y);
    float NdotL = dot(N, u_LightDir);
    float faceSun = smoothstep(0.05, 0.26, NdotL);

    float shadow = 1.0;
    if (u_ShadowValid == 1 && distFade > 0.001 && skyMask > 0.001 && faceSun > 0.001) {
        vec3 biased = v_RelPos + N * 0.018;
        vec4 sc = u_ShadowMatrix * vec4(biased, 1.0);
        vec3 proj = (sc.xyz / sc.w) * 0.5 + 0.5;
        if (proj.x > 0.005 && proj.x < 0.995 && proj.y > 0.005 && proj.y < 0.995 && proj.z > 0.0 && proj.z < 1.0) {
            float res = max(256.0, u_ShadowRes);
            float tx = 0.90 / res;
            float resScale = 1024.0 / res;
            float biasZ = proj.z - (0.00018 + 0.00032 * (1.0 - clamp(NdotL, 0.0, 1.0))) * mix(1.0, resScale, 0.65);
            float s = 0.0;
            s += texture(u_ShadowMap, vec3(proj.xy + vec2(-0.65, -0.40) * tx, biasZ));
            s += texture(u_ShadowMap, vec3(proj.xy + vec2( 0.65, -0.40) * tx, biasZ));
            s += texture(u_ShadowMap, vec3(proj.xy + vec2(-0.40,  0.65) * tx, biasZ));
            s += texture(u_ShadowMap, vec3(proj.xy + vec2( 0.40,  0.65) * tx, biasZ));
            shadow = mix(1.0, s * 0.25, distFade);
        }
    }

    float directLit = shadow * faceSun * u_SunStrength;
    vec3 shadowCol = vec3(0.45, 0.56, 0.82);
    vec3 sunCol = vec3(1.42, 1.30, 1.08);
    vec3 sunTint = mix(shadowCol, sunCol, directLit);
    vec3 nightCol = mix(vec3(0.55, 0.64, 0.86), vec3(0.90, 0.96, 1.15), directLit);
    vec3 outdoorTint = mix(nightCol, sunTint, u_DayFactor);

    vec3 ambientTint = mix(vec3(1.0), outdoorTint, skyMask);
    float torchGlow = smoothstep(0.16, 0.90, v_LightCoord.x) * (1.0 - directLit * skyMask * 0.65);
    float torchHdr = 1.0 + smoothstep(0.76, 0.96, v_LightCoord.x) * 0.32;
    vec3 finalTint = mix(ambientTint, vec3(1.16, 1.02, 0.86) * torchHdr, torchGlow);

    vec3 lit = tex.rgb * v_Color.rgb * mcLight * finalTint;

    float fogRange = max(0.0001, u_FogEnd - u_FogStart);
    float fogFactor = clamp((u_FogEnd - v_FogDist) / fogRange, 0.0, 1.0);
    fragColor = vec4(mix(u_FogColor.rgb, lit, fogFactor), tex.a * v_Color.a);
}