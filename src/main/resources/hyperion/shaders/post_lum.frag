#version 330 core

// Luminancia media (base do mip para a exposicao automatica).
uniform sampler2D u_Src;

in vec2 v_Uv;
out vec4 fragColor;

const vec3 LUM_W = vec3(0.2627, 0.6780, 0.0593);

void main() {
    vec2 o = vec2(0.25 / 64.0); // quartos da celula 64x64
    float l = dot(texture(u_Src, v_Uv + vec2(-o.x, -o.y)).rgb, LUM_W)
            + dot(texture(u_Src, v_Uv + vec2( o.x, -o.y)).rgb, LUM_W)
            + dot(texture(u_Src, v_Uv + vec2(-o.x,  o.y)).rgb, LUM_W)
            + dot(texture(u_Src, v_Uv + vec2( o.x,  o.y)).rgb, LUM_W);
    fragColor = vec4(max(l * 0.25, 0.0), 0.0, 0.0, 1.0);
}
