package com.hyperion.render.gl;

import java.nio.FloatBuffer;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

/**
 * Estado do GL lido no maximo uma vez por passe de mundo (cada glGet e um ponto de sync com drivers em thread).
 * LOD e terreno compartilham as mesmas leituras; {@link #beginFrame()} invalida tudo.
 */
public final class FrameState {

    private static final FloatBuffer MODEL_VIEW_BUF = BufferUtils.createFloatBuffer(16);
    private static final FloatBuffer PROJ_BUF = BufferUtils.createFloatBuffer(16);
    private static final FloatBuffer MVP_BUF = BufferUtils.createFloatBuffer(16);
    private static final FloatBuffer FOG_COLOR_BUF = BufferUtils.createFloatBuffer(16);
    private static final float[] MV_ARR = new float[16];
    private static final float[] PR_ARR = new float[16];
    private static final float[] MVP_ARR = new float[16];
    static final float[][] FRUSTUM = new float[6][4];

    private static boolean matricesValid, fogColorValid, fogModeValid, fogEnabledValid, fogRangeValid, fogDensityValid;
    private static float fogR, fogG, fogB, fogA, fogStart, fogEnd, fogDensity;
    private static int fogMode;
    private static boolean fogEnabled;

    private FrameState() {
    }

    /** Inicio do passe 0 do mundo: as proximas leituras voltam a consultar o GL. */
    public static void beginFrame() {
        matricesValid = false; fogColorValid = false; fogModeValid = false;
        fogEnabledValid = false; fogRangeValid = false; fogDensityValid = false;
    }

    /** Le MV/PROJ (uma vez por passe) e recalcula MVP e frustum. */
    public static void ensureMatrices() {
        if (matricesValid) return;
        matricesValid = true;
        MODEL_VIEW_BUF.clear(); PROJ_BUF.clear();
        GL11.glGetFloat(GL11.GL_MODELVIEW_MATRIX, MODEL_VIEW_BUF);
        GL11.glGetFloat(GL11.GL_PROJECTION_MATRIX, PROJ_BUF);
        MODEL_VIEW_BUF.get(MV_ARR); PROJ_BUF.get(PR_ARR);
        MODEL_VIEW_BUF.rewind(); PROJ_BUF.rewind();
        for (int row = 0; row < 4; row++) {
            for (int col = 0; col < 4; col++) {
                float sum = 0.0F;
                for (int k = 0; k < 4; k++) sum += MV_ARR[col * 4 + k] * PR_ARR[k * 4 + row];
                MVP_ARR[col * 4 + row] = sum;
            }
        }
        MVP_BUF.clear(); MVP_BUF.put(MVP_ARR); MVP_BUF.flip();
        setPlane(0, MVP_ARR[3] + MVP_ARR[0], MVP_ARR[7] + MVP_ARR[4], MVP_ARR[11] + MVP_ARR[8],  MVP_ARR[15] + MVP_ARR[12]);
        setPlane(1, MVP_ARR[3] - MVP_ARR[0], MVP_ARR[7] - MVP_ARR[4], MVP_ARR[11] - MVP_ARR[8],  MVP_ARR[15] - MVP_ARR[12]);
        setPlane(2, MVP_ARR[3] + MVP_ARR[1], MVP_ARR[7] + MVP_ARR[5], MVP_ARR[11] + MVP_ARR[9],  MVP_ARR[15] + MVP_ARR[13]);
        setPlane(3, MVP_ARR[3] - MVP_ARR[1], MVP_ARR[7] - MVP_ARR[5], MVP_ARR[11] - MVP_ARR[9],  MVP_ARR[15] - MVP_ARR[13]);
        setPlane(4, MVP_ARR[3] + MVP_ARR[2], MVP_ARR[7] + MVP_ARR[6], MVP_ARR[11] + MVP_ARR[10], MVP_ARR[15] + MVP_ARR[14]);
        setPlane(5, MVP_ARR[3] - MVP_ARR[2], MVP_ARR[7] - MVP_ARR[6], MVP_ARR[11] - MVP_ARR[10], MVP_ARR[15] - MVP_ARR[14]);
    }

    private static void setPlane(int idx, float a, float b, float c, float d) {
        float len = (float) Math.sqrt(a * a + b * b + c * c);
        if (len > 0.00001F) {
            float inv = 1.0F / len;
            FRUSTUM[idx][0] = a * inv; FRUSTUM[idx][1] = b * inv; FRUSTUM[idx][2] = c * inv; FRUSTUM[idx][3] = d * inv;
        }
    }

    public static FloatBuffer modelViewBuf() { return MODEL_VIEW_BUF; }
    public static FloatBuffer projBuf() { return PROJ_BUF; }
    public static FloatBuffer mvpBuf() { return MVP_BUF; }
    public static float[] modelViewArr() { return MV_ARR; }
    public static float[] projArr() { return PR_ARR; }

    /** true se MV/PROJ/frustum foram lidos no passe de mundo atual. */
    public static boolean hasFrustumThisFrame() { return matricesValid; }

    /** AABB relativa a camera contra o frustum do ultimo passe de mundo. */
    public static boolean isRelBoxInFrustum(float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
        for (int p = 0; p < 6; p++) {
            float a = FRUSTUM[p][0], b = FRUSTUM[p][1], c = FRUSTUM[p][2], d = FRUSTUM[p][3];
            float px = a >= 0.0F ? maxX : minX, py = b >= 0.0F ? maxY : minY, pz = c >= 0.0F ? maxZ : minZ;
            if (a * px + b * py + c * pz + d < 0.0F) return false;
        }
        return true;
    }

    private static void ensureFogColor() {
        if (fogColorValid) return;
        fogColorValid = true;
        FOG_COLOR_BUF.clear();
        GL11.glGetFloat(GL11.GL_FOG_COLOR, FOG_COLOR_BUF);
        fogR = FOG_COLOR_BUF.get(0); fogG = FOG_COLOR_BUF.get(1);
        fogB = FOG_COLOR_BUF.get(2); fogA = FOG_COLOR_BUF.get(3);
    }

    public static float fogR() { ensureFogColor(); return fogR; }
    public static float fogG() { ensureFogColor(); return fogG; }
    public static float fogB() { ensureFogColor(); return fogB; }
    public static float fogA() { ensureFogColor(); return fogA; }

    public static int fogMode() {
        if (!fogModeValid) { fogModeValid = true; fogMode = GL11.glGetInteger(GL11.GL_FOG_MODE); }
        return fogMode;
    }

    public static boolean fogEnabled() {
        if (!fogEnabledValid) { fogEnabledValid = true; fogEnabled = GL11.glIsEnabled(GL11.GL_FOG); }
        return fogEnabled;
    }

    private static void ensureFogRange() {
        if (fogRangeValid) return;
        fogRangeValid = true;
        fogStart = GL11.glGetFloat(GL11.GL_FOG_START);
        fogEnd = GL11.glGetFloat(GL11.GL_FOG_END);
    }

    public static float fogStart() { ensureFogRange(); return fogStart; }
    public static float fogEnd() { ensureFogRange(); return fogEnd; }

    public static float fogDensity() {
        if (!fogDensityValid) { fogDensityValid = true; fogDensity = GL11.glGetFloat(GL11.GL_FOG_DENSITY); }
        return fogDensity;
    }
}
