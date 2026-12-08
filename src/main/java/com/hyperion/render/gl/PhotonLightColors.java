package com.hyperion.render.gl;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;

/**
 * Mapas por quadro no estilo Photon lidos pelo terreno/LOD no quadro seguinte:
 * cores de luz (8x1 RGBA16F: sol, lua, luz direta, ceu ambiente, SH L1 do ceu) e sombra das nuvens (512x512).
 */
public final class PhotonLightColors {

    private static final int CLOUD_RES = 512;
    private static final int COLOR_TEXELS = 8; // sol, lua, luz direta, ceu, SH L1 do ceu (4)

    private static ShaderProgram shader, cloudShader;
    private static int tex = 0, fbo = 0, cloudTex = 0, cloudFbo = 0;
    private static boolean tried = false, valid = false, cloudValid = false;

    private PhotonLightColors() {
    }

    public static void reset() {
        if (shader != null) { shader.destroy(); shader = null; }
        if (cloudShader != null) { cloudShader.destroy(); cloudShader = null; }
        if (fbo != 0) { GL30.glDeleteFramebuffers(fbo); fbo = 0; }
        if (tex != 0) { GL11.glDeleteTextures(tex); tex = 0; }
        if (cloudFbo != 0) { GL30.glDeleteFramebuffers(cloudFbo); cloudFbo = 0; }
        if (cloudTex != 0) { GL11.glDeleteTextures(cloudTex); cloudTex = 0; }
        tried = false; valid = false; cloudValid = false;
    }

    /** Liga a textura de cores na unidade pedida (cria com valores neutros se preciso). */
    public static void bind(int unit) {
        ensure();
        bindTex(unit, tex);
    }

    /** Liga o mapa de sombra das nuvens (branco = sem sombra ate o primeiro quadro). */
    public static void bindCloudShadow(int unit) {
        ensure();
        bindTex(unit, cloudTex);
    }

    /**
     * Requer o VAO do quad ligado, a LUT em lutUnit e as texturas Worley em bubblyUnit/swirleyUnit.
     * Altera FBO, viewport e programa.
     */
    public static void render(int lutUnit, int bubblyUnit, int swirleyUnit, int noiseUnit,
            float camX, float camY, float camZ, boolean clouds) {
        if (!ensure()) return;
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
        GL11.glViewport(0, 0, COLOR_TEXELS, 1);
        shader.bind();
        PhotonAtmosphere.applyUniforms(shader, lutUnit, noiseUnit);
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 6);

        if (!cloudValid) return;
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, cloudFbo);
        GL11.glViewport(0, 0, CLOUD_RES, CLOUD_RES);
        cloudShader.bind();
        PhotonAtmosphere.applyUniforms(cloudShader, lutUnit, noiseUnit);
        cloudShader.setUniform1i("u_WorleyBubbly", bubblyUnit);
        cloudShader.setUniform1i("u_WorleySwirley", swirleyUnit);
        cloudShader.setUniform3f("u_CamPos", camX, camY, camZ);
        cloudShader.setUniform1i("u_EnableClouds", clouds ? 1 : 0);
        cloudShader.setUniform3f("u_CloudShadowDir",
                ShadowRenderer.getLightDirX(), ShadowRenderer.getLightDirY(), ShadowRenderer.getLightDirZ());
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 6);
    }

    private static void bindTex(int unit, int id) {
        GL13.glActiveTexture(GL13.GL_TEXTURE0 + unit);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, id);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
    }

    private static boolean ensure() {
        if (tried) return valid;
        tried = true;
        int prevFbo = GL11.glGetInteger(GL30.GL_FRAMEBUFFER_BINDING);
        FloatBuffer prevClear = BufferUtils.createFloatBuffer(16);
        GL11.glGetFloat(GL11.GL_COLOR_CLEAR_VALUE, prevClear);

        // Valores neutros ate o primeiro quadro calculado: luz direta e ceu de dia; nuvens sem sombra.
        tex = createTex(COLOR_TEXELS, 1, GL30.GL_RGBA16F, GL11.GL_NEAREST);
        fbo = createFbo(tex, 3.0F);
        cloudTex = createTex(CLOUD_RES, CLOUD_RES, GL30.GL_R16F, GL11.GL_LINEAR);
        cloudFbo = createFbo(cloudTex, 1.0F);

        GL11.glClearColor(prevClear.get(0), prevClear.get(1), prevClear.get(2), prevClear.get(3));
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, prevFbo);

        shader = new ShaderProgram("/hyperion/shaders/post_photon.vert", "/hyperion/shaders/post_phcolors.frag");
        cloudShader = new ShaderProgram("/hyperion/shaders/post_quad.vert", "/hyperion/shaders/post_cloudshadow.frag");
        valid = fbo != 0 && shader.isValid();
        cloudValid = valid && cloudFbo != 0 && cloudShader.isValid();
        return valid;
    }

    private static int createTex(int w, int h, int intFmt, int filter) {
        int id = GL11.glGenTextures();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, id);
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, intFmt, w, h, 0, GL11.GL_RGBA, GL11.GL_FLOAT, (ByteBuffer) null);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, filter);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, filter);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        return id;
    }

    /** Cria o FBO e limpa a textura com o valor dado; retorna 0 se incompleto. */
    private static int createFbo(int texId, float clear) {
        int id = GL30.glGenFramebuffers();
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, id);
        GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, texId, 0);
        if (GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE) {
            GL30.glDeleteFramebuffers(id);
            return 0;
        }
        GL11.glClearColor(clear, clear, clear, 1.0F);
        GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
        return id;
    }
}
