// Estado por quadro do ceu estilo Photon (preenchido por PhotonAtmosphere.java).

uniform vec3 u_SunDir;       // direcao real do sol (orbita inclinada), espaco de mundo
uniform vec3 u_OrbitAxis;    // normal do plano da orbita (rotacao das estrelas)
uniform vec4 u_TimeW;        // pesos: nascer, meio-dia, por do sol, meia-noite
uniform float u_MoonPhase;   // 0..7 (0 = lua cheia)
uniform float u_WorldAge;    // segundos
uniform float u_Rain;
uniform float u_Wetness;
uniform float u_EyeSkylight; // 0..1
uniform float u_FrameTime;   // segundos (cintilar das estrelas)
uniform vec2 u_Biome;        // temperatura*2-1, chuva*2-1 do bioma (suavizados)
uniform vec3 u_CamPos;       // posicao absoluta da camera (blocos)
uniform sampler3D u_ScatterLut;
uniform sampler2D u_NoiseTex;

#define sun_dir u_SunDir
#define moon_dir (-u_SunDir)
#define rain_strength u_Rain
#define wetness u_Wetness
#define world_age u_WorldAge
#define eye_skylight u_EyeSkylight
uniform int u_Underwater; // camera dentro da agua (PhotonAtmosphere)
#define time_sunrise u_TimeW.x
#define time_noon u_TimeW.y
#define time_sunset u_TimeW.z
#define time_midnight u_TimeW.w

vec3 ph_light_dir() { return sun_dir.y >= 0.0 ? sun_dir : moon_dir; }
