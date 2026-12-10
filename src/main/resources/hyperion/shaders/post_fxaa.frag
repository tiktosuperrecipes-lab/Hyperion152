#version 330 core

// FXAA 3.11 (Timothy Lottes), qualidade media, como o c21_fxaa do Photon. Entrada: rgb + luma no alpha.
uniform sampler2D u_Ldr;

in vec2 v_Uv;
out vec4 fragColor;

#ifndef FXAA_ENABLED
#define FXAA_ENABLED 1
#endif
const float EDGE_THRESHOLD = 0.125;
const float EDGE_THRESHOLD_MIN = 0.0312;
const float SUBPIXEL_QUALITY = 0.75;
const int STEPS = 10;
const float QUALITY[10] = float[10](1.0, 1.5, 2.0, 2.0, 2.0, 2.0, 4.0, 8.0, 8.0, 8.0);

float luma(vec2 uv) { return texture(u_Ldr, uv).a; }

void main() {
    vec2 px = 1.0 / vec2(textureSize(u_Ldr, 0));
    vec4 center = texture(u_Ldr, v_Uv);
    float lM = center.a;
    float lN = textureOffset(u_Ldr, v_Uv, ivec2(0, 1)).a;
    float lS = textureOffset(u_Ldr, v_Uv, ivec2(0, -1)).a;
    float lE = textureOffset(u_Ldr, v_Uv, ivec2(1, 0)).a;
    float lW = textureOffset(u_Ldr, v_Uv, ivec2(-1, 0)).a;
    float rMax = max(lM, max(max(lN, lS), max(lE, lW)));
    float rMin = min(lM, min(min(lN, lS), min(lE, lW)));
    float range = rMax - rMin;
#if FXAA_ENABLED == 0
    fragColor = vec4(center.rgb, 1.0);
    return;
#endif
    if (range < max(EDGE_THRESHOLD_MIN, rMax * EDGE_THRESHOLD)) {
        fragColor = vec4(center.rgb, 1.0);
        return;
    }

    float lNW = textureOffset(u_Ldr, v_Uv, ivec2(-1, 1)).a;
    float lNE = textureOffset(u_Ldr, v_Uv, ivec2(1, 1)).a;
    float lSW = textureOffset(u_Ldr, v_Uv, ivec2(-1, -1)).a;
    float lSE = textureOffset(u_Ldr, v_Uv, ivec2(1, -1)).a;
    float edgeH = abs(lNW + lSW - 2.0 * lW) + 2.0 * abs(lN + lS - 2.0 * lM) + abs(lNE + lSE - 2.0 * lE);
    float edgeV = abs(lSW + lSE - 2.0 * lS) + 2.0 * abs(lW + lE - 2.0 * lM) + abs(lNW + lNE - 2.0 * lN);
    bool horz = edgeH >= edgeV;

    float l1 = horz ? lS : lW;
    float l2 = horz ? lN : lE;
    float g1 = l1 - lM;
    float g2 = l2 - lM;
    bool steep1 = abs(g1) >= abs(g2);
    float gScaled = 0.25 * max(abs(g1), abs(g2));
    float stepLen = horz ? px.y : px.x;
    float lLocal;
    if (steep1) {
        stepLen = -stepLen;
        lLocal = 0.5 * (l1 + lM);
    } else {
        lLocal = 0.5 * (l2 + lM);
    }

    vec2 cuv = v_Uv + (horz ? vec2(0.0, 0.5 * stepLen) : vec2(0.5 * stepLen, 0.0));
    vec2 off = horz ? vec2(px.x, 0.0) : vec2(0.0, px.y);
    vec2 uv1 = cuv - off * QUALITY[0];
    vec2 uv2 = cuv + off * QUALITY[0];
    float e1 = luma(uv1) - lLocal;
    float e2 = luma(uv2) - lLocal;
    bool r1 = abs(e1) >= gScaled;
    bool r2 = abs(e2) >= gScaled;
    for (int i = 1; i < STEPS && !(r1 && r2); ++i) {
        if (!r1) { uv1 -= off * QUALITY[i]; e1 = luma(uv1) - lLocal; r1 = abs(e1) >= gScaled; }
        if (!r2) { uv2 += off * QUALITY[i]; e2 = luma(uv2) - lLocal; r2 = abs(e2) >= gScaled; }
    }

    float d1 = horz ? v_Uv.x - uv1.x : v_Uv.y - uv1.y;
    float d2 = horz ? uv2.x - v_Uv.x : uv2.y - v_Uv.y;
    bool dir1 = d1 < d2;
    float span = d1 + d2;
    float pixelOffset = -min(d1, d2) / span + 0.5;
    bool correct = ((dir1 ? e1 : e2) < 0.0) != (lM < lLocal);
    float finalOffset = correct ? pixelOffset : 0.0;

    float lAvg = (2.0 * (lN + lS + lE + lW) + lNW + lNE + lSW + lSE) / 12.0;
    float sub1 = clamp(abs(lAvg - lM) / range, 0.0, 1.0);
    float sub2 = (-2.0 * sub1 + 3.0) * sub1 * sub1;
    finalOffset = max(finalOffset, sub2 * sub2 * SUBPIXEL_QUALITY);

    vec2 fuv = v_Uv + (horz ? vec2(0.0, finalOffset * stepLen) : vec2(finalOffset * stepLen, 0.0));
    fragColor = vec4(texture(u_Ldr, fuv).rgb, 1.0);
}
