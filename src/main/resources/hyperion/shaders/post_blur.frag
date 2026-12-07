#version 330 core

uniform sampler2D u_Tex;
uniform vec2 u_Step;

in vec2 v_Uv;
out vec4 fragColor;

void main() {
    vec3 sum = texture(u_Tex, v_Uv).rgb * 0.227027;
    sum += texture(u_Tex, v_Uv + u_Step * 1.0).rgb * 0.1945946;
    sum += texture(u_Tex, v_Uv - u_Step * 1.0).rgb * 0.1945946;
    sum += texture(u_Tex, v_Uv + u_Step * 2.0).rgb * 0.1216216;
    sum += texture(u_Tex, v_Uv - u_Step * 2.0).rgb * 0.1216216;
    sum += texture(u_Tex, v_Uv + u_Step * 3.0).rgb * 0.054054;
    sum += texture(u_Tex, v_Uv - u_Step * 3.0).rgb * 0.054054;
    sum += texture(u_Tex, v_Uv + u_Step * 4.0).rgb * 0.016216;
    sum += texture(u_Tex, v_Uv - u_Step * 4.0).rgb * 0.016216;
    fragColor = vec4(sum, 1.0);
}