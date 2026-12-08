#version 330 compatibility

// Entidades, tile entities, particulas e mao (pipeline fixo do vanilla) com iluminacao do Photon.
uniform mat4 u_InvModelView; // inversa da modelview da camera (vista -> relativo a camera, mundo)

out vec2 v_TexCoord;
out vec4 v_Color;
out vec2 v_LightCoord;
out vec3 v_RelPos;
out vec3 v_Normal;

void main() {
    vec4 viewPos = gl_ModelViewMatrix * gl_Vertex;
    gl_Position = gl_ProjectionMatrix * viewPos;
    v_RelPos = (u_InvModelView * viewPos).xyz;
    v_Normal = mat3(u_InvModelView) * (gl_NormalMatrix * gl_Normal);
    v_TexCoord = (gl_TextureMatrix[0] * gl_MultiTexCoord0).xy;
    v_LightCoord = (gl_TextureMatrix[1] * gl_MultiTexCoord1).xy;
    v_Color = gl_Color;
}
