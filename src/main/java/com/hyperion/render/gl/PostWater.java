package com.hyperion.render.gl;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

/**
 * Translucidos no estilo do Photon: o passe 1 do terreno grava um G-buffer proprio (cor, normal/tipo e
 * profundidade) e post_water.frag resolve refracao, agua, SSR e nevoa sobre os opacos ja compostos.
 * Requer o VAO do quad ligado em render().
 */
final class PostWater {

    private static ShaderProgram shader;
    private static boolean shaderTried = false, valid = false, drawnThisFrame = false;
    private static int w = 0, h = 0;
    private static int transFbo = 0, transColorTex = 0, transDataTex = 0, transDepthTex = 0;
    private static int outFbo = 0, outTex = 0;
    private static int backFbo = 0, backDepthTex = 0;
    /** Agua do LOD: mesmo G-buffer (cor/dados) + distancia e espessura ate o fundo (fora da projecao real). */
    private static int lodFbo = 0, lodDistTex = 0;
    private static ShaderProgram backShader;
    private static final float[] TMP = new float[16];
    private static boolean lodOk = false;
    private static final FloatBuffer VIEW_BUF = BufferUtils.createFloatBuffer(16);

    private PostWater() {
    }

    static boolean isValid() { return valid; }
    static boolean isLodValid() { return valid && lodOk; }
    static void newFrame() { drawnThisFrame = false; }
    static boolean hasFrame() { return valid && drawnThisFrame; }
    static int dataTex() { return transDataTex; }
    static int depthTex() { return transDepthTex; }

    static void reset() {
        if (shader != null) { shader.destroy(); shader = null; }
        if (backShader != null) { backShader.destroy(); backShader = null; }
        shaderTried = false;
        destroyTargets();
    }

    private static void destroyTargets() {
        if (transFbo != 0) { GL30.glDeleteFramebuffers(transFbo); transFbo = 0; }
        if (outFbo != 0) { GL30.glDeleteFramebuffers(outFbo); outFbo = 0; }
        if (backFbo != 0) { GL30.glDeleteFramebuffers(backFbo); backFbo = 0; }
        if (lodFbo != 0) { GL30.glDeleteFramebuffers(lodFbo); lodFbo = 0; }
        int[] texs = { transColorTex, transDataTex, transDepthTex, outTex, backDepthTex, lodDistTex };
        for (int t : texs) if (t != 0) GL11.glDeleteTextures(t);
        transColorTex = 0; transDataTex = 0; transDepthTex = 0; outTex = 0; backDepthTex = 0; lodDistTex = 0;
        w = 0; h = 0; valid = false; drawnThisFrame = false;
    }

    static void ensure(int width, int height) {
        if (!shaderTried) {
            shaderTried = true;
            shader = new ShaderProgram("/hyperion/shaders/post_photon.vert", "/hyperion/shaders/post_water.frag");
            backShader = new ShaderProgram("/hyperion/shaders/shadow_translucent.vert", "/hyperion/shaders/water_back.frag");
        }
        if (shader == null || !shader.isValid()) { valid = false; return; }
        if (width == w && height == h) return;

        destroyTargets();
        w = width; h = height;
        int prev = GL11.glGetInteger(GL30.GL_FRAMEBUFFER_BINDING);
        transColorTex = PostProcessRenderer.createTex(w, h, GL30.GL_RGBA16F, GL11.GL_RGBA, GL11.GL_FLOAT, GL11.GL_NEAREST);
        transDataTex = PostProcessRenderer.createTex(w, h, GL30.GL_RGBA16F, GL11.GL_RGBA, GL11.GL_FLOAT, GL11.GL_NEAREST);
        transDepthTex = PostProcessRenderer.createTex(w, h, GL14.GL_DEPTH_COMPONENT24, GL11.GL_DEPTH_COMPONENT, GL11.GL_UNSIGNED_INT, GL11.GL_NEAREST);
        transFbo = GL30.glGenFramebuffers();
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, transFbo);
        GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, transColorTex, 0);
        GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT1, GL11.GL_TEXTURE_2D, transDataTex, 0);
        GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL11.GL_TEXTURE_2D, transDepthTex, 0);
        IntBuffer bufs = BufferUtils.createIntBuffer(2);
        bufs.put(GL30.GL_COLOR_ATTACHMENT0).put(GL30.GL_COLOR_ATTACHMENT1).flip();
        GL20.glDrawBuffers(bufs);
        boolean ok = GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER) == GL30.GL_FRAMEBUFFER_COMPLETE;

        outTex = PostProcessRenderer.createTex(w, h, GL30.GL_RGBA16F, GL11.GL_RGBA, GL11.GL_FLOAT, GL11.GL_NEAREST);
        outFbo = PostProcessRenderer.createFbo(outTex);

        backDepthTex = PostProcessRenderer.createTex(w, h, GL14.GL_DEPTH_COMPONENT24, GL11.GL_DEPTH_COMPONENT, GL11.GL_UNSIGNED_INT, GL11.GL_NEAREST);
        backFbo = GL30.glGenFramebuffers();
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, backFbo);
        GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL11.GL_TEXTURE_2D, backDepthTex, 0);
        GL11.glDrawBuffer(GL11.GL_NONE);
        GL11.glReadBuffer(GL11.GL_NONE);
        ok &= GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER) == GL30.GL_FRAMEBUFFER_COMPLETE;

        lodDistTex = PostProcessRenderer.createTex(w, h, GL30.GL_RG32F, GL30.GL_RG, GL11.GL_FLOAT, GL11.GL_NEAREST);
        lodFbo = GL30.glGenFramebuffers();
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, lodFbo);
        GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, transColorTex, 0);
        GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT1, GL11.GL_TEXTURE_2D, transDataTex, 0);
        GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT2, GL11.GL_TEXTURE_2D, lodDistTex, 0);
        IntBuffer lodBufs = BufferUtils.createIntBuffer(3);
        lodBufs.put(GL30.GL_COLOR_ATTACHMENT0).put(GL30.GL_COLOR_ATTACHMENT1).put(GL30.GL_COLOR_ATTACHMENT2).flip();
        GL20.glDrawBuffers(lodBufs);
        lodOk = GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER) == GL30.GL_FRAMEBUFFER_COMPLETE;
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, prev);
        valid = ok && outFbo != 0;
    }

    /**
     * Segunda camada da agua: profundidade dos opacos copiada, sem culling; o shader descarta a superficie da
     * frente. Retorna o shader ja ligado (u_ShadowMatrix = MVP da camera) ou null.
     */
    static ShaderProgram beginBackFaces(int sceneFbo, FloatBuffer mvp) {
        if (!valid || backShader == null || !backShader.isValid()) return null;
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, sceneFbo);
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, backFbo);
        GL30.glBlitFramebuffer(0, 0, w, h, 0, 0, w, h, GL11.GL_DEPTH_BUFFER_BIT, GL11.GL_NEAREST);
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, backFbo);
        GL11.glDepthMask(true);
        GL11.glDisable(GL11.GL_CULL_FACE);
        PostProcessRenderer.bindTex(9, transDepthTex);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        backShader.bind();
        backShader.setUniformMatrix4("u_ShadowMatrix", mvp);
        backShader.setUniform1i("u_FrontDepth", 9);
        return backShader;
    }

    /** Superficies de agua do LOD: sem teste de profundidade (o shader compara com a cena); false = indisponivel. */
    static boolean beginLod() {
        if (!valid || !drawnThisFrame || !lodOk) return false;
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, lodFbo);
        GL11.glDisable(GL11.GL_DEPTH_TEST);
        GL11.glDepthMask(false);
        GL11.glDisable(GL11.GL_BLEND);
        GL11.glColorMask(true, true, true, true);
        return true;
    }

    static void endLod() {
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, transFbo);
        GL11.glEnable(GL11.GL_DEPTH_TEST);
        GL11.glDepthMask(true);
    }

    static void endBackFaces() {
        GL11.glEnable(GL11.GL_CULL_FACE);
        PostProcessRenderer.bindTex(9, 0);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
    }

    /** Liga o G-buffer translucido com a profundidade dos opacos copiada. */
    static void begin(int sceneFbo) {
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, sceneFbo);
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, transFbo);
        GL30.glBlitFramebuffer(0, 0, w, h, 0, 0, w, h, GL11.GL_DEPTH_BUFFER_BIT, GL11.GL_NEAREST);
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, transFbo);
        GL11.glColorMask(true, true, true, true);
        GL11.glClearColor(0.0F, 0.0F, 0.0F, 0.0F);
        GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
        GL11.glDepthMask(true);
        GL11.glDisable(GL11.GL_BLEND);
        // O alpha do G-buffer da agua e a visibilidade do sol: o alpha test descartaria a agua na sombra.
        GL11.glDisable(GL11.GL_ALPHA_TEST);
        drawnThisFrame = true;
    }

    /** Resolve os translucidos sobre hdrTex; retorna a textura HDR a seguir no pipeline. */
    static int render(int hdrTex, int sceneDepthTex, int handDepthTex, boolean hasHand, FloatBuffer invProj, FloatBuffer proj, FloatBuffer invView,
            FloatBuffer view, float camX, float camY, float camZ) {
        if (!valid || !drawnThisFrame) return hdrTex;
        drawnThisFrame = false;
        if (DebugView.mode() == 7) return hdrTex;
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, outFbo);
        GL11.glViewport(0, 0, w, h);
        PostProcessRenderer.bindTex(0, hdrTex);
        PostProcessRenderer.bindTex(1, sceneDepthTex);
        PostProcessRenderer.bindTex(2, transColorTex);
        PostProcessRenderer.bindTex(3, transDataTex);
        PostProcessRenderer.bindTex(4, transDepthTex);
        PostProcessRenderer.bindTex(7, handDepthTex);
        PostProcessRenderer.bindTex(8, backDepthTex);
        PostProcessRenderer.bindTex(9, lodDistTex);
        PostProcessRenderer.bindTex(10, PostProcessRenderer.sceneColorTex());
        PhotonAtmosphere.bindTextures(5, -1, -1, 6);
        shader.bind();
        shader.setUniform1i("u_HandDepth", 7);
        shader.setUniform1i("u_BackDepth", 8);
        shader.setUniform1i("u_LodWaterDist", 9);
        shader.setUniform1i("u_SceneColor", 10);
        PostProcessRenderer.bindTex(11, PostProcessRenderer.frontColorTex());
        PostProcessRenderer.bindTex(12, PostProcessRenderer.frontTdTex());
        shader.setUniform1i("u_FbFront", 11);
        shader.setUniform1i("u_FbFrontTd", 12);
        shader.setUniform1i("u_HasHand", hasHand ? 1 : 0);
        shader.setUniform1i("u_Debug", DebugView.mode());
        shader.setUniform1i("u_HdrTex", 0);
        shader.setUniform1i("u_DepthTex", 1);
        shader.setUniform1i("u_TransColor", 2);
        shader.setUniform1i("u_TransData", 3);
        shader.setUniform1i("u_TransDepth", 4);
        PhotonAtmosphere.applyUniforms(shader, 5, 6);
        TerrainRenderer.applyPostFogUniforms(shader);
        shader.setUniformMatrix4("u_InvProj", invProj);
        proj.rewind();
        shader.setUniformMatrix4("u_Proj", proj);
        shader.setUniformMatrix4("u_InvView", invView);
        view.rewind(); view.get(TMP); view.rewind();
        VIEW_BUF.clear(); VIEW_BUF.put(TMP); VIEW_BUF.flip();
        shader.setUniformMatrix4("u_View", VIEW_BUF);
        shader.setUniform3f("u_CamPos", camX, camY, camZ);
        shader.setUniform1f("u_FrameOffset", PostTemporal.frameOffset());
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 6);
        PhotonAtmosphere.unbindTextures(5, 6);
        PostProcessRenderer.bindTex(9, 0);
        PostProcessRenderer.bindTex(10, 0);
        PostProcessRenderer.bindTex(11, 0);
        PostProcessRenderer.bindTex(12, 0);
        PostProcessRenderer.bindTex(8, 0);
        PostProcessRenderer.bindTex(7, 0);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        return outTex;
    }
}
