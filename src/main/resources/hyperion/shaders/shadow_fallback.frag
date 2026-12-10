#version 330 core

// A distorcao e por vertice: em faces grandes (mobs) a profundidade interpolada erra no miolo.
// Refaz a profundidade exata: inverte a distorcao no fragmento e avalia o plano do triangulo.
uniform sampler2D u_BlockAtlas;

in vec2 v_TexCoord;
in vec3 v_ShadowPos;
in vec2 v_DistXY;

const float PH_SHADOW_DISTORTION = 0.85;

void main() {
    if (texture(u_BlockAtlas, v_TexCoord).a < 0.1) {
        discard;
    }
    vec2 q2 = v_DistXY * v_DistXY;
    float rq = sqrt(sqrt(dot(q2, q2)));
    float r = (1.0 - PH_SHADOW_DISTORTION) * rq / max(1.0 - PH_SHADOW_DISTORTION * rq, 1e-4);
    vec2 xy = v_DistXY * (PH_SHADOW_DISTORTION * r + (1.0 - PH_SHADOW_DISTORTION));

    vec3 dx = dFdx(v_ShadowPos), dy = dFdy(v_ShadowPos);
    float det = dx.x * dy.y - dy.x * dx.y;
    float z = v_ShadowPos.z;
    if (abs(det) > 1e-14) {
        vec2 g = vec2(dx.z * dy.y - dy.z * dx.y, dy.z * dx.x - dx.z * dy.x) / det; // dz/dxy no plano
        z += dot(g, xy - v_ShadowPos.xy);
    }
    float depth = z * 0.5 + 0.5;
    gl_FragDepth = depth + max(abs(dFdx(depth)), abs(dFdy(depth))) + 1e-6; // substitui o polygon offset
}
