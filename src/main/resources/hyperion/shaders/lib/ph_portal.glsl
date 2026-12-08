// Portal do Nether com paralaxe: draw_nether_portal do Photon Shaders v1.4 (ideia do Complementary Reimagined).
// Requer ph_common, ph_shadows (u_FrameOffset) e ph_terrain (u_BlockAtlas, v_TexCoord, v_RelPos).
uniform vec4 u_PortalTile; // minU, minV, largura, altura do icone do portal no atlas

vec4 ph_nether_portal(vec3 N) {
    const int step_count = 20;
    const float parallax_depth = 0.2;
    const float portal_brightness = 4.0;
    const float density_threshold = 0.6;
    const float depth_step = 1.0 / float(step_count);

    // Base tangente pelas derivadas (direcoes de u e v do atlas no mundo); 1 bloco = 1 tile.
    vec2 duvx = dFdx(v_TexCoord), duvy = dFdy(v_TexCoord);
    vec3 dpx = dFdx(v_RelPos), dpy = dFdy(v_RelPos);
    vec3 dpyPerp = cross(dpy, N), dpxPerp = cross(N, dpx);
    vec3 T = dpyPerp * duvx.x + dpxPerp * duvy.x;
    vec3 B = dpyPerp * duvx.y + dpxPerp * duvy.y;
    T *= inversesqrt(max(dot(T, T), 1e-30));
    B *= inversesqrt(max(dot(B, B), 1e-30));

    vec3 dirT = -normalize(vec3(dot(v_RelPos, T), dot(v_RelPos, B), dot(v_RelPos, N))); // fragmento -> camera
    float dither = ign(gl_FragCoord.xy + u_FrameOffset);
    vec3 rayStep = vec3(dirT.xy / -max(dirT.z, 0.05) * parallax_depth, 1.0) * depth_step;
    vec2 local = (v_TexCoord - u_PortalTile.xy) / u_PortalTile.zw;
    vec3 pos = vec3(local + rayStep.xy * dither, 0.0);

    vec4 result = vec4(0.0);
    for (int i = 0; i < step_count; ++i) {
        vec4 col = textureGrad(u_BlockAtlas, u_PortalTile.xy + u_PortalTile.zw * fract(pos.xy), duvx, duvy);
        float density = linear_step(0.0, density_threshold, dot(col.rgb, vec3(0.2126, 0.7152, 0.0722)));
        density = max(density, 0.23) * (1.0 - depth_step * (float(i) + dither));
        result += col * density;
        pos += rayStep;
    }
    return clamp(result * portal_brightness * depth_step, 0.0, 1.0);
}
