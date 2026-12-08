package com.hyperion.render.gl;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL30;

/**
 * Bloom do Photon (c5..c18): 6 niveis de downsample (1/2 .. 1/64), gaussiana binomial de 9 taps em cada
 * nivel e upsample progressivo com mistura dst*(1-w) + src*w. Resultado no nivel 0 (meia resolucao).
 * Requer o VAO do quad ligado.
 */
final class PostBloom {

    private static final int LEVELS = 6;
    private static final int GL_CONSTANT_ALPHA = 0x8003;           // ausentes no GL14 do LWJGL 2
    private static final int GL_ONE_MINUS_CONSTANT_ALPHA = 0x8004;
    private static final float SPREAD = 1.0F;
    private static final float SRC_WEIGHT = 0.25F + (0.90F - 0.25F) * 0.5F * SPREAD;

    private static ShaderProgram downShader, blurShader, upShader;
    private static boolean shadersTried = false, valid = false;
    private static int w = 0, h = 0;
    private static final int[] TEX = new int[LEVELS], FBO = new int[LEVELS];
    private static final int[] TMP_TEX = new int[LEVELS], TMP_FBO = new int[LEVELS];
    private static final int[] LW = new int[LEVELS], LH = new int[LEVELS];

    private PostBloom() {
    }

    static int resultTex() { return TEX[0]; }

    static void reset() {
        if (downShader != null) { downShader.destroy(); downShader = null; }
        if (blurShader != null) { blurShader.destroy(); blurShader = null; }
        if (upShader != null) { upShader.destroy(); upShader = null; }
        shadersTried = false;
        destroyTargets();
    }

    private static void destroyTargets() {
        for (int i = 0; i < LEVELS; i++) {
            if (FBO[i] != 0) { GL30.glDeleteFramebuffers(FBO[i]); FBO[i] = 0; }
            if (TEX[i] != 0) { GL11.glDeleteTextures(TEX[i]); TEX[i] = 0; }
            if (TMP_FBO[i] != 0) { GL30.glDeleteFramebuffers(TMP_FBO[i]); TMP_FBO[i] = 0; }
            if (TMP_TEX[i] != 0) { GL11.glDeleteTextures(TMP_TEX[i]); TMP_TEX[i] = 0; }
        }
        w = 0; h = 0; valid = false;
    }

    static boolean ensure(int width, int height) {
        if (!shadersTried) {
            shadersTried = true;
            downShader = new ShaderProgram("/hyperion/shaders/post_quad.vert", "/hyperion/shaders/post_bloom_down.frag");
            blurShader = new ShaderProgram("/hyperion/shaders/post_quad.vert", "/hyperion/shaders/post_bloom_blur.frag");
            upShader = new ShaderProgram("/hyperion/shaders/post_quad.vert", "/hyperion/shaders/post_bloom_up.frag");
        }
        if (!downShader.isValid() || !blurShader.isValid() || !upShader.isValid()) return false;
        if (width == w && height == h) return valid;

        destroyTargets();
        w = width; h = height;
        int prev = GL11.glGetInteger(GL30.GL_FRAMEBUFFER_BINDING);
        boolean ok = true;
        for (int i = 0; i < LEVELS; i++) {
            LW[i] = Math.max(1, w >> (i + 1));
            LH[i] = Math.max(1, h >> (i + 1));
            TEX[i] = PostProcessRenderer.createTex(LW[i], LH[i], GL30.GL_R11F_G11F_B10F, GL11.GL_RGB, GL11.GL_FLOAT, GL11.GL_LINEAR);
            FBO[i] = PostProcessRenderer.createFbo(TEX[i]);
            TMP_TEX[i] = PostProcessRenderer.createTex(LW[i], LH[i], GL30.GL_R11F_G11F_B10F, GL11.GL_RGB, GL11.GL_FLOAT, GL11.GL_LINEAR);
            TMP_FBO[i] = PostProcessRenderer.createFbo(TMP_TEX[i]);
            ok &= FBO[i] != 0 && TMP_FBO[i] != 0;
        }
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, prev);
        valid = ok;
        return valid;
    }

    static void render(int srcTex) {
        downShader.bind();
        downShader.setUniform1i("u_Src", 0);
        for (int i = 0; i < LEVELS; i++) {
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, FBO[i]);
            GL11.glViewport(0, 0, LW[i], LH[i]);
            PostProcessRenderer.bindTex(0, i == 0 ? srcTex : TEX[i - 1]);
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 6);
        }

        blurShader.bind();
        blurShader.setUniform1i("u_Src", 0);
        for (int i = 0; i < LEVELS; i++) {
            GL11.glViewport(0, 0, LW[i], LH[i]);
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, TMP_FBO[i]);
            PostProcessRenderer.bindTex(0, TEX[i]);
            blurShader.setUniform2f("u_Dir", 1.0F, 0.0F);
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 6);
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, FBO[i]);
            PostProcessRenderer.bindTex(0, TMP_TEX[i]);
            blurShader.setUniform2f("u_Dir", 0.0F, 1.0F);
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 6);
        }

        upShader.bind();
        upShader.setUniform1i("u_Src", 0);
        GL11.glEnable(GL11.GL_BLEND);
        GL14.glBlendColor(0.0F, 0.0F, 0.0F, SRC_WEIGHT);
        GL11.glBlendFunc(GL_CONSTANT_ALPHA, GL_ONE_MINUS_CONSTANT_ALPHA);
        for (int i = LEVELS - 2; i >= 0; i--) {
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, FBO[i]);
            GL11.glViewport(0, 0, LW[i], LH[i]);
            PostProcessRenderer.bindTex(0, TEX[i + 1]);
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 6);
        }
        GL11.glDisable(GL11.GL_BLEND);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
    }
}
