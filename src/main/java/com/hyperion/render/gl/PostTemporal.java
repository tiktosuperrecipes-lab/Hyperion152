package com.hyperion.render.gl;

import java.nio.FloatBuffer;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

/**
 * TAA e exposicao automatica no estilo do Photon (c4_taa_exposure): historico HDR em ping-pong,
 * reprojecao pela matriz do quadro anterior e exposicao adaptada a partir de um mip de luminancia.
 * Requer o VAO do quad ligado.
 */
final class PostTemporal {

    private static final int LUM_RES = 64;
    private static final float LUM_TOP_LEVEL = 6.0F; // 64 -> 1x1

    private static ShaderProgram taaShader, lumShader, expShader;
    private static boolean shadersTried = false;
    private static int w = 0, h = 0;
    private static final int[] HIST_TEX = new int[2], HIST_FBO = new int[2];
    private static final int[] EXP_TEX = new int[2], EXP_FBO = new int[2];
    private static int lumTex = 0, lumFbo = 0;
    private static int cur = 0, frame = 0;
    private static boolean valid = false, resetHistory = true;
    private static long lastNs = 0L;

    private static boolean hasPrev = false;
    private static double prevCamX, prevCamY, prevCamZ;
    private static final float[] MV = new float[16], PROJ = new float[16], VP = new float[16];
    private static final FloatBuffer PREV_VP_BUF = BufferUtils.createFloatBuffer(16);

    private PostTemporal() {
    }

    /** Deslocamento do dither por quadro (ign do Photon com frameCounter & 63). */
    static float frameOffset() { return 5.588238F * (float) (frame & 63); }
    static int historyTex() { return HIST_TEX[cur]; }

    // Reprojecao do quadro atual para o anterior (motion blur), valida apos render().
    private static final FloatBuffer MB_VP_BUF = BufferUtils.createFloatBuffer(16);
    private static float mbDx, mbDy, mbDz, mbDt;
    private static boolean mbValid = false;
    static FloatBuffer motionPrevViewProj() { MB_VP_BUF.rewind(); return MB_VP_BUF; }
    static float motionDx() { return mbDx; }
    static float motionDy() { return mbDy; }
    static float motionDz() { return mbDz; }
    static float motionDt() { return mbDt; }
    static boolean motionValid() { return mbValid; }
    static int exposureTex() { return EXP_TEX[cur]; }

    static void reset() {
        if (taaShader != null) { taaShader.destroy(); taaShader = null; }
        if (lumShader != null) { lumShader.destroy(); lumShader = null; }
        if (expShader != null) { expShader.destroy(); expShader = null; }
        shadersTried = false;
        destroyTargets();
    }

    private static void destroyTargets() {
        for (int i = 0; i < 2; i++) {
            if (HIST_FBO[i] != 0) { GL30.glDeleteFramebuffers(HIST_FBO[i]); HIST_FBO[i] = 0; }
            if (HIST_TEX[i] != 0) { GL11.glDeleteTextures(HIST_TEX[i]); HIST_TEX[i] = 0; }
            if (EXP_FBO[i] != 0) { GL30.glDeleteFramebuffers(EXP_FBO[i]); EXP_FBO[i] = 0; }
            if (EXP_TEX[i] != 0) { GL11.glDeleteTextures(EXP_TEX[i]); EXP_TEX[i] = 0; }
        }
        if (lumFbo != 0) { GL30.glDeleteFramebuffers(lumFbo); lumFbo = 0; }
        if (lumTex != 0) { GL11.glDeleteTextures(lumTex); lumTex = 0; }
        w = 0; h = 0; valid = false; resetHistory = true; hasPrev = false;
    }

    static boolean ensure(int width, int height) {
        if (!shadersTried) {
            shadersTried = true;
            taaShader = new ShaderProgram("/hyperion/shaders/post_quad.vert", "/hyperion/shaders/post_taa.frag");
            lumShader = new ShaderProgram("/hyperion/shaders/post_quad.vert", "/hyperion/shaders/post_lum.frag");
            expShader = new ShaderProgram("/hyperion/shaders/post_quad.vert", "/hyperion/shaders/post_exposure.frag");
        }
        if (!taaShader.isValid() || !lumShader.isValid() || !expShader.isValid()) return false;
        if (width == w && height == h) return valid;

        destroyTargets();
        w = width; h = height;
        int prev = GL11.glGetInteger(GL30.GL_FRAMEBUFFER_BINDING);
        boolean ok = true;
        for (int i = 0; i < 2; i++) {
            HIST_TEX[i] = PostProcessRenderer.createTex(w, h, GL30.GL_RGBA16F, GL11.GL_RGBA, GL11.GL_FLOAT, GL11.GL_LINEAR);
            HIST_FBO[i] = PostProcessRenderer.createFbo(HIST_TEX[i]);
            EXP_TEX[i] = PostProcessRenderer.createTex(1, 1, GL30.GL_R32F, GL11.GL_RED, GL11.GL_FLOAT, GL11.GL_NEAREST);
            EXP_FBO[i] = PostProcessRenderer.createFbo(EXP_TEX[i]);
            ok &= HIST_FBO[i] != 0 && EXP_FBO[i] != 0;
        }
        lumTex = PostProcessRenderer.createTex(LUM_RES, LUM_RES, GL30.GL_R16F, GL11.GL_RED, GL11.GL_FLOAT, GL11.GL_LINEAR);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, lumTex);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR_MIPMAP_LINEAR);
        GL30.glGenerateMipmap(GL11.GL_TEXTURE_2D);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        lumFbo = PostProcessRenderer.createFbo(lumTex);
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, prev);
        valid = ok && lumFbo != 0;
        return valid;
    }

    /** TAA (hdrTex -> historico atual) e exposicao. mv/proj sao as matrizes do quadro atual. */
    static void render(int hdrTex, int depthTex, int handDepthTex, boolean hasHand, int sceneTex, FloatBuffer invProj, FloatBuffer invView,
            FloatBuffer mv, FloatBuffer proj, double camX, double camY, double camZ) {
        long now = System.nanoTime();
        float dt = lastNs == 0L ? 0.0F : Math.min(1.0F, (now - lastNs) / 1.0e9F);
        boolean gap = lastNs == 0L || (now - lastNs) > 500000000L;
        lastNs = now;
        double dx = camX - prevCamX, dy = camY - prevCamY, dz = camZ - prevCamZ;
        boolean jump = dx * dx + dy * dy + dz * dz > 64.0 * 64.0;
        boolean reset = resetHistory || !hasPrev || gap || jump || DebugView.mode() == 4;

        int prev = cur;
        cur ^= 1;

        // 1. TAA
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, HIST_FBO[cur]);
        GL11.glViewport(0, 0, w, h);
        PostProcessRenderer.bindTex(0, hdrTex);
        PostProcessRenderer.bindTex(1, depthTex);
        PostProcessRenderer.bindTex(2, sceneTex);
        PostProcessRenderer.bindTex(3, HIST_TEX[prev]);
        PostProcessRenderer.bindTex(4, handDepthTex);
        taaShader.bind();
        taaShader.setUniform1i("u_Current", 0);
        taaShader.setUniform1i("u_DepthTex", 1);
        taaShader.setUniform1i("u_SceneTex", 2);
        taaShader.setUniform1i("u_History", 3);
        taaShader.setUniform1i("u_HandDepth", 4);
        taaShader.setUniform1i("u_HasHand", hasHand ? 1 : 0);
        taaShader.setUniformMatrix4("u_InvProj", invProj);
        taaShader.setUniformMatrix4("u_InvView", invView);
        PREV_VP_BUF.rewind();
        taaShader.setUniformMatrix4("u_PrevViewProj", PREV_VP_BUF);
        taaShader.setUniform3f("u_CamDelta", (float) dx, (float) dy, (float) dz);
        taaShader.setUniform1i("u_Reset", reset ? 1 : 0);
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 6);

        // 2. Luminancia (64x64 + mips) e exposicao (1x1, adaptacao temporal)
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, lumFbo);
        GL11.glViewport(0, 0, LUM_RES, LUM_RES);
        PostProcessRenderer.bindTex(0, HIST_TEX[cur]);
        lumShader.bind();
        lumShader.setUniform1i("u_Src", 0);
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 6);
        PostProcessRenderer.bindTex(0, lumTex);
        GL30.glGenerateMipmap(GL11.GL_TEXTURE_2D);

        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, EXP_FBO[cur]);
        GL11.glViewport(0, 0, 1, 1);
        PostProcessRenderer.bindTex(1, EXP_TEX[prev]);
        expShader.bind();
        expShader.setUniform1i("u_Lum", 0);
        expShader.setUniform1i("u_PrevExposure", 1);
        expShader.setUniform1f("u_Dt", dt);
        expShader.setUniform1f("u_LumTopLevel", LUM_TOP_LEVEL);
        expShader.setUniform1i("u_Reset", (resetHistory || gap) ? 1 : 0);
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 6);

        PREV_VP_BUF.rewind();
        MB_VP_BUF.clear(); MB_VP_BUF.put(PREV_VP_BUF); MB_VP_BUF.flip();
        PREV_VP_BUF.rewind();
        mbDx = (float) dx; mbDy = (float) dy; mbDz = (float) dz; mbDt = dt;
        mbValid = !reset;

        // Guarda a matriz deste quadro para a reprojecao do proximo.
        mv.rewind(); mv.get(MV); mv.rewind();
        proj.rewind(); proj.get(PROJ); proj.rewind();
        for (int c = 0; c < 4; c++) {
            for (int r = 0; r < 4; r++) {
                float s = 0.0F;
                for (int k = 0; k < 4; k++) s += PROJ[k * 4 + r] * MV[c * 4 + k];
                VP[c * 4 + r] = s;
            }
        }
        PREV_VP_BUF.clear(); PREV_VP_BUF.put(VP); PREV_VP_BUF.flip();
        prevCamX = camX; prevCamY = camY; prevCamZ = camZ;
        hasPrev = true;
        resetHistory = false;
        frame++;
    }
}
