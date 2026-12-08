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
    v_Mat = 254;
}
