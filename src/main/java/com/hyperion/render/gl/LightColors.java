package com.hyperion.render.gl;

/** Cores (sRGB, componente maxima 1) das fontes de luz do 1.5.2 para o volume de luz de bloco. */
final class LightColors {

    private static final float[] DEFAULT = { 1.0F, 0.75F, 0.63F };
    private static final float[][] TABLE = new float[4096][];

    static {
        set(0.62F, 0.30F, 50);                 // tocha
        set(0.55F, 0.22F, 51);                 // fogo
        set(0.42F, 0.10F, 10, 11);             // lava
        set(0.80F, 0.50F, 89);                 // glowstone
        set(0.72F, 0.42F, 124);                // lampada de redstone acesa
        set(0.65F, 0.30F, 91);                 // jack o'lantern
        set(0.55F, 0.25F, 62);                 // fornalha acesa
        set(0.18F, 0.10F, 74, 76, 94, 150);    // redstone (minerio, tocha, repetidor, comparador)
        set(0.80F, 0.60F, 39, 117);            // cogumelo marrom, suporte de pocoes
        TABLE[90] = new float[] { 0.62F, 0.25F, 1.0F };   // portal do Nether
        TABLE[119] = new float[] { 0.35F, 1.0F, 0.75F };  // portal do End
        TABLE[130] = new float[] { 0.40F, 1.0F, 0.80F };  // bau do End
        TABLE[122] = new float[] { 0.70F, 0.30F, 1.0F };  // ovo do dragao
        TABLE[138] = new float[] { 0.65F, 0.90F, 1.0F };  // sinalizador
    }

    private LightColors() {
    }

    private static void set(float g, float b, int... ids) {
        for (int id : ids) TABLE[id] = new float[] { 1.0F, g, b };
    }

    static float[] of(int id) {
        float[] c = (id >= 0 && id < TABLE.length) ? TABLE[id] : null;
        return c != null ? c : DEFAULT;
    }
}
