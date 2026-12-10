// Lateral da grama (MeshGeometry.MAT_GRASS_SIDE): v_Color.rgb = cor do bioma, v_Color.a = sombra de face * AO.
#define MAT_GRASS_SIDE 253

uniform vec4 u_GrassOverlayUv; // uv do overlay = uv do grass_side * xy + zw

vec3 grass_side_color(vec3 side) {
    vec4 over = texture(u_BlockAtlas, v_TexCoord * u_GrassOverlayUv.xy + u_GrassOverlayUv.zw);
    return (over.a > 0.1 ? over.rgb * v_Color.rgb : side) * v_Color.a;
}
