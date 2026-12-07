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
uniform float u_Time;
uniform vec4 u_FogColor;
uniform float u_FogStart;
uniform float u_FogEnd;

in vec2 v_TexCoord;
in vec4 v_Color;
in vec2 v_LightCoord;
in vec3 v_RelPos;
in vec3 v_WorldPos;
in float v_FogDist;
in float v_IsWater;

out vec4 fragColor;

vec2 waveGrad(vec2 p, float t) {
    vec2 g = vec2(0.0);
    vec2 d0 = vec2(0.84, 0.54);
    float ph0 = dot(p, d0) * 1.9 + t * 1.7;
    g += d0 * (cos(ph0) * 0.030);

    vec2 wp = p + vec2(sin(ph0), cos(ph0)) * 0.22;
    vec2 d1 = vec2(-0.47, 0.88);
    float ph1 = dot(wp, d1) * 3.1 - t * 2.2;
    g += d1 * (cos(ph1) * 0.025);

    vec2 d2 = vec2(0.93, -0.37);
    float ph2 = dot(wp, d2) * 4.7 + t * 2.8;
    g += d2 * (cos(ph2) * 0.020);

    vec2 d3 = vec2(-0.26, -0.96);
    float ph3 = dot(p, d3) * 7.3 - t * 3.4;
    g += d3 * (cos(ph3) * 0.014);

    vec2 d4 = vec2(0.62, -0.78);
    float ph4 = dot(p, d4) * 11.1 + t * 4.1;
    g += d4 * (cos(ph4) * 0.009);
    return g;
}

void main() {
    vec4 tex = texture(u_BlockAtlas, v_TexCoord);
    vec3 mcLight = texture(u_Lightmap, v_LightCoord).rgb;

    vec3 d1 = dFdx(v_RelPos);
    vec3 d2 = dFdy(v_RelPos);
    vec3 cr = cross(d1, d2);
    float crLenSq = dot(cr, cr);
    vec3 N = crLenSq > 1e-8 ? cr * inversesqrt(crLenSq) : vec3(0.0, 1.0, 0.0);

    float isWater = step(0.5, v_IsWater);
    float horizWeight = mix(0.22, 1.0, smoothstep(0.15, 0.75, abs(N.y)));
    vec2 wg = waveGrad(v_WorldPos.xz, u_Time) * (isWater * horizWeight);
    vec3 rippleN = normalize(N + vec3(wg.x, 0.0, wg.y));

    float dist = length(v_RelPos);
    float distFade = 1.0 - smoothstep(u_ShadowDist * 0.75, max(8.0, u_ShadowDist - 2.0), dist);
    float skyMask = smoothstep(0.08, 0.35, v_LightCoord.y);

    float shadow = 1.0;
    if (u_ShadowValid == 1 && distFade > 0.001 && skyMask > 0.001) {
        vec4 sc = u_ShadowMatrix * vec4(v_RelPos + N * 0.022, 1.0);
        vec3 proj = (sc.xyz / sc.w) * 0.5 + 0.5;
        if (proj.x > 0.005 && proj.x < 0.995 && proj.y > 0.005 && proj.y < 0.995 && proj.z > 0.0 && proj.z < 1.0) {
            float res = max(256.0, u_ShadowRes);
            float tx = 0.90 / res;
            float resScale = 1024.0 / res;
            float biasZ = proj.z - 0.00035 * mix(1.0, resScale, 0.65);
            float s = 0.0;
            s += texture(u_ShadowMap, vec3(proj.xy + vec2(-0.65, -0.40) * tx, biasZ));
            s += texture(u_ShadowMap, vec3(proj.xy + vec2( 0.65, -0.40) * tx, biasZ));
            s += texture(u_ShadowMap, vec3(proj.xy + vec2(-0.40,  0.65) * tx, biasZ));
            s += texture(u_ShadowMap, vec3(proj.xy + vec2( 0.40,  0.65) * tx, biasZ));
            shadow = mix(1.0, s * 0.25, distFade);
        }
    }

    vec3 V = normalize(-v_RelPos);
    float rawNdotV = max(dot(rippleN, V), 0.0);
    float geoNdotV = max(dot(N, V), 0.0);
    float NdotV = mix(geoNdotV, rawNdotV, 0.65);
    float fresnel = isWater > 0.5
                  ? clamp(0.03 + 0.68 * pow(1.0 - NdotV, 4.0), 0.0, 0.72)
                  : clamp(0.04 + 0.35 * pow(1.0 - NdotV, 4.0), 0.0, 0.40);

    vec3 R = reflect(-V, rippleN);
    float skyH = clamp(R.y, 0.0, 1.0);
    vec3 dayHorizon = mix(u_FogColor.rgb, vec3(0.68, 0.84, 0.98), 0.45);
    vec3 dayZenith = vec3(0.24, 0.52, 0.90);
    vec3 nightHorizon = mix(u_FogColor.rgb, vec3(0.08, 0.14, 0.28), 0.5);
    vec3 nightZenith = vec3(0.03, 0.06, 0.16);
    vec3 skyReflect = mix(mix(nightHorizon, nightZenith, skyH), mix(dayHorizon, dayZenith, skyH), u_DayFactor);

    float sunRef = max(dot(R, u_LightDir), 0.0);
    float spec = (pow(sunRef, 140.0) * 3.2 + pow(sunRef, 24.0) * 0.45) * shadow * skyMask * u_SunStrength * mix(0.18, 1.0, isWater);

    float directLit = shadow * smoothstep(0.04, 0.26, dot(rippleN, u_LightDir)) * u_SunStrength;
    vec3 sunTint = mix(vec3(0.45, 0.56, 0.82), vec3(1.36, 1.26, 1.08), directLit);
    vec3 outdoorTint = mix(vec3(0.55, 0.64, 0.86), sunTint, u_DayFactor);
    vec3 ambientTint = mix(vec3(1.0), outdoorTint, skyMask);
    float torchGlow = smoothstep(0.16, 0.90, v_LightCoord.x) * (1.0 - directLit * skyMask * 0.65);
    vec3 finalTint = mix(ambientTint, vec3(1.14, 1.02, 0.86), torchGlow);

    vec3 texBase = tex.rgb * v_Color.rgb;
    vec3 baseCol = mix(texBase, mix(texBase, vec3(0.03, 0.19, 0.30), 0.42), isWater) * mcLight * finalTint;
    vec3 waterRgb = mix(baseCol, skyReflect, fresnel * mix(0.25, 0.78, isWater) * skyMask)
                  + vec3(1.0, 0.93, 0.78) * spec;

    float outAlpha = clamp(tex.a * v_Color.a + fresnel * 0.16 * isWater * skyMask, 0.0, 0.86);
    float fogRange = max(0.0001, u_FogEnd - u_FogStart);
    float fogFactor = clamp((u_FogEnd - v_FogDist) / fogRange, 0.0, 1.0);
    fragColor = vec4(mix(u_FogColor.rgb, waterRgb, fogFactor), outAlpha);
}