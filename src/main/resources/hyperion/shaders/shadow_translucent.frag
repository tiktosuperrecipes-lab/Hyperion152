#version 330 core

// Sombra colorida dos translucidos (shadowcolor0 do Photon): tinta linear que a luz recebe ao atravessar.
uniform sampler2D u_BlockAtlas;

in vec2 v_TexCoord;
in vec4 v_Color;
flat in int v_Mat;

out vec4 fragColor;

void main() {
    vec4 tex = texture(u_BlockAtlas, v_TexCoord);
    if (v_Mat == 255) {
        // Agua: absorcao leve em azul-esverdeado.
        fragColor = vec4(0.62, 0.80, 0.86, 1.0);
        return;
    }
    if (tex.a < 0.1) {
        discard;
    }
    vec3 albedo = pow(clamp(tex.rgb * v_Color.rgb, 0.0, 1.0), vec3(2.2));
    fragColor = vec4(mix(vec3(1.0), albedo, tex.a), 1.0);
}
