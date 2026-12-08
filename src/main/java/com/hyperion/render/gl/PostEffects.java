package com.hyperion.render.gl;

import java.nio.FloatBuffer;
import com.hyperion.core.HyperionConfig;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

/**
 * Efeitos de camera do Photon depois do TAA (o historico fica intacto): motion blur por reprojecao e
 * profundidade de campo com foco suavizado. Desligados nao custam nada. Requer o VAO do quad ligado.
 */
final class PostEffects {

    private static final float FOCUS_HALF_LIFE = 0.12F;

    private static ShaderProgram mbShader, focusShader, dofShader;
    private static boolean tried = false;
    private static int w = 0, h = 0;
    private static int texA, fboA, texB, fboB;
    private static final int[] FOCUS_TEX = new int[2], FOCUS_FBO = new int[2];
    private static int focusCur = 0;
    private static boolean focusValid = false;
    private static long lastNs = 0L;

    private PostEffects() {
    }

    static void reset() {
        if (mbShader != null) { mbShader.destroy(); mbShader = null; }
        if (focusShader != null) { focusShader.destroy(); focusShader = null; }
        if (dofShader != null) { dofShader.destroy(); dofShader = null; }
        tried = false;
        destroyTargets();
    }

    private static void destroyTargets() {
        if (fboA != 0) { GL30.glDeleteFramebuffers(fboA); fboA = 0; }
        if (texA != 0) { GL11.glDeleteTextures(texA); texA = 0; }
        if (fboB != 0) { GL30.glDeleteFramebuffers(fboB); fboB = 0; }
        if (texB != 0) { GL11.glDeleteTextures(texB); texB = 0; }
        for (int i = 0; i < 2; i++) {
            if (FOCUS_FBO[i] != 0) { GL30.glDeleteFramebuffers(FOCUS_FBO[i]); FOCUS_FBO[i] = 0; }
            if (FOCUS_TEX[i] != 0) { GL11.glDeleteTextures(FOCUS_TEX[i]); FOCUS_TEX[i] = 0; }
        }
        w = 0; h = 0; focusValid = false;
    }

    private static boolean ensure(int width, int height) {
        if (!tried) {
            tried = true;
            mbShader = new ShaderProgram("/hyperion/shaders/post_quad.vert", "/hyperion/shaders/post_motion_blur.frag");
            focusShader = new ShaderProgram("/hyperion/shaders/post_quad.vert", "/hyperion/shaders/post_dof_focus.frag");
            dofShader = new ShaderProgram("/hyperion/shaders/post_quad.vert", "/hyperion/shaders/post_dof.frag");
        }
        if (width == w && height == h && fboA != 0) return true;
        destroyTargets();
        w = width; h = height;
        int prev = GL11.glGetInteger(GL30.GL_FRAMEBUFFER_BINDING);
        texA = PostProcessRenderer.createTex(w, h, GL30.GL_RGBA16F, GL11.GL_RGBA, GL11.GL_FLOAT, GL11.GL_LINEAR);
        fboA = PostProcessRenderer.createFbo(texA);
        texB = PostProcessRenderer.createTex(w, h, GL30.GL_RGBA16F, GL11.GL_RGBA, GL11.GL_FLOAT, GL11.GL_LINEAR);
        fboB = PostProcessRenderer.createFbo(texB);
        for (int i = 0; i < 2; i++) {
            FOCUS_TEX[i] = PostProcessRenderer.createTex(1, 1, GL30.GL_R32F, GL11.GL_RED, GL11.GL_FLOAT, GL11.GL_NEAREST);
            FOCUS_FBO[i] = PostProcessRenderer.createFbo(FOCUS_TEX[i]);
        }
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, prev);
        boolean ok = fboA != 0 && fboB != 0 && FOCUS_FBO[0] != 0 && FOCUS_FBO[1] != 0;
        if (!ok) destroyTargets();
        return ok;
    }

    /** Devolve a textura HDR a usar no bloom/tonemap (src quando tudo esta desligado). */
    static int render(int src, int depthTex, int sceneTex, int handDepthTex, boolean hasHand,
            FloatBuffer invProj, FloatBuffer invView, int width, int height) {
        boolean mb = HyperionConfig.enableMotionBlur && PostTemporal.motionValid();
        boolean dof = HyperionConfig.enableDof;
        if (!dof) focusValid = false;
        if (!mb && !dof) return src;
        if (!ensure(width, height)) return src;
        mb &= mbShader.isValid();
        dof &= focusShader.isValid() && dofShader.isValid();
        int cur = src;

        if (mb) {
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fboA);
            GL11.glViewport(0, 0, w, h);
            PostProcessRenderer.bindTex(0, src);
            PostProcessRenderer.bindTex(1, depthTex);
            PostProcessRenderer.bindTex(2, sceneTex);
            PostProcessRenderer.bindTex(3, handDepthTex);
            mbShader.bind();
            mbShader.setUniform1i("u_Src", 0);
            mbShader.setUniform1i("u_DepthTex", 1);
            mbShader.setUniform1i("u_SceneTex", 2);
            mbShader.setUniform1i("u_HandDepth", 3);
            mbShader.setUniform1i("u_HasHand", hasHand ? 1 : 0);
            mbShader.setUniformMatrix4("u_InvProj", invProj);
            mbShader.setUniformMatrix4("u_InvView", invView);
            mbShader.setUniformMatrix4("u_PrevViewProj", PostTemporal.motionPrevViewProj());
            mbShader.setUniform3f("u_CamDelta", PostTemporal.motionDx(), PostTemporal.motionDy(), PostTemporal.motionDz());
            mbShader.setUniform1f("u_Strength", HyperionConfig.motionBlurStrength / 100.0F);
            mbShader.setUniform1f("u_FrameOffset", PostTemporal.frameOffset());
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 6);
            cur = texA;
        }

        if (dof) {
            long now = System.nanoTime();
            float dt = lastNs == 0L ? 0.0F : Math.min(1.0F, (now - lastNs) / 1.0e9F);
            lastNs = now;
            int prevFocus = focusCur;
            focusCur ^= 1;
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, FOCUS_FBO[focusCur]);
            GL11.glViewport(0, 0, 1, 1);
            PostProcessRenderer.bindTex(0, depthTex);
            PostProcessRenderer.bindTex(1, FOCUS_TEX[prevFocus]);
            focusShader.bind();
            focusShader.setUniform1i("u_DepthTex", 0);
            focusShader.setUniform1i("u_PrevFocus", 1);
            focusShader.setUniformMatrix4("u_InvProj", invProj);
            focusShader.setUniform1f("u_Blend", 1.0F - (float) Math.pow(0.5D, dt / FOCUS_HALF_LIFE));
            focusShader.setUniform1i("u_Reset", focusValid ? 0 : 1);
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 6);
            focusValid = true;

            int outFbo = cur == texA ? fboB : fboA;
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, outFbo);
            GL11.glViewport(0, 0, w, h);
            PostProcessRenderer.bindTex(0, cur);
            PostProcessRenderer.bindTex(1, depthTex);
            PostProcessRenderer.bindTex(2, FOCUS_TEX[focusCur]);
            PostProcessRenderer.bindTex(3, handDepthTex);
            dofShader.bind();
            dofShader.setUniform1i("u_Src", 0);
            dofShader.setUniform1i("u_DepthTex", 1);
            dofShader.setUniform1i("u_Focus", 2);
            dofShader.setUniform1i("u_HandDepth", 3);
            dofShader.setUniform1i("u_HasHand", hasHand ? 1 : 0);
            dofShader.setUniformMatrix4("u_InvProj", invProj);
            dofShader.setUniform1f("u_Strength", 0.0015F * HyperionConfig.dofStrength);
            dofShader.setUniform1f("u_FrameOffset", PostTemporal.frameOffset());
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 6);
            cur = outFbo == fboA ? texA : texB;
        }
        return cur;
    }
}
