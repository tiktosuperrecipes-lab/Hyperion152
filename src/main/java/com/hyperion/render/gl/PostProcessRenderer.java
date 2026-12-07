package com.hyperion.render.gl;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import com.hyperion.core.HyperionConfig;
import net.minecraft.block.material.Material;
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
    private static int envFbo = 0, envCloudTex = 0, envAoTex = 0;
    private static int bloomFboA = 0, bloomTexA = 0;
    private static int bloomFboB = 0, bloomTexB = 0;
    private static int quadVao = 0, quadVbo = 0;

    private static ShaderProgram envShader, extractShader, blurShader, compositeShader;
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
        if (extractShader != null) { extractShader.destroy(); extractShader = null; }
        if (blurShader != null) { blurShader.destroy(); blurShader = null; }
        if (compositeShader != null) { compositeShader.destroy(); compositeShader = null; }
        shadersTried = false; fboTried = false; fboValid = false;
        activeThisFrame = false; compositeDoneThisFrame = false;
    }

    public static boolean isReady() {
        return HyperionConfig.enableGlRenderer && HyperionConfig.enableShaders && fboValid
                && envShader != null && envShader.isValid()
                && extractShader != null && extractShader.isValid()
                && blurShader != null && blurShader.isValid()
                && compositeShader != null && compositeShader.isValid();
    }

    public static void beginWorldRender() {
        activeThisFrame = false;
        compositeDoneThisFrame = false;
        if (!HyperionConfig.enableGlRenderer || !HyperionConfig.enableShaders || !GlCapabilities.isGl33Supported()) {
            return;
        }
        Minecraft mc = Minecraft.getMinecraft();
        if (mc == null || mc.displayWidth <= 0 || mc.displayHeight <= 0) return;
        if (!ensureResources(mc.displayWidth, mc.displayHeight)) return;

        savedPrevFbo = GL11.glGetInteger(GL30.GL_FRAMEBUFFER_BINDING);
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, sceneFbo);
        activeThisFrame = true;
    }

    public static void endWorldRender(float partialTicks) {
        if (!activeThisFrame || compositeDoneThisFrame) return;
        compositeDoneThisFrame = true;
        activeThisFrame = false;

        Minecraft mc = Minecraft.getMinecraft();
        World world = mc != null ? mc.theWorld : null;
        EntityLiving viewer = mc != null ? mc.renderViewEntity : null;
        if (mc == null || world == null || viewer == null || !isReady()) {
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, savedPrevFbo);
            return;
        }

        double camX = viewer.lastTickPosX + (viewer.posX - viewer.lastTickPosX) * partialTicks;
        double camY = viewer.lastTickPosY + (viewer.posY - viewer.lastTickPosY) * partialTicks;
        double camZ = viewer.lastTickPosZ + (viewer.posZ - viewer.lastTickPosZ) * partialTicks;

        FloatBuffer mvBuf = TerrainRenderer.getModelViewBuf();
        FloatBuffer prBuf = TerrainRenderer.getProjBuf();
        mvBuf.rewind(); mvBuf.get(TMP_M); mvBuf.rewind();
        invert4x4(TMP_M, INV_M);
        INV_MV_BUF.clear(); INV_MV_BUF.put(INV_M); INV_MV_BUF.flip();

        prBuf.rewind(); prBuf.get(TMP_M); prBuf.rewind();
        invert4x4(TMP_M, INV_M);
        INV_PROJ_BUF.clear(); INV_PROJ_BUF.put(INV_M); INV_PROJ_BUF.flip();

        boolean underwater = viewer.isInsideOfMaterial(Material.water) || viewer.isInsideOfMaterial(Material.lava);
        boolean hasSky = world.provider == null || !world.provider.hasNoSky;
        int enableClouds = (hasSky && !underwater) ? 1 : 0;
        float rain = world.getRainStrength(partialTicks);
        float timeSec = TerrainRenderer.getTimeSec();
        int hw = Math.max(1, curW >> 1), hh = Math.max(1, curH >> 1);
        int bw = Math.max(1, curW >> 2), bh = Math.max(1, curH >> 2);

        GL11.glDisable(GL11.GL_DEPTH_TEST);
        GL11.glDepthMask(false);
        GL11.glDisable(GL11.GL_BLEND);
        GL11.glDisable(GL11.GL_CULL_FACE);
        GL11.glDisable(GL11.GL_ALPHA_TEST);
        GL30.glBindVertexArray(quadVao);

        // 1. Half-res: SSAO + Nuvens Volumetricas
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, envFbo);
        GL11.glViewport(0, 0, hw, hh);
        bindTex(0, sceneDepthTex);
        bindTex(1, sceneColorTex);
        envShader.bind();
        envShader.setUniform1i("u_DepthTex", 0);
        envShader.setUniform1i("u_SceneTex", 1);
        envShader.setUniformMatrix4("u_InvProj", INV_PROJ_BUF);
        envShader.setUniformMatrix4("u_InvView", INV_MV_BUF);
        envShader.setUniform3f("u_CamPos", (float) camX, (float) camY, (float) camZ);
        envShader.setUniform3f("u_LightDir", ShadowRenderer.getLightDirX(), ShadowRenderer.getLightDirY(), ShadowRenderer.getLightDirZ());
        envShader.setUniform1f("u_SunStrength", ShadowRenderer.getSunStrength());
        envShader.setUniform1f("u_DayFactor", ShadowRenderer.getDayFactor());
        envShader.setUniform1f("u_Rain", rain);
        envShader.setUniform1f("u_Time", timeSec);
        envShader.setUniform1i("u_EnableClouds", enableClouds);
        envShader.setUniform4f("u_FogColor", TerrainRenderer.getFogR(), TerrainRenderer.getFogG(), TerrainRenderer.getFogB(), 1.0F);
        envShader.setUniform2f("u_TexelSize", 1.0F / (float) hw, 1.0F / (float) hh);
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 6);

        // 2. Quarter-res: Bloom Extract + Blur H/V
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, bloomFboA);
        GL11.glViewport(0, 0, bw, bh);
        bindTex(0, sceneColorTex);
        extractShader.bind();
        extractShader.setUniform1i("u_SceneTex", 0);
        extractShader.setUniform2f("u_TexelSize", 1.0F / (float) curW, 1.0F / (float) curH);
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 6);

        blurShader.bind();
        blurShader.setUniform1i("u_Tex", 0);
        for (int pass = 0; pass < 2; pass++) {
            float scale = pass == 0 ? 1.0F : 2.0F;
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, bloomFboB);
            bindTex(0, bloomTexA);
            blurShader.setUniform2f("u_Step", scale / (float) bw, 0.0F);
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 6);

            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, bloomFboA);
            bindTex(0, bloomTexB);
            blurShader.setUniform2f("u_Step", 0.0F, scale / (float) bh);
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 6);
        }

        // 3. Composite final no FBO alvo (tela)
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, savedPrevFbo);
        GL11.glViewport(0, 0, curW, curH);
        bindTex(0, sceneColorTex);
        bindTex(1, sceneDepthTex);
        bindTex(2, envCloudTex);
        bindTex(3, envAoTex);
        bindTex(4, bloomTexA);

        compositeShader.bind();
        compositeShader.setUniform1i("u_SceneTex", 0);
        compositeShader.setUniform1i("u_DepthTex", 1);
        compositeShader.setUniform1i("u_CloudTex", 2);
        compositeShader.setUniform1i("u_AoTex", 3);
        compositeShader.setUniform1i("u_BloomTex", 4);
        compositeShader.setUniformMatrix4("u_InvProj", INV_PROJ_BUF);
        compositeShader.setUniformMatrix4("u_InvView", INV_MV_BUF);
        compositeShader.setUniform3f("u_LightDir", ShadowRenderer.getLightDirX(), ShadowRenderer.getLightDirY(), ShadowRenderer.getLightDirZ());
        compositeShader.setUniform1f("u_SunStrength", ShadowRenderer.getSunStrength());
        compositeShader.setUniform1f("u_DayFactor", ShadowRenderer.getDayFactor());
        compositeShader.setUniform1f("u_Rain", rain);
        compositeShader.setUniform1f("u_CamY", (float) camY);
        compositeShader.setUniform1i("u_Underwater", underwater ? 1 : 0);
        compositeShader.setUniform1i("u_HasSky", hasSky ? 1 : 0);
        compositeShader.setUniform4f("u_FogColor", TerrainRenderer.getFogR(), TerrainRenderer.getFogG(), TerrainRenderer.getFogB(), 1.0F);
        compositeShader.setUniform2f("u_EnvTexel", 1.0F / (float) hw, 1.0F / (float) hh);
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 6);

        GL20.glUseProgram(0);
        GL30.glBindVertexArray(0);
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

    private static void bindTex(int unit, int texId) {
        GL13.glActiveTexture(GL13.GL_TEXTURE0 + unit);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, texId);
    }

    private static boolean ensureResources(int w, int h) {
        if (!shadersTried) {
            shadersTried = true;
            envShader = new ShaderProgram("/hyperion/shaders/post_quad.vert", "/hyperion/shaders/post_env.frag");
            extractShader = new ShaderProgram("/hyperion/shaders/post_quad.vert", "/hyperion/shaders/post_bloom_extract.frag");
            blurShader = new ShaderProgram("/hyperion/shaders/post_quad.vert", "/hyperion/shaders/post_blur.frag");
            compositeShader = new ShaderProgram("/hyperion/shaders/post_quad.vert", "/hyperion/shaders/post_composite.frag");
        }
        if (envShader == null || !envShader.isValid() || extractShader == null || !extractShader.isValid()
                || blurShader == null || !blurShader.isValid() || compositeShader == null || !compositeShader.isValid()) {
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
            int bw = Math.max(1, w >> 2), bh = Math.max(1, h >> 2);

            sceneColorTex = createTex(w, h, GL30.GL_RGBA16F, GL11.GL_RGBA, GL11.GL_FLOAT, GL11.GL_LINEAR);
            sceneDepthTex = createTex(w, h, GL14.GL_DEPTH_COMPONENT24, GL11.GL_DEPTH_COMPONENT, GL11.GL_UNSIGNED_INT, GL11.GL_NEAREST);
            sceneFbo = GL30.glGenFramebuffers();
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, sceneFbo);
            GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, sceneColorTex, 0);
            GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL11.GL_TEXTURE_2D, sceneDepthTex, 0);
            boolean ok1 = GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER) == GL30.GL_FRAMEBUFFER_COMPLETE;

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

            bloomTexA = createTex(bw, bh, GL30.GL_RGBA16F, GL11.GL_RGBA, GL11.GL_FLOAT, GL11.GL_LINEAR);
            bloomFboA = GL30.glGenFramebuffers();
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, bloomFboA);
            GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, bloomTexA, 0);
            boolean ok3 = GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER) == GL30.GL_FRAMEBUFFER_COMPLETE;

            bloomTexB = createTex(bw, bh, GL30.GL_RGBA16F, GL11.GL_RGBA, GL11.GL_FLOAT, GL11.GL_LINEAR);
            bloomFboB = GL30.glGenFramebuffers();
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, bloomFboB);
            GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, bloomTexB, 0);
            boolean ok4 = GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER) == GL30.GL_FRAMEBUFFER_COMPLETE;

            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, prev);
            fboValid = ok1 && ok2 && ok3 && ok4;
        }
        return fboValid;
    }

    private static int createTex(int w, int h, int intFmt, int fmt, int type, int filter) {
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
        if (sceneFbo != 0) { GL30.glDeleteFramebuffers(sceneFbo); sceneFbo = 0; }
        if (envCloudTex != 0) { GL11.glDeleteTextures(envCloudTex); envCloudTex = 0; }
        if (envAoTex != 0) { GL11.glDeleteTextures(envAoTex); envAoTex = 0; }
        if (envFbo != 0) { GL30.glDeleteFramebuffers(envFbo); envFbo = 0; }
        if (bloomTexA != 0) { GL11.glDeleteTextures(bloomTexA); bloomTexA = 0; }
        if (bloomFboA != 0) { GL30.glDeleteFramebuffers(bloomFboA); bloomFboA = 0; }
        if (bloomTexB != 0) { GL11.glDeleteTextures(bloomTexB); bloomTexB = 0; }
        if (bloomFboB != 0) { GL30.glDeleteFramebuffers(bloomFboB); bloomFboB = 0; }
        fboValid = false;
    }

    private static void invert4x4(float[] m, float[] out) {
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