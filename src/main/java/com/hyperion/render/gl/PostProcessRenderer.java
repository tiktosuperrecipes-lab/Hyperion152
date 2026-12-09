package com.hyperion.render.gl;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import com.hyperion.core.HyperionConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.EntityLiving;
import net.minecraft.world.World;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

public final class PostProcessRenderer {

    private static int curW = 0, curH = 0;
    private static int sceneFbo = 0, sceneColorTex = 0, sceneDepthTex = 0;
    private static int sceneCovTex = 0; // cobertura dos translucidos fallback (blocos de mod) sobre o ceu
    // Fallback translucido na frente da agua/gelo: cor pre-multiplicada; (transmitancia, distancia ponderada).
    private static int frontColorTex = 0, frontTdTex = 0;
    private static boolean alphaTestWasOn = false;
    private static boolean fbCovBound = false;
    private static int worldDepthFbo = 0, worldDepthTex = 0; // profundidade do mundo antes da mao
    private static boolean handCaptured = false;
    private static int envFbo = 0, envCloudTex = 0, envAoTex = 0;
    private static int hdrFbo = 0, hdrTex = 0;
    private static int ldrFbo = 0, ldrTex = 0;
    private static int quadVao = 0, quadVbo = 0;

    private static ShaderProgram envShader, compositeShader, finalShader, fxaaShader;
    private static boolean shadersTried = false;
    private static boolean fboTried = false, fboValid = false;

    private static int savedPrevFbo = 0;
    private static boolean activeThisFrame = false;
    private static boolean compositeDoneThisFrame = false;

    private static final float[] TMP_M = new float[16];
    private static final float[] INV_M = new float[16];
    private static final FloatBuffer INV_MV_BUF = BufferUtils.createFloatBuffer(16);
    private static final FloatBuffer INV_PROJ_BUF = BufferUtils.createFloatBuffer(16);

    private PostProcessRenderer() {
    }

    public static void reset() {
        destroyFbos();
        if (quadVbo != 0) { GL15.glDeleteBuffers(quadVbo); quadVbo = 0; }
        if (quadVao != 0) { GL30.glDeleteVertexArrays(quadVao); quadVao = 0; }
        if (envShader != null) { envShader.destroy(); envShader = null; }
        if (compositeShader != null) { compositeShader.destroy(); compositeShader = null; }
        if (finalShader != null) { finalShader.destroy(); finalShader = null; }
        if (fxaaShader != null) { fxaaShader.destroy(); fxaaShader = null; }
        PostTemporal.reset();
        PostBloom.reset();
        PostEffects.reset();
        PostWater.reset();
        EntityShading.reset();
        PhotonAtmosphere.reset();
        PhotonLightColors.reset();
        shadersTried = false; fboTried = false; fboValid = false;
        activeThisFrame = false; compositeDoneThisFrame = false;
    }

    /** Cor da cena (alpha < 0 = distancia do LOD opaco). */
    static int sceneColorTex() {
        return sceneColorTex;
    }

    public static boolean isReady() {
        return HyperionConfig.enableGlRenderer && HyperionConfig.enableShaders && fboValid
                && envShader != null && envShader.isValid()
                && compositeShader != null && compositeShader.isValid()
                && finalShader != null && finalShader.isValid()
                && fxaaShader != null && fxaaShader.isValid();
    }

    public static void beginWorldRender() {
        activeThisFrame = false;
        compositeDoneThisFrame = false;
        handCaptured = false;
        PostWater.newFrame();
        PhotonAtmosphere.endFrame();
        if (!HyperionConfig.enableGlRenderer || !HyperionConfig.enableShaders || !GlCapabilities.isGl33Supported()) {
            return;
        }
        Minecraft mc = Minecraft.getMinecraft();
        if (mc == null || mc.displayWidth <= 0 || mc.displayHeight <= 0) return;
        if (!ensureResources(mc.displayWidth, mc.displayHeight)) return;

        savedPrevFbo = GL11.glGetInteger(GL30.GL_FRAMEBUFFER_BINDING);
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, sceneFbo);
        if (sceneCovTex != 0) {
            IntBuffer bufs4 = BufferUtils.createIntBuffer(4);
            bufs4.put(GL11.GL_NONE).put(GL30.GL_COLOR_ATTACHMENT1).put(GL30.GL_COLOR_ATTACHMENT2).put(GL30.GL_COLOR_ATTACHMENT3).flip();
            GL20.glDrawBuffers(bufs4);
            FloatBuffer zero = BufferUtils.createFloatBuffer(4);
            GL30.glClearBuffer(GL11.GL_COLOR, 1, zero);
            GL30.glClearBuffer(GL11.GL_COLOR, 2, zero);
            FloatBuffer td = BufferUtils.createFloatBuffer(4);
            td.put(1.0F).put(0.0F).put(0.0F).put(0.0F).flip();
            GL30.glClearBuffer(GL11.GL_COLOR, 3, td);
            GL11.glDrawBuffer(GL30.GL_COLOR_ATTACHMENT0);
        }
        activeThisFrame = true;
        PhotonAtmosphere.beginFrame(mc);
    }

    public static void endWorldRender(float partialTicks) {
        if (!activeThisFrame || compositeDoneThisFrame) return;
        compositeDoneThisFrame = true;
        activeThisFrame = false;
        boolean photon = PhotonAtmosphere.isActive();
        PhotonAtmosphere.endFrame();

        Minecraft mc = Minecraft.getMinecraft();
        World world = mc != null ? mc.theWorld : null;
        EntityLiving viewer = mc != null ? mc.renderViewEntity : null;
        if (mc != null) DebugView.poll(mc);
        if (mc == null || world == null || viewer == null || !isReady()) {
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, savedPrevFbo);
            return;
        }

        double camX = viewer.lastTickPosX + (viewer.posX - viewer.lastTickPosX) * partialTicks;
        double camY = viewer.lastTickPosY + (viewer.posY - viewer.lastTickPosY) * partialTicks;
        double camZ = viewer.lastTickPosZ + (viewer.posZ - viewer.lastTickPosZ) * partialTicks;
        // Com a mao desenhada, a profundidade da cena so tem a mao; a do mundo foi copiada antes.
        int worldDepth = handCaptured ? worldDepthTex : sceneDepthTex;
        int handDepth = handCaptured ? sceneDepthTex : 0;
        boolean hasHand = handCaptured;
        handCaptured = false;

        FloatBuffer mvBuf = TerrainRenderer.getModelViewBuf();
        FloatBuffer prBuf = TerrainRenderer.getProjBuf();
        mvBuf.rewind(); mvBuf.get(TMP_M); mvBuf.rewind();
        invert4x4(TMP_M, INV_M);
        INV_MV_BUF.clear(); INV_MV_BUF.put(INV_M); INV_MV_BUF.flip();

        prBuf.rewind(); prBuf.get(TMP_M); prBuf.rewind();
        invert4x4(TMP_M, INV_M);
        INV_PROJ_BUF.clear(); INV_PROJ_BUF.put(INV_M); INV_PROJ_BUF.flip();

        PhotonAtmosphere.update(mc, world, viewer, partialTicks);
        int hw = Math.max(1, curW >> 1), hh = Math.max(1, curH >> 1);

        GL11.glDisable(GL11.GL_DEPTH_TEST);
        GL11.glDepthMask(false);
        GL11.glDisable(GL11.GL_BLEND);
        GL11.glDisable(GL11.GL_CULL_FACE);
        GL11.glDisable(GL11.GL_ALPHA_TEST);
        GL30.glBindVertexArray(quadVao);

        // 0. Cores de luz do quadro (lidas pelo terreno/LOD)
        PhotonAtmosphere.bindTextures(2, 3, 4, 5);
        PhotonLightColors.render(2, 3, 4, 5, (float) camX, (float) camY, (float) camZ, photon);

        // 1. Half-res: SSAO + Nuvens Volumetricas
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, envFbo);
        GL11.glViewport(0, 0, hw, hh);
        bindTex(0, worldDepth);
        bindTex(1, sceneColorTex);
        envShader.bind();
        envShader.setUniform1i("u_DepthTex", 0);
        envShader.setUniform1i("u_SceneTex", 1);
        envShader.setUniform1i("u_WorleyBubbly", 3);
        envShader.setUniform1i("u_WorleySwirley", 4);
        PhotonAtmosphere.applyUniforms(envShader, 2, 5);
        envShader.setUniformMatrix4("u_InvProj", INV_PROJ_BUF);
        prBuf.rewind();
        envShader.setUniformMatrix4("u_Proj", prBuf);
        envShader.setUniformMatrix4("u_InvView", INV_MV_BUF);
        envShader.setUniform3f("u_CamPos", (float) camX, (float) camY, (float) camZ);
        envShader.setUniform1i("u_EnableClouds", photon || PhotonAtmosphere.isUnderwaterSky() ? 1 : 0);
        envShader.setUniform2f("u_TexelSize", 1.0F / (float) hw, 1.0F / (float) hh);
        envShader.setUniform1f("u_FrameOffset", PostTemporal.frameOffset());
        boolean vl = photon && HyperionConfig.enableVolumetricLight && TerrainRenderer.isShadowReadyThisFrame() && ShadowRenderer.hasDepthTex();
        if (vl) {
            ShadowRenderer.bindOpaqueShadow(6);
            PhotonLightColors.bindCloudShadow(7);
            envShader.setUniformMatrix4("u_VlShadowMatrix", ShadowRenderer.getShadowMatrix());
        }
        envShader.setUniform1i("u_VlShadow", 6);
        envShader.setUniform1i("u_VlCloudShadow", 7);
        envShader.setUniform3f("u_VlLightDir",
                ShadowRenderer.getLightDirX(), ShadowRenderer.getLightDirY(), ShadowRenderer.getLightDirZ());
        envShader.setUniform1i("u_VlActive", vl ? 1 : 0);
        envShader.setUniform1f("u_VlSkyDist", PhotonAtmosphere.getFarDist());
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 6);
        bindTex(7, 0);

        // 2. Composite (ceu, nuvens, nevoa) em HDR linear
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, hdrFbo);
        GL11.glViewport(0, 0, curW, curH);
        bindTex(0, sceneColorTex);
        bindTex(1, worldDepth);
        bindTex(2, envCloudTex);
        bindTex(3, envAoTex);
        bindTex(4, handDepth);
        bindTex(9, PostWater.hasFrame() ? PostWater.dataTex() : 0);
        bindTex(10, PostWater.hasFrame() ? PostWater.depthTex() : 0);
        bindTex(11, sceneCovTex);
        PhotonAtmosphere.bindTextures(5, -1, -1, 6);

        compositeShader.bind();
        compositeShader.setUniform1i("u_FbCovTex", 11);
        compositeShader.setUniform1i("u_SceneTex", 0);
        compositeShader.setUniform1i("u_DepthTex", 1);
        compositeShader.setUniform1i("u_CloudTex", 2);
        compositeShader.setUniform1i("u_AoTex", 3);
        compositeShader.setUniform1i("u_HandDepth", 4);
        compositeShader.setUniform1i("u_TransData", 9);
        compositeShader.setUniform1i("u_TransDepth", 10);
        compositeShader.setUniform1i("u_HasTrans", PostWater.hasFrame() ? 1 : 0);
        compositeShader.setUniform1i("u_HasHand", hasHand ? 1 : 0);
        PhotonAtmosphere.applyUniforms(compositeShader, 5, 6);
        compositeShader.setUniformMatrix4("u_InvProj", INV_PROJ_BUF);
        compositeShader.setUniformMatrix4("u_InvView", INV_MV_BUF);
        compositeShader.setUniform3f("u_CamPos", (float) camX, (float) camY, (float) camZ);
        compositeShader.setUniform1i("u_PhotonActive", photon ? 1 : 0);
        compositeShader.setUniform1i("u_Debug", DebugView.mode());
        compositeShader.setUniform1i("u_VlActive", vl ? 1 : 0);
        compositeShader.setUniform1f("u_FarDist", PhotonAtmosphere.getFarDist());
        compositeShader.setUniform2f("u_EnvTexel", 1.0F / (float) hw, 1.0F / (float) hh);
        compositeShader.setUniform1f("u_FrameOffset", PostTemporal.frameOffset());
        compositeShader.setUniform1i("u_SkyExtras", HyperionConfig.enableSkyExtras ? 1 : 0);
        TerrainRenderer.applyPostFogUniforms(compositeShader);
        compositeShader.setUniform1i("u_Dimension", world.provider != null ? world.provider.dimensionId : 0);
        compositeShader.setUniformMatrix4("u_Proj", prBuf);
        compositeShader.setUniformMatrix4("u_View", mvBuf);
        compositeShader.setUniform3f("u_LightDir",
                ShadowRenderer.getLightDirX(), ShadowRenderer.getLightDirY(), ShadowRenderer.getLightDirZ());
        boolean shadowOk = TerrainRenderer.isShadowReadyThisFrame();
        compositeShader.setUniform1i("u_ShadowValid", shadowOk ? 1 : 0);
        compositeShader.setUniform1f("u_ShadowDist", ShadowRenderer.getShadowDistance());
        if (shadowOk) compositeShader.setUniformMatrix4("u_ShadowMatrix", ShadowRenderer.getShadowMatrix());
        prBuf.rewind(); mvBuf.rewind();
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 6);
        bindTex(11, 0);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        PhotonAtmosphere.unbindTextures(5, 6);

        // 3. TAA + exposicao automatica, 4. bloom
        // 2b. Translucidos (agua: refracao, SSR, absorcao) sobre os opacos compostos
        int hdrIn = PostWater.render(hdrTex, worldDepth, handDepth, hasHand, INV_PROJ_BUF, prBuf, INV_MV_BUF, mvBuf,
                (float) camX, (float) camY, (float) camZ);
        PostTemporal.render(hdrIn, worldDepth, handDepth, hasHand, sceneColorTex, INV_PROJ_BUF, INV_MV_BUF, mvBuf, prBuf, camX, camY, camZ);
        int fxTex = PostEffects.render(PostTemporal.historyTex(), worldDepth, sceneColorTex, handDepth, hasHand,
                INV_PROJ_BUF, INV_MV_BUF, curW, curH);
        PostBloom.render(fxTex);

        // 5. Bloom + exposicao + tonemap (LDR, luma no alpha) e 6. FXAA no FBO alvo (tela)
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, ldrFbo);
        GL11.glViewport(0, 0, curW, curH);
        bindTex(0, fxTex);
        bindTex(1, PostBloom.resultTex());
        bindTex(2, PostTemporal.exposureTex());
        finalShader.bind();
        finalShader.setUniform1i("u_Hdr", 0);
        finalShader.setUniform1i("u_Bloom", 1);
        finalShader.setUniform1i("u_Exposure", 2);
        finalShader.setUniform1f("u_FrameOffset", PostTemporal.frameOffset());
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 6);

        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, savedPrevFbo);
        bindTex(0, ldrTex);
        fxaaShader.bind();
        fxaaShader.setUniform1i("u_Ldr", 0);
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 6);

        GL20.glUseProgram(0);
        GL30.glBindVertexArray(0);
        PhotonAtmosphere.unbindTextures(2, 6);
        for (int u = 4; u >= 0; u--) {
            GL13.glActiveTexture(GL13.GL_TEXTURE0 + u);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        }
        GL11.glDepthMask(true);
        GL11.glEnable(GL11.GL_DEPTH_TEST);
        GL11.glEnable(GL11.GL_CULL_FACE);
        GL11.glEnable(GL11.GL_ALPHA_TEST);
        GL11.glColor4f(1.0F, 1.0F, 1.0F, 1.0F);
    }

    public static boolean isActiveThisFrame() { return activeThisFrame && fboValid; }

    /** FBO do mundo ligado neste quadro (cena), ou -1 se desconhecido. */
    static int worldTargetFbo() { return activeThisFrame ? sceneFbo : -1; }

    /** Antes da mao (glClear de profundidade): guarda a profundidade do mundo; a mao vai para a cena. */
    public static void beforeHand() {
        if (!activeThisFrame || !fboValid || worldDepthFbo == 0) return;
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, sceneFbo);
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, worldDepthFbo);
        GL30.glBlitFramebuffer(0, 0, curW, curH, 0, 0, curW, curH, GL11.GL_DEPTH_BUFFER_BIT, GL11.GL_NEAREST);
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, sceneFbo);
        handCaptured = true;
    }

    /** Liga o G-buffer translucido (passe 1 do terreno); false = desenhar direto na cena. */
    public static boolean beginTranslucentPass() {
        if (!activeThisFrame || !fboValid || !PostWater.isValid()) return false;
        PostWater.begin(sceneFbo);
        return true;
    }

    /** O passe translucido desta frame aceita agua do LOD (G-buffer da agua disponivel). */
    public static boolean canDeferLodWater() {
        return activeThisFrame && fboValid && PostWater.isLodValid();
    }

    /** Liga o G-buffer da agua para as superficies do LOD; cena (cor com distancia do LOD, profundidade real) nas unidades dadas. */
    public static boolean beginLodWaterPass(int sceneColorUnit, int sceneDepthUnit) {
        if (!activeThisFrame || !fboValid || !PostWater.beginLod()) return false;
        bindTex(sceneColorUnit, sceneColorTex);
        bindTex(sceneDepthUnit, sceneDepthTex);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        return true;
    }

    public static void endLodWaterPass(int sceneColorUnit, int sceneDepthUnit) {
        bindTex(sceneColorUnit, 0);
        bindTex(sceneDepthUnit, 0);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        PostWater.endLod();
    }

    static ShaderProgram beginWaterBackFaces(FloatBuffer mvp) {
        return PostWater.beginBackFaces(sceneFbo, mvp);
    }

    /** Fallback translucido (blocos de mod): grava tambem a cobertura para o composite nao apaga-los sobre o ceu. */
    /** true = camada frontal ligada: o shader deve receber u_FbSplit = 1 e as texturas do G-buffer translucido. */
    static boolean beginFallbackCoverage() {
        if (!activeThisFrame || !fboValid || sceneCovTex == 0) return false;
        if (GL11.glGetInteger(GL30.GL_FRAMEBUFFER_BINDING) != sceneFbo) return false;
        IntBuffer bufs = BufferUtils.createIntBuffer(4);
        bufs.put(GL30.GL_COLOR_ATTACHMENT0).put(GL30.GL_COLOR_ATTACHMENT1)
            .put(GL30.GL_COLOR_ATTACHMENT2).put(GL30.GL_COLOR_ATTACHMENT3).flip();
        GL20.glDrawBuffers(bufs);
        // Fragmento da camada frontal sai com alpha 0 na cena: o alpha test fixo o descartaria (o shader ja corta).
        alphaTestWasOn = GL11.glIsEnabled(GL11.GL_ALPHA_TEST);
        GL11.glDisable(GL11.GL_ALPHA_TEST);
        fbCovBound = true;
        return PostWater.hasFrame();
    }

    static void endFallbackCoverage() {
        if (!fbCovBound) return;
        fbCovBound = false;
        GL11.glDrawBuffer(GL30.GL_COLOR_ATTACHMENT0);
        if (alphaTestWasOn) GL11.glEnable(GL11.GL_ALPHA_TEST);
    }

    static int frontColorTex() { return frontColorTex; }
    static int frontTdTex() { return frontTdTex; }

    public static void endTranslucentPass() {
        GL11.glEnable(GL11.GL_ALPHA_TEST);
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, sceneFbo);
    }

    static void bindTex(int unit, int texId) {
        GL13.glActiveTexture(GL13.GL_TEXTURE0 + unit);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, texId);
    }

    private static boolean ensureResources(int w, int h) {
        if (!shadersTried) {
            shadersTried = true;
            envShader = new ShaderProgram("/hyperion/shaders/post_photon.vert", "/hyperion/shaders/post_env.frag");
            compositeShader = new ShaderProgram("/hyperion/shaders/post_photon.vert", "/hyperion/shaders/post_composite.frag");
            finalShader = new ShaderProgram("/hyperion/shaders/post_quad.vert", "/hyperion/shaders/post_final.frag");
            fxaaShader = new ShaderProgram("/hyperion/shaders/post_quad.vert", "/hyperion/shaders/post_fxaa.frag");
        }
        if (envShader == null || !envShader.isValid() || compositeShader == null || !compositeShader.isValid()
                || finalShader == null || !finalShader.isValid() || fxaaShader == null || !fxaaShader.isValid()) {
            return false;
        }
        if (quadVao == 0) {
            float[] quad = { -1, -1, 1, -1, 1, 1, -1, -1, 1, 1, -1, 1 };
            FloatBuffer fb = BufferUtils.createFloatBuffer(quad.length);
            fb.put(quad).flip();
            quadVao = GL30.glGenVertexArrays();
            quadVbo = GL15.glGenBuffers();
            GL30.glBindVertexArray(quadVao);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, quadVbo);
            GL15.glBufferData(GL15.GL_ARRAY_BUFFER, fb, GL15.GL_STATIC_DRAW);
            GL20.glEnableVertexAttribArray(0);
            GL20.glVertexAttribPointer(0, 2, GL11.GL_FLOAT, false, 8, 0L);
            GL30.glBindVertexArray(0);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
        }
        if (!fboTried || curW != w || curH != h) {
            destroyFbos();
            fboTried = true; curW = w; curH = h;
            int prev = GL11.glGetInteger(GL30.GL_FRAMEBUFFER_BINDING);
            int hw = Math.max(1, w >> 1), hh = Math.max(1, h >> 1);

            sceneColorTex = createTex(w, h, GL30.GL_RGBA16F, GL11.GL_RGBA, GL11.GL_FLOAT, GL11.GL_LINEAR);
            sceneDepthTex = createTex(w, h, GL14.GL_DEPTH_COMPONENT24, GL11.GL_DEPTH_COMPONENT, GL11.GL_UNSIGNED_INT, GL11.GL_NEAREST);
            sceneFbo = GL30.glGenFramebuffers();
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, sceneFbo);
            GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, sceneColorTex, 0);
            GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL11.GL_TEXTURE_2D, sceneDepthTex, 0);
            sceneCovTex = createTex(w, h, GL30.GL_R16F, GL11.GL_RED, GL11.GL_FLOAT, GL11.GL_NEAREST);
            GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT1, GL11.GL_TEXTURE_2D, sceneCovTex, 0);
            frontColorTex = createTex(w, h, GL30.GL_RGBA16F, GL11.GL_RGBA, GL11.GL_FLOAT, GL11.GL_NEAREST);
            GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT2, GL11.GL_TEXTURE_2D, frontColorTex, 0);
            frontTdTex = createTex(w, h, GL30.GL_RG16F, GL30.GL_RG, GL11.GL_FLOAT, GL11.GL_NEAREST);
            GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT3, GL11.GL_TEXTURE_2D, frontTdTex, 0);
            GL11.glDrawBuffer(GL30.GL_COLOR_ATTACHMENT0);
            boolean ok1 = GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER) == GL30.GL_FRAMEBUFFER_COMPLETE;
            worldDepthTex = createTex(w, h, GL14.GL_DEPTH_COMPONENT24, GL11.GL_DEPTH_COMPONENT, GL11.GL_UNSIGNED_INT, GL11.GL_NEAREST);
            worldDepthFbo = GL30.glGenFramebuffers();
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, worldDepthFbo);
            GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL11.GL_TEXTURE_2D, worldDepthTex, 0);
            GL11.glDrawBuffer(GL11.GL_NONE);
            GL11.glReadBuffer(GL11.GL_NONE);
            if (GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE) {
                GL30.glDeleteFramebuffers(worldDepthFbo); worldDepthFbo = 0;
            }

            envCloudTex = createTex(hw, hh, GL30.GL_RGBA16F, GL11.GL_RGBA, GL11.GL_FLOAT, GL11.GL_LINEAR);
            envAoTex = createTex(hw, hh, GL11.GL_RGBA8, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, GL11.GL_LINEAR);
            envFbo = GL30.glGenFramebuffers();
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, envFbo);
            GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, envCloudTex, 0);
            GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT1, GL11.GL_TEXTURE_2D, envAoTex, 0);
            IntBuffer drawBufs = BufferUtils.createIntBuffer(2);
            drawBufs.put(GL30.GL_COLOR_ATTACHMENT0).put(GL30.GL_COLOR_ATTACHMENT1).flip();
            GL20.glDrawBuffers(drawBufs);
            boolean ok2 = GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER) == GL30.GL_FRAMEBUFFER_COMPLETE;

            hdrTex = createTex(w, h, GL30.GL_RGBA16F, GL11.GL_RGBA, GL11.GL_FLOAT, GL11.GL_NEAREST);
            hdrFbo = createFbo(hdrTex);
            ldrTex = createTex(w, h, GL11.GL_RGBA8, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, GL11.GL_LINEAR);
            ldrFbo = createFbo(ldrTex);
            boolean ok3 = hdrFbo != 0 && ldrFbo != 0;
            boolean ok4 = PostTemporal.ensure(w, h) && PostBloom.ensure(w, h);
            PostWater.ensure(w, h);

            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, prev);
            fboValid = ok1 && ok2 && ok3 && ok4;
        }
        return fboValid;
    }

    /** FBO com uma textura de cor; 0 se incompleto. Deixa o FBO criado ligado. */
    static int createFbo(int texId) {
        int id = GL30.glGenFramebuffers();
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, id);
        GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, texId, 0);
        if (GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE) {
            GL30.glDeleteFramebuffers(id);
            return 0;
        }
        return id;
    }

    static int createTex(int w, int h, int intFmt, int fmt, int type, int filter) {
        int id = GL11.glGenTextures();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, id);
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, intFmt, w, h, 0, fmt, type, (ByteBuffer) null);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, filter);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, filter);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        return id;
    }

    private static void destroyFbos() {
        if (sceneColorTex != 0) { GL11.glDeleteTextures(sceneColorTex); sceneColorTex = 0; }
        if (sceneDepthTex != 0) { GL11.glDeleteTextures(sceneDepthTex); sceneDepthTex = 0; }
        if (sceneCovTex != 0) { GL11.glDeleteTextures(sceneCovTex); sceneCovTex = 0; }
        if (frontColorTex != 0) { GL11.glDeleteTextures(frontColorTex); frontColorTex = 0; }
        if (frontTdTex != 0) { GL11.glDeleteTextures(frontTdTex); frontTdTex = 0; }
        if (worldDepthFbo != 0) { GL30.glDeleteFramebuffers(worldDepthFbo); worldDepthFbo = 0; }
        if (worldDepthTex != 0) { GL11.glDeleteTextures(worldDepthTex); worldDepthTex = 0; }
        if (sceneFbo != 0) { GL30.glDeleteFramebuffers(sceneFbo); sceneFbo = 0; }
        if (envCloudTex != 0) { GL11.glDeleteTextures(envCloudTex); envCloudTex = 0; }
        if (envAoTex != 0) { GL11.glDeleteTextures(envAoTex); envAoTex = 0; }
        if (envFbo != 0) { GL30.glDeleteFramebuffers(envFbo); envFbo = 0; }
        if (hdrTex != 0) { GL11.glDeleteTextures(hdrTex); hdrTex = 0; }
        if (hdrFbo != 0) { GL30.glDeleteFramebuffers(hdrFbo); hdrFbo = 0; }
        if (ldrTex != 0) { GL11.glDeleteTextures(ldrTex); ldrTex = 0; }
        if (ldrFbo != 0) { GL30.glDeleteFramebuffers(ldrFbo); ldrFbo = 0; }
        fboValid = false;
    }

    static void invert4x4(float[] m, float[] out) {
        float[] inv = new float[16];
        inv[0] = m[5]*m[10]*m[15] - m[5]*m[11]*m[14] - m[9]*m[6]*m[15] + m[9]*m[7]*m[14] + m[13]*m[6]*m[11] - m[13]*m[7]*m[10];
        inv[4] = -m[4]*m[10]*m[15] + m[4]*m[11]*m[14] + m[8]*m[6]*m[15] - m[8]*m[7]*m[14] - m[12]*m[6]*m[11] + m[12]*m[7]*m[10];
        inv[8] = m[4]*m[9]*m[15] - m[4]*m[11]*m[13] - m[8]*m[5]*m[15] + m[8]*m[7]*m[13] + m[12]*m[5]*m[11] - m[12]*m[7]*m[9];
        inv[12] = -m[4]*m[9]*m[14] + m[4]*m[10]*m[13] + m[8]*m[5]*m[14] - m[8]*m[6]*m[13] - m[12]*m[5]*m[10] + m[12]*m[6]*m[9];
        inv[1] = -m[1]*m[10]*m[15] + m[1]*m[11]*m[14] + m[9]*m[2]*m[15] - m[9]*m[3]*m[14] - m[13]*m[2]*m[11] + m[13]*m[3]*m[10];
        inv[5] = m[0]*m[10]*m[15] - m[0]*m[11]*m[14] - m[8]*m[2]*m[15] + m[8]*m[3]*m[14] + m[12]*m[2]*m[11] - m[12]*m[3]*m[10];
        inv[9] = -m[0]*m[9]*m[15] + m[0]*m[11]*m[13] + m[8]*m[1]*m[15] - m[8]*m[3]*m[13] - m[12]*m[1]*m[11] + m[12]*m[3]*m[9];
        inv[13] = m[0]*m[9]*m[14] - m[0]*m[10]*m[13] - m[8]*m[1]*m[14] + m[8]*m[2]*m[13] + m[12]*m[1]*m[10] - m[12]*m[2]*m[9];
        inv[2] = m[1]*m[6]*m[15] - m[1]*m[7]*m[14] - m[5]*m[2]*m[15] + m[5]*m[3]*m[14] + m[13]*m[2]*m[7] - m[13]*m[3]*m[6];
        inv[6] = -m[0]*m[6]*m[15] + m[0]*m[7]*m[14] + m[4]*m[2]*m[15] - m[4]*m[3]*m[14] - m[12]*m[2]*m[7] + m[12]*m[3]*m[6];
        inv[10] = m[0]*m[5]*m[15] - m[0]*m[7]*m[13] - m[4]*m[1]*m[15] + m[4]*m[3]*m[13] + m[12]*m[1]*m[7] - m[12]*m[3]*m[5];
        inv[14] = -m[0]*m[5]*m[14] + m[0]*m[6]*m[13] + m[4]*m[1]*m[14] - m[4]*m[2]*m[13] - m[12]*m[1]*m[6] + m[12]*m[2]*m[5];
        inv[3] = -m[1]*m[6]*m[11] + m[1]*m[7]*m[10] + m[5]*m[2]*m[11] - m[5]*m[3]*m[10] - m[9]*m[2]*m[7] + m[9]*m[3]*m[6];
        inv[7] = m[0]*m[6]*m[11] - m[0]*m[7]*m[10] - m[4]*m[2]*m[11] + m[4]*m[3]*m[10] + m[8]*m[2]*m[7] - m[8]*m[3]*m[6];
        inv[11] = -m[0]*m[5]*m[11] + m[0]*m[7]*m[9] + m[4]*m[1]*m[11] - m[4]*m[3]*m[9] - m[8]*m[1]*m[7] + m[8]*m[3]*m[5];
        inv[15] = m[0]*m[5]*m[10] - m[0]*m[6]*m[9] - m[4]*m[1]*m[10] + m[4]*m[2]*m[9] + m[8]*m[1]*m[6] - m[8]*m[2]*m[5];
        float det = m[0]*inv[0] + m[1]*inv[4] + m[2]*inv[8] + m[3]*inv[12];
        if (Math.abs(det) < 1e-12F) return;
        float invDet = 1.0F / det;
        for (int i = 0; i < 16; i++) out[i] = inv[i] * invDet;
    }
}