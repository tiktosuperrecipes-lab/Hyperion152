package com.hyperion.render.gl;

import com.hyperion.core.HyperionConfig;

/**
 * Bloco de #define injetado logo apos o #version de todos os shaders (ver ShaderProgram).
 * So emite o que difere do padrao: com a config padrao o bloco e vazio e os shaders usam os
 * valores originais dos seus #ifndef, identicos a versao 1.1.0.
 */
public final class ShaderDefines {

    /** Passos das nuvens cumulus (horizonte, zenite) por qualidade: Baixa, Media, Alta (padrao), Ultra. */
    private static final int[][] CLOUD_STEPS = { { 12, 6 }, { 20, 10 }, { 32, 16 }, { 48, 24 } };

    private ShaderDefines() {
    }

    public static String build() {
        StringBuilder sb = new StringBuilder();
        intDef(sb, "PH_SHADOW_SAMPLES", HyperionConfig.shadowSamples, 12);
        scaled(sb, "PH_PENUMBRA_SCALE", HyperionConfig.shadowSoftness, 100, 0.06F);
        if (HyperionConfig.cloudShadowStrength != 80) {
            floatDef(sb, "PH_CLOUD_SHADOW_INTENSITY", HyperionConfig.cloudShadowStrength / 100.0F);
        }

        boolDef(sb, "GTAO_ENABLED", HyperionConfig.enableGtao);
        intDef(sb, "GTAO_SLICES", HyperionConfig.gtaoSlices, 2);
        intDef(sb, "VL_STEPS", HyperionConfig.vlSteps, 12);
        scaled(sb, "PH_BLOCKLIGHT_SCALE", HyperionConfig.blockLightIntensity, 100, 6.0F);
        scaled(sb, "PH_EMISSION_SCALE", HyperionConfig.emissionIntensity, 100, 40.0F);

        int q = HyperionConfig.cloudQuality;
        if (q != 2 && q >= 0 && q < CLOUD_STEPS.length) {
            def(sb, "CLOUDS_STEPS_HORIZON", String.valueOf(CLOUD_STEPS[q][0]));
            def(sb, "CLOUDS_STEPS_ZENITH", String.valueOf(CLOUD_STEPS[q][1]));
        }
        boolDef(sb, "SKY_CIRRUS", HyperionConfig.enableCirrus);
        boolDef(sb, "SKY_AURORA", HyperionConfig.enableAurora);
        boolDef(sb, "SKY_RAINBOW", HyperionConfig.enableRainbow);

        boolDef(sb, "WATER_SSR", HyperionConfig.enableSsr);
        intDef(sb, "SSR_STEPS", HyperionConfig.ssrSteps, 24);
        scaled(sb, "REFRACTION_STRENGTH", HyperionConfig.refractionStrength, 100, 0.35F);
        intDef(sb, "WATER_WAVE_ITERATIONS", HyperionConfig.waveDetail, 3);
        scaled(sb, "WATER_TURBIDITY", HyperionConfig.waterTurbidity, 100, 1.0F);
        scaled(sb, "WATER_WAVE_STRENGTH", HyperionConfig.waveStrength, 100, 1.0F);

        boolDef(sb, "FXAA_ENABLED", HyperionConfig.enableFxaa);
        boolDef(sb, "BLOOM_ENABLED", HyperionConfig.enableBloom);
        scaled(sb, "BLOOM_INTENSITY", HyperionConfig.bloomIntensity, 100, 0.12F);
        if (HyperionConfig.exposureBias != 0) {
            floatDef(sb, "AUTO_EXPOSURE_BIAS", HyperionConfig.exposureBias * 0.25F);
        }
        scaled(sb, "GRADE_SATURATION", HyperionConfig.saturation, 100, 0.98F);
        if (HyperionConfig.contrast != 105) {
            floatDef(sb, "GRADE_CONTRAST", HyperionConfig.contrast / 100.0F);
        }
        return sb.toString();
    }

    private static void def(StringBuilder sb, String name, String value) {
        sb.append("#define ").append(name).append(' ').append(value).append('\n');
    }

    private static void intDef(StringBuilder sb, String name, int v, int dflt) {
        if (v != dflt) def(sb, name, String.valueOf(v));
    }

    /** Interruptores com padrao 1 nos shaders: so emite quando desligado. */
    private static void boolDef(StringBuilder sb, String name, boolean on) {
        if (!on) def(sb, name, "0");
    }

    /** Valor base do shader multiplicado por uma porcentagem (100 = padrao, nao emite). */
    private static void scaled(StringBuilder sb, String name, int percent, int dflt, float base) {
        if (percent != dflt) floatDef(sb, name, base * percent / 100.0F);
    }

    /** Float.toString sempre tem '.' ou expoente ("0.0", "1.0E-4"): literal float valido em GLSL. */
    private static void floatDef(StringBuilder sb, String name, float v) {
        def(sb, name, "(" + Float.toString(v) + ")");
    }
}
