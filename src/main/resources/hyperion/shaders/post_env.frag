#version 330 core

uniform sampler2D u_DepthTex;
uniform sampler2D u_SceneTex;
uniform mat4 u_InvProj;
uniform mat4 u_InvView;
uniform vec3 u_CamPos;
uniform vec3 u_LightDir;
uniform float u_SunStrength;
uniform float u_DayFactor;
uniform float u_Rain;
uniform float u_Time;
uniform int u_EnableClouds;
uniform vec4 u_FogColor;
uniform vec2 u_TexelSize;

in vec2 v_Uv;

layout(location = 0) out vec4 o_Cloud;
layout(location = 1) out vec4 o_Ao;

float ign(vec2 p) {
    return fract(52.9829189 * fract(dot(p, vec2(0.06711056, 0.00583715))));
}

float hash13(vec3 p3) {
    p3 = fract(p3 * 0.1031);
    p3 += dot(p3, p3.zyx + 31.32);
    return fract((p3.x + p3.y) * p3.z);
}

float noise3(vec3 x) {
    vec3 i = floor(x);
    vec3 f = fract(x);
    f = f * f * (3.0 - 2.0 * f);
    float n000 = hash13(i + vec3(0, 0, 0));
    float n100 = hash13(i + vec3(1, 0, 0));
    float n010 = hash13(i + vec3(0, 1, 0));
    float n110 = hash13(i + vec3(1, 1, 0));
    float n001 = hash13(i + vec3(0, 0, 1));
    float n101 = hash13(i + vec3(1, 0, 1));
    float n011 = hash13(i + vec3(0, 1, 1));
    float n111 = hash13(i + vec3(1, 1, 1));
    float nx00 = mix(n000, n100, f.x);
    float nx10 = mix(n010, n110, f.x);
    float nx01 = mix(n001, n101, f.x);
    float nx11 = mix(n011, n111, f.x);
    return mix(mix(nx00, nx10, f.y), mix(nx01, nx11, f.y), f.z);
}

float cloudDensity(vec3 p) {
    float h = clamp((p.y - 132.0) / 26.0, 0.0, 1.0);
    float profile = smoothstep(0.0, 0.22, h) * (1.0 - smoothstep(0.55, 1.0, h));
    if (profile <= 0.001) return 0.0;

    vec3 q = p * 0.015 + vec3(u_Time * 0.018, 0.0, u_Time * 0.008);
    float n = noise3(q) * 0.58 + noise3(q * 2.13 + 7.1) * 0.28 + noise3(q * 4.41 - 3.7) * 0.14;
    float cov = mix(0.51, 0.36, u_Rain);
    float d = smoothstep(cov, cov + 0.26, n) * profile;
    return d * (1.0 + u_Rain * 0.5);
}

vec3 getViewPos(vec2 uv, float d) {
    vec4 ndc = vec4(uv * 2.0 - 1.0, d * 2.0 - 1.0, 1.0);
    vec4 vp = u_InvProj * ndc;
    return vp.xyz / vp.w;
}

float computeSsao(vec2 uv, vec3 viewPos) {
    float viewDist = length(viewPos);
    float distFade = 1.0 - smoothstep(28.0, 52.0, viewDist);
    if (distFade <= 0.01) return 1.0;

    vec3 pxL = getViewPos(uv - vec2(u_TexelSize.x, 0.0), texture(u_DepthTex, uv - vec2(u_TexelSize.x, 0.0)).r);
    vec3 pxR = getViewPos(uv + vec2(u_TexelSize.x, 0.0), texture(u_DepthTex, uv + vec2(u_TexelSize.x, 0.0)).r);
    vec3 pxD = getViewPos(uv - vec2(0.0, u_TexelSize.y), texture(u_DepthTex, uv - vec2(0.0, u_TexelSize.y)).r);
    vec3 pxU = getViewPos(uv + vec2(0.0, u_TexelSize.y), texture(u_DepthTex, uv + vec2(0.0, u_TexelSize.y)).r);

    vec3 dx = abs(pxR.z - viewPos.z) < abs(viewPos.z - pxL.z) ? (pxR - viewPos) : (viewPos - pxL);
    vec3 dy = abs(pxU.z - viewPos.z) < abs(viewPos.z - pxD.z) ? (pxU - viewPos) : (viewPos - pxD);
    vec3 cr = cross(dx, dy);
    float cl = dot(cr, cr);
    vec3 Nv = cl > 1e-8 ? cr * inversesqrt(cl) : vec3(0.0, 0.0, 1.0);

    float angle = ign(gl_FragCoord.xy) * 6.2831853;
    float radius = 0.72;
    float occ = 0.0;
    float bias = 0.22 + 0.004 * viewDist;

    for (int i = 0; i < 12; i++) {
        float fi = float(i);
        float a = angle + fi * 2.3999632;
        float r = sqrt((fi + 0.5) / 12.0);
        vec2 off = vec2(cos(a), sin(a)) * (r * radius / max(1.4, -viewPos.z));
        vec2 suv = uv + off;
        if (suv.x <= 0.002 || suv.x >= 0.998 || suv.y <= 0.002 || suv.y >= 0.998) continue;

        float sd = texture(u_DepthTex, suv).r;
        if (sd >= 0.9999) continue;
        vec3 sp = getViewPos(suv, sd);
        vec3 diff = sp - viewPos;
        float distS = length(diff);
        if (distS > 0.03 && distS < radius) {
            float nd = dot(Nv, diff / distS);
            float horizon = clamp((nd - bias) / max(0.05, 1.0 - bias), 0.0, 1.0);
            float falloff = 1.0 - smoothstep(radius * 0.25, radius, distS);
            occ += horizon * falloff;
        }
    }
    float ao = 1.0 - clamp((occ / 12.0) * 1.15, 0.0, 0.62) * distFade;
    return clamp(ao, 0.38, 1.0);
}

void main() {
    float depth = texture(u_DepthTex, v_Uv).r;
    vec3 viewPos = getViewPos(v_Uv, depth);
    float sceneAlpha = texture(u_SceneTex, v_Uv).a;
    float sceneDist = depth < 0.9999 ? length(viewPos) : (sceneAlpha < -0.5 ? -sceneAlpha : 10000.0);

    float ao = depth < 0.9999 ? computeSsao(v_Uv, viewPos) : 1.0;
    o_Ao = vec4(ao, ao, ao, 1.0);

    vec4 cloudOut = vec4(0.0, 0.0, 0.0, 1.0);
    if (u_EnableClouds == 1) {
        vec4 rayClip = vec4(v_Uv * 2.0 - 1.0, 1.0, 1.0);
        vec4 rayView = u_InvProj * rayClip;
        vec3 rayDir = normalize((u_InvView * vec4(normalize(rayView.xyz / rayView.w), 0.0)).xyz);

        if (abs(rayDir.y) > 0.012) {
            float t0 = (132.0 - u_CamPos.y) / rayDir.y;
            float t1 = (158.0 - u_CamPos.y) / rayDir.y;
            float tMin = max(0.0, min(t0, t1));
            float tMax = min(min(max(t0, t1), sceneDist), 1050.0);

            if (tMax > tMin) {
                const int STEPS = 12;
                float stepLen = (tMax - tMin) / float(STEPS);
                float jitter = ign(gl_FragCoord.xy + fract(u_Time) * 17.0);
                float sunDot = max(dot(rayDir, u_LightDir), 0.0);
                float hg = pow(sunDot, 5.0) * 0.65 + pow(sunDot, 16.0) * 0.55;

                vec3 sunCol = mix(vec3(0.05, 0.07, 0.13), vec3(1.55, 1.38, 1.15), u_DayFactor) * u_SunStrength;
                vec3 ambCol = mix(vec3(0.016, 0.022, 0.042), vec3(0.76, 0.82, 0.94), u_DayFactor);
                ambCol = mix(ambCol, u_FogColor.rgb * 0.85, u_Rain * 0.65);

                vec3 accum = vec3(0.0);
                float trans = 1.0;
                for (int i = 0; i < STEPS; i++) {
                    float t = tMin + (float(i) + jitter) * stepLen;
                    vec3 p = u_CamPos + rayDir * t;
                    float dens = cloudDensity(p);
                    if (dens > 0.002) {
                        float lightDens = cloudDensity(p + u_LightDir * 8.0);
                        float lightTrans = exp(-lightDens * 2.4);
                        vec3 cCol = ambCol + sunCol * (lightTrans * 0.95 + hg * 0.75);
                        float alphaStep = 1.0 - exp(-dens * stepLen * 0.055);
                        accum += trans * cCol * alphaStep;
                        trans *= (1.0 - alphaStep);
                        if (trans < 0.03) break;
                    }
                }
                float horizonFade = smoothstep(0.015, 0.10, abs(rayDir.y));
                float distFade = 1.0 - smoothstep(550.0, 1050.0, tMin);
                float fade = horizonFade * distFade;
                cloudOut = vec4(accum * fade, mix(1.0, trans, fade));
            }
        }
    }
    o_Cloud = cloudOut;
}