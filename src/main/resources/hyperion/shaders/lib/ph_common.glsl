// Partes portadas do Photon Shaders v1.4 (sixthsurge e contribuidores).
// Uso pessoal; licenca em /hyperion/photon/LICENSE.txt.

const float pi = 3.14159265359;
const float tau = 2.0 * pi;
const float half_pi = 0.5 * pi;
const float rcp_pi = 1.0 / pi;
const float degree = tau / 360.0;
const float golden_ratio = 1.61803398875;
const float isotropic_phase = 0.25 / pi;
const float eps = 1e-6;

float sqr(float x) { return x * x; }
vec2 sqr(vec2 x) { return x * x; }
vec3 sqr(vec3 x) { return x * x; }
float cube(float x) { return x * x * x; }
float pow1d5(float x) { return x * sqrt(x); }
float pow4(float x) { x *= x; return x * x; }
float pow5(float x) { return pow4(x) * x; }
float pow16(float x) { x *= x; x *= x; x *= x; return x * x; }
float max0(float x) { return max(x, 0.0); }
vec3 max0(vec3 x) { return max(x, vec3(0.0)); }
float clamp01(float x) { return clamp(x, 0.0, 1.0); }
vec2 clamp01(vec2 x) { return clamp(x, vec2(0.0), vec2(1.0)); }
vec3 clamp01(vec3 x) { return clamp(x, vec3(0.0), vec3(1.0)); }
float min_of(vec3 v) { return min(v.x, min(v.y, v.z)); }

float linear_step(float e0, float e1, float x) { return clamp01((x - e0) / (e1 - e0)); }
float cubic_smooth(float x) { return sqr(x) * (3.0 - 2.0 * x); }
float dampen(float x) { x = clamp01(x); return x * (2.0 - x); }
float lift(float x, float amount) { return (x + x * amount) / (1.0 + x * amount); }

float pulse(float x, float center, float width) {
    x = abs(x - center) / width;
    return x > 1.0 ? 0.0 : 1.0 - cubic_smooth(x);
}

float pulse(float x, float center, float width, float period) {
    x = (x - center + 0.5 * period) / period;
    x = fract(x) * period - 0.5 * period;
    return pulse(x, 0.0, width);
}

// ---- Hashes / ruido ----

float hash1(float p) {
    p = fract(p * 0.1031);
    p *= p + 33.33;
    p *= p + p;
    return fract(p);
}

vec2 hash2(vec3 p3) {
    p3 = fract(p3 * vec3(0.1031, 0.1030, 0.0973));
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.xx + p3.yz) * p3.zy);
}

vec4 hash4(vec2 p) {
    vec4 p4 = fract(vec4(p.xyxy) * vec4(0.1031, 0.1030, 0.0973, 0.1099));
    p4 += dot(p4, p4.wzxy + 33.33);
    return fract((p4.xxyz + p4.yzzw) * p4.zywx);
}

float noise_1d(float x) {
    float i = floor(x);
    float f = cubic_smooth(x - i);
    return mix(hash1(i), hash1(i + 1.0), f);
}

float ign(vec2 p) {
    return fract(52.9829189 * fract(0.06711056 * p.x + 0.00583715 * p.y));
}

// ---- Funcoes de fase ----

float henyey_greenstein_phase(float nu, float g) {
    float gg = g * g;
    return (isotropic_phase - isotropic_phase * gg) / pow1d5(1.0 + gg - 2.0 * g * nu);
}

float klein_nishina_phase(float nu, float e) {
    return e / (tau * (e - e * nu + 1.0) * log(2.0 * e + 1.0));
}

float nvidia_phase_area(float nu, float g, float a, float radius) {
    float radius_eff = max(radius, eps);
    float cosr = cos(radius_eff);
    float sinr = sin(radius_eff);
    float mu = nu * cosr + sqrt(max(0.0, 1.0 - nu * nu)) * sinr;
    if (nu > cosr) mu = 1.0;
    float gg = g * g;
    return ((1.0 - gg) * (1.0 + a * mu * mu))
        / (pi * pow1d5(1.0 + gg - 2.0 * g * mu) * 4.0 * (1.0 + (a * (1.0 + 2.0 * gg)) / 3.0));
}

// ---- Geometria ----

vec2 intersect_sphere(float mu, float r, float sphere_radius) {
    float d = r * r * (mu * mu - 1.0) + sqr(sphere_radius);
    if (d < 0.0) return vec2(-1.0);
    d = sqrt(d);
    return -r * mu + vec2(-d, d);
}

vec2 intersect_sphere(vec3 o, vec3 dir, float sphere_radius) {
    float b = dot(o, dir);
    float d = sqr(b) - dot(o, o) + sqr(sphere_radius);
    if (d < 0.0) return vec2(-1.0);
    d = sqrt(d);
    return -b + vec2(-d, d);
}

vec2 intersect_spherical_shell(vec3 o, vec3 dir, float inner_radius, float outer_radius) {
    vec2 inner = intersect_sphere(o, dir, inner_radius);
    vec2 outer = intersect_sphere(o, dir, outer_radius);
    bool inner_hit = inner.y >= 0.0;
    if (outer.y < 0.0) return vec2(-1.0);
    vec2 dists;
    dists.x = inner_hit && inner.x < 0.0 ? inner.y : max0(outer.x);
    dists.y = inner_hit && inner.x > 0.0 ? inner.x : outer.y;
    return dists;
}

// ---- Cor (espaco de trabalho Rec.2020 linear) ----

const vec3 luminance_weights_rec2020 = vec3(0.2627, 0.6780, 0.0593);

const mat3 xyz_to_rec709 = mat3(3.2406, -1.5372, -0.4986, -0.9689, 1.8758, 0.0415, 0.0557, -0.2040, 1.0570);
const mat3 rec709_to_xyz = mat3(0.4124, 0.3576, 0.1805, 0.2126, 0.7152, 0.0722, 0.0193, 0.1192, 0.9505);
const mat3 xyz_to_rec2020 = mat3(1.7166084, -0.3556621, -0.2533601, -0.6666829, 1.6164776, 0.0157685,
                                 0.0176422, -0.0427763, 0.94222867);
const mat3 rec2020_to_xyz = mat3(0.6369736, 0.1446172, 0.1688585, 0.2627066, 0.6779996, 0.0592938,
                                 0.0, 0.0280728, 1.0608437);
const mat3 rec709_to_rec2020 = rec709_to_xyz * xyz_to_rec2020;
const mat3 rec2020_to_rec709 = rec2020_to_xyz * xyz_to_rec709;

#define from_srgb(x) (pow(x, vec3(2.2)) * rec709_to_rec2020)

vec3 srgb_eotf(vec3 x) { return 1.14374 * (-0.126893 * x + sqrt(x)); }

vec3 blackbody(float temperature) {
    const vec3 lambda = vec3(660.0, 550.0, 440.0);
    const vec3 lambda5 = lambda * lambda * lambda * lambda * lambda;
    const float h = 6.63e-16;
    const float k = 1.38e-5;
    const float c = 3.0e17;
    vec3 a = lambda5 / (2.0 * h * c * c);
    vec3 b = (h * c) / (k * lambda);
    vec3 rgb = a * exp(b / temperature) - a;
    return min_of(rgb) / rgb;
}

vec3 rgb_to_hsl(vec3 c) {
    const vec4 K = vec4(0.0, -1.0 / 3.0, 2.0 / 3.0, -1.0);
    vec4 p = mix(vec4(c.bg, K.wz), vec4(c.gb, K.xy), step(c.b, c.g));
    vec4 q = mix(vec4(p.xyw, c.r), vec4(c.r, p.yzx), step(p.x, c.r));
    float d = q.x - min(q.w, q.y);
    float e = 1e-6;
    return vec3(abs(q.z + (q.w - q.y) / (6.0 * d + e)), d / (q.x + e), q.x);
}

vec3 hsl_to_rgb(vec3 c) {
    const vec4 K = vec4(1.0, 2.0 / 3.0, 1.0 / 3.0, 3.0);
    c.yz = clamp01(c.yz);
    vec3 p = abs(fract(c.xxx + K.xyz) * 6.0 - K.www);
    return c.z * mix(K.xxx, clamp01(p - K.xxx), c.y);
}

float isolate_hue(vec3 hsl, float center, float width) {
    if (hsl.y < 1e-2 || hsl.z < 1e-2) return 0.0;
    return pulse(hsl.x * 360.0, center, width, 360.0);
}
