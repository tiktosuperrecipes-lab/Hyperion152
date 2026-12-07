#version 330 core

uniform sampler2D u_SceneTex;
uniform vec2 u_TexelSize;

in vec2 v_Uv;
out vec4 fragColor;

vec3 sampleThreshold(vec2 uv) {
    vec3 c = texture(u_SceneTex, uv).rgb;
    float lum = dot(c, vec3(0.2126, 0.7152, 0.0722));
    float soft = clamp((lum - 0.85) / 0.55, 0.0, 1.0);
    float weight = soft * soft * max(0.0, lum - 0.78) / max(0.001, lum);
    return min(c * weight, vec3(4.0));
}

void main() {
    vec2 o = u_TexelSize * 1.5;
    vec3 sum = sampleThreshold(v_Uv + vec2(-o.x, -o.y))
             + sampleThreshold(v_Uv + vec2( o.x, -o.y))
             + sampleThreshold(v_Uv + vec2(-o.x,  o.y))
             + sampleThreshold(v_Uv + vec2( o.x,  o.y));
    fragColor = vec4(sum * 0.25, 1.0);
}