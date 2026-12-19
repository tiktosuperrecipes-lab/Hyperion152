#version 330 compatibility

uniform mat4 u_ModelView;
uniform vec3 u_CamPos;

out vec2 v_TexCoord;
out vec4 v_Color;
out vec2 v_LightCoord;
out vec3 v_RelPos;
out vec3 v_WorldPos;
out float v_FogDist;
flat out int v_Mat;

void main() {
    vec4 viewPos = gl_ModelViewMatrix * gl_Vertex;
    gl_Position = gl_ProjectionMatrix * viewPos;
    vec3 relPos = (inverse(u_ModelView) * viewPos).xyz;

    v_TexCoord = (gl_TextureMatrix[0] * gl_MultiTexCoord0).xy;
    v_Color = gl_Color;
    v_LightCoord = (gl_TextureMatrix[1] * gl_MultiTexCoord1).xy;
    v_RelPos = relPos;
    v_WorldPos = relPos + u_CamPos;
    v_FogDist = length(viewPos.xyz);
    // Luz propria do bloco marcada no normal (RegionBuffer): 252 = emissor real (luz >= 10), 251 = nao emissor,
    // 254 = desconhecido (o renderizador do mod gravou normais de verdade): heuristica por luz do vertice.
    float mark = length(gl_Normal);
    float lv = floor((mark - 0.2) / 0.025 + 0.5);
    v_Mat = mark > 0.8 ? 254 : (mark > 0.1 && lv >= 10.0 ? 252 : 251);
}
