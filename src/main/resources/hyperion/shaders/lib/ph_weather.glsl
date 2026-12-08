// Clima aleatorio (temperatura, umidade, vento) portado do Photon Shaders v1.4.
// Uso pessoal; licenca em /hyperion/photon/LICENSE.txt.

// x = temperatura, y = umidade, z = vento (0..1)
vec3 get_weather() {
    const float slow_speed = 0.37 * golden_ratio / 600.0;
    const float wind_speed = 0.5 * golden_ratio / 600.0;

    float temperature = noise_1d(world_age * slow_speed + 2.5);
    temperature -= 0.2 * time_sunrise + 0.2 * time_midnight;
    temperature *= 1.0 + (u_Biome.x - 0.6) * 0.1;

    float humidity = mix(0.2, 0.8, noise_1d(world_age * slow_speed + 46.618));
    humidity *= 1.0 + (u_Biome.y + 0.2) * 0.1;
    humidity += wetness;

    float wind = noise_1d(world_age * wind_speed + 83.236) + 0.33 * wetness;

    return clamp01(vec3(temperature, humidity, wind));
}
