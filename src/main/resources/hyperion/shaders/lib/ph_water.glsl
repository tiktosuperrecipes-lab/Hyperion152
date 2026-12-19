// Normais da agua portadas do Photon Shaders v1.4 (surface/water_normal.glsl; uso pessoal): ondas de Gerstner
// com fase perturbada pelo noisetex, 3 iteracoes e variacao de altura. Requer ph_common.glsl.
uniform sampler2D u_WaterNoise; // noisetex do Photon
uniform float u_WaterRain;

#ifndef WATER_WAVE_ITERATIONS
#define WATER_WAVE_ITERATIONS 3
#endif

#ifndef WATER_WAVE_STRENGTH
#define WATER_WAVE_STRENGTH 1.0
#endif

float ph_gerstner_wave(vec2 coord, vec2 wave_dir, float t, float noise, float wavelength) {
    const float g = 9.8;
    float k = tau / wavelength;
    float w = sqrt(g * k);
    float x = w * t - k * (dot(wave_dir, coord) + noise);
    return sqr(sin(x) * 0.5 + 0.5);
}

float ph_water_height(vec2 coord, vec2 wave_dir, mat2 wave_rot, float t) {
    const float wave_frequency = 0.7;
    const float persistence = 0.5;
    const float lacunarity = 1.7;
    const float noise_frequency = 0.007;
    const float noise_strength = 2.0;
#if WATER_WAVE_ITERATIONS == 3
    const float amplitude_normalization = (1.0 - persistence) / (1.0 - 0.125); // persistence^3
#else
    const float amplitude_normalization = (1.0 - persistence) / (1.0 - pow(persistence, float(WATER_WAVE_ITERATIONS)));
#endif

    vec2 noise_coord = (coord + vec2(0.0, 0.25 * t)) * noise_frequency;
    float height_variation = texture(u_WaterNoise, (coord + vec2(0.0, 0.1 * t)) * 0.001).y;

    float height = 0.0;
    float wave_length = 1.0, amplitude = 1.0, frequency = wave_frequency;
    for (int i = 0; i < WATER_WAVE_ITERATIONS; ++i) {
        float n = texture(u_WaterNoise, noise_coord).y;
        noise_coord *= 2.5;
        height += ph_gerstner_wave(coord * frequency, wave_dir, t, n * noise_strength, wave_length) * amplitude;
        amplitude *= persistence;
        frequency *= lacunarity;
        wave_length *= 1.5;
        wave_dir *= wave_rot;
    }
    height *= max(0.4, height_variation * 2.0 - 0.5);
    return height * amplitude_normalization;
}

// N = normal geometrica, V = direcao para a camera; agua parada no topo, corrente descendo nas laterais.
vec3 ph_water_normal(vec3 world_pos, vec3 N, vec3 V, float skylight, float time) {
    bool top = abs(N.y) > 0.5;
    vec3 T = top ? vec3(1.0, 0.0, 0.0) : normalize(cross(vec3(0.0, 1.0, 0.0), N));
    vec3 B = top ? vec3(0.0, 0.0, 1.0) : vec3(0.0, 1.0, 0.0);
    vec2 coord = vec2(dot(world_pos, T), dot(world_pos, B));

    const float wave_angle = 30.0 * degree;
    const float ga = 2.39996323;
    vec2 wave_dir = top ? vec2(cos(wave_angle), sin(wave_angle)) : vec2(0.0, -1.0);
    mat2 wave_rot = top ? mat2(cos(ga), sin(ga), -sin(ga), cos(ga)) : mat2(1.0);
    float t = (top ? 0.5 : 0.7) * time;

    const float h = 0.1;
    float w0 = ph_water_height(coord, wave_dir, wave_rot, t);
    float w1 = ph_water_height(coord + vec2(h, 0.0), wave_dir, wave_rot, t);
    float w2 = ph_water_height(coord + vec2(0.0, h), wave_dir, wave_rot, t);

    float influence = top ? mix(0.01, 0.04 + 0.15 * u_WaterRain, dampen(skylight)) : 0.1;
    if (N.y > 0.5 && V.y > 0.0) {
        // Superficie vista de fora: ondas mais presentes; a chuva soma o mesmo de antes.
        influence = (mix(0.015, 0.06, dampen(skylight)) * WATER_WAVE_STRENGTH
                  + 0.15 * u_WaterRain * dampen(skylight) * min(1.5 * WATER_WAVE_STRENGTH, 1.0));
    }
    influence *= smoothstep(0.0, 0.15, abs(dot(N, V))); // sem ruido olhando na horizontal
    vec3 n = vec3(w1 - w0, w2 - w0, h);
    n.xy *= influence;
    if (!top) n.xy *= min(1.0, 0.6 * n.z / max(length(n.xy), 1e-5)); // laterais: inclinacao maxima ~31 graus (bordas das ondas nao viram rasante)
    n = normalize(n);
    return normalize(T * n.x + B * n.y + N * n.z);
}
