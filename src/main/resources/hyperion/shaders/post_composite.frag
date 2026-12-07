#version 330 core

uniform sampler2D u_SceneTex;
uniform sampler2D u_DepthTex;
uniform sampler2D u_CloudTex;
uniform sampler2D u_AoTex;
uniform sampler2D u_BloomTex;
uniform mat4 u_InvProj;
uniform mat4 u_InvView;
uniform vec3 u_LightDir;
uniform float u_SunStrength;
uniform float u_DayFactor;
uniform float u_Rain;
uniform float u_CamY;
uniform int u_Underwater;
uniform int u_HasSky;
uniform vec4 u_FogColor;
uniform vec2 u_EnvTexel;

in vec2 v_Uv;
out vec4 fragColor;

vec3 acesFilmic(vec3 x) {
    float a = 2.51, b = 0.03, c = 2.43, d = 0.59, e = 0.14;
    return clamp((x * (a * x + b)) / (x * (c * x + d) + e), 0.0, 1.0);
}

float sampleAoBilateral(vec2 off, float centerDepth, float tapWeight, inout float wSum) {
    vec2 nuv = clamp(v_Uv + off, vec2(0.001), vec2(0.999));
    float nd = texture(u_DepthTex, nuv).r;
    float w = exp(-abs(nd - centerDepth) * 1800.0) * tapWeight;
    wSum += w;
    return texture(u_AoTex, nuv).r * w;
}

void main() {
    vec4 sceneSample = texture(u_SceneTex, v_Uv);
    vec3 color = sceneSample.rgb;
    float depth = texture(u_DepthTex, v_Uv).r;
    vec4 cloud = texture(u_CloudTex, v_Uv);
    vec3 bloom = texture(u_BloomTex, v_Uv).rgb;

    bool isSolid = depth < 0.9999;
    bool isLod = !isSolid && (sceneSample.a < -0.5);

    vec4 rayClip = vec4(v_Uv * 2.0 - 1.0, 1.0, 1.0);
    vec4 rayView = u_InvProj * rayClip;
    vec3 rayDir = normalize((u_InvView * vec4(normalize(rayView.xyz / rayView.w), 0.0)).xyz);
    float sunDot = max(dot(rayDir, u_LightDir), 0.0);

    if (isSolid) {
        float wSum = 1.0;
        float aoSum = texture(u_AoTex, v_Uv).r;
        aoSum += sampleAoBilateral(vec2( u_EnvTexel.x, 0.0), depth, 1.0, wSum);
        aoSum += sampleAoBilateral(vec2(-u_EnvTexel.x, 0.0), depth, 1.0, wSum);
        aoSum += sampleAoBilateral(vec2(0.0,  u_EnvTexel.y), depth, 1.0, wSum);
        aoSum += sampleAoBilateral(vec2(0.0, -u_EnvTexel.y), depth, 1.0, wSum);
        aoSum += sampleAoBilateral(vec2( u_EnvTexel.x,  u_EnvTexel.y), depth, 0.7, wSum);
        aoSum += sampleAoBilateral(vec2(-u_EnvTexel.x,  u_EnvTexel.y), depth, 0.7, wSum);
        aoSum += sampleAoBilateral(vec2( u_EnvTexel.x, -u_EnvTexel.y), depth, 0.7, wSum);
        aoSum += sampleAoBilateral(vec2(-u_EnvTexel.x, -u_EnvTexel.y), depth, 0.7, wSum);
        float ao = aoSum / wSum;
        color *= mix(1.0, clamp(ao, 0.38, 1.0), 0.55);
    }

    if (isSolid || isLod) {
        if (u_HasSky == 1 && u_Underwater == 0) {
            float dist;
            float worldY;
            if (isSolid) {
                vec4 ndc = vec4(v_Uv * 2.0 - 1.0, depth * 2.0 - 1.0, 1.0);
                vec4 vp = u_InvProj * ndc;
                vec3 relPos = (u_InvView * vec4(vp.xyz / vp.w, 1.0)).xyz;
                dist = length(relPos);
                worldY = u_CamY + relPos.y;
            } else {
                dist = -sceneSample.a;
                worldY = u_CamY + rayDir.y * dist;
            }

            float airHaze = (1.0 - exp(-max(0.0, dist - 14.0) * 0.0032)) * (0.28 + u_Rain * 0.45);
            float valleyMist = (1.0 - exp(-max(0.0, dist - 10.0) * 0.0055))
                             * smoothstep(82.0, 56.0, worldY) * (0.18 + u_Rain * 0.25);
            float hazeAmt = clamp(airHaze + valleyMist, 0.0, 0.72);

            vec3 sunGlow = mix(vec3(0.45, 0.60, 0.90), vec3(1.25, 0.96, 0.68), u_DayFactor)
                         * pow(sunDot, 5.0) * u_SunStrength * 0.55;
            vec3 hazeCol = mix(u_FogColor.rgb, vec3(0.72, 0.84, 0.98), 0.22 * u_DayFactor) + sunGlow;
            color = mix(color, hazeCol, hazeAmt);
        }
    } else if (u_HasSky == 1 && u_Underwater == 0) {
        float halo = pow(sunDot, 12.0) * 0.28 + pow(sunDot, 96.0) * 0.65;
        vec3 haloCol = mix(vec3(0.55, 0.68, 1.0), vec3(1.35, 1.08, 0.74), u_DayFactor);
        color += haloCol * (halo * u_SunStrength * (1.0 - u_Rain * 0.7));
    }

    if (u_HasSky == 1 && u_Underwater == 0) {
        color = color * cloud.a + cloud.rgb;
    }

    color += bloom * 0.42;
    color = acesFilmic(color * 1.06);
    fragColor = vec4(color, 1.0);
}