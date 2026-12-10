package com.hyperion.render.gl;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.Locale;
import com.hyperion.core.HyperionConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.world.World;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL33;

public final class ShadowRenderer {

    private static final float Z_HALF = 160.0F;
    /** Alcance maximo, na direcao do sol, de quem projeta sombra (sol baixo + predios altos). */
    private static final float MAX_CASTER_DIST = 512.0F;
    private static final float REGION_RADIUS = 28.0F; // raio da esfera envolvente de uma regiao 32^3
    static final float SUN_COS_TILT = 0.84726F;
    static final float SUN_SIN_TILT = 0.53118F;
    static final float SUN_COS_YAW = 0.93590F;
    static final float SUN_SIN_YAW = 0.35227F;

    private static int curShadowRes = 0;
    private static int fboId = 0;
    private static int depthTexId = 0;          // com translucidos (shadowtex0)
    private static int depthOpaqueTexId = 0;    // so opacos (shadowtex1)
    private static int colorTexId = 0;          // tinta dos translucidos (shadowcolor0)
    private static int fboOpaqueId = 0;
    private static int rawSampler = 0;          // leitura de profundidade sem comparacao
    private static boolean fboTried = false;
    private static boolean fboValid = false;

    private static ShaderProgram opaqueShadowShader;
    private static ShaderProgram cutoutShadowShader;
    private static ShaderProgram translucentShadowShader;
    private static ShaderProgram fallbackShadowShader;
    private static boolean shadersTried = false;

    private static final FloatBuffer CLEAR_WHITE = (FloatBuffer) BufferUtils.createFloatBuffer(4)
            .put(1.0F).put(1.0F).put(1.0F).put(1.0F).flip();
    private static boolean fboMismatchLogged = false;
    private static final IntBuffer PREV_VP = BufferUtils.createIntBuffer(16);
    private static final FloatBuffer SHADOW_MAT_BUF = BufferUtils.createFloatBuffer(16);
    private static final float[] SHADOW_MAT = new float[16];

    private static float lightDirX = 0.2F, lightDirY = 0.95F, lightDirZ = 0.22F;
    private static float sunStrength = 1.0F;
    private static float dayFactor = 1.0F;

    private ShadowRenderer() {
    }

    public static void reset() {
        destroyFbo();
        if (opaqueShadowShader != null) { opaqueShadowShader.destroy(); opaqueShadowShader = null; }
        if (cutoutShadowShader != null) { cutoutShadowShader.destroy(); cutoutShadowShader = null; }
        if (translucentShadowShader != null) { translucentShadowShader.destroy(); translucentShadowShader = null; }
        if (fallbackShadowShader != null) { fallbackShadowShader.destroy(); fallbackShadowShader = null; }
        shadersTried = false;
    }

    private static void destroyFbo() {
        if (depthTexId != 0) { GL11.glDeleteTextures(depthTexId); depthTexId = 0; }
        if (fboId != 0) { GL30.glDeleteFramebuffers(fboId); fboId = 0; }
        if (depthOpaqueTexId != 0) { GL11.glDeleteTextures(depthOpaqueTexId); depthOpaqueTexId = 0; }
        if (colorTexId != 0) { GL11.glDeleteTextures(colorTexId); colorTexId = 0; }
        if (fboOpaqueId != 0) { GL30.glDeleteFramebuffers(fboOpaqueId); fboOpaqueId = 0; }
        if (rawSampler != 0) { GL33.glDeleteSamplers(rawSampler); rawSampler = 0; }
        fboTried = false; fboValid = false; curShadowRes = 0;
    }

    public static boolean isReady() {
        return HyperionConfig.enableShaders && fboValid
                && opaqueShadowShader != null && opaqueShadowShader.isValid()
                && cutoutShadowShader != null && cutoutShadowShader.isValid();
    }

    public static boolean hasDepthTex() { return depthTexId != 0; }
    /** Blocos por unidade de profundidade do shadow map (projecao ortografica de +-Z_HALF). */
    public static float getDepthRangeBlocks() { return 2.0F * Z_HALF; }
    public static float getShadowDistance() { return (float) HyperionConfig.shadowDistance; }
    public static int getShadowResolution() { return curShadowRes > 0 ? curShadowRes : HyperionConfig.shadowResolution; }

    public static String getDiag() {
        boolean shOk = opaqueShadowShader != null && opaqueShadowShader.isValid()
                && cutoutShadowShader != null && cutoutShadowShader.isValid();
        return String.format(Locale.ENGLISH, "fbo=%d,sh=%d,ss=%.2f,sd=%d,sr=%d",
                fboValid ? 1 : 0, shOk ? 1 : 0, sunStrength, HyperionConfig.shadowDistance, getShadowResolution());
    }

    public static FloatBuffer getShadowMatrix() { SHADOW_MAT_BUF.rewind(); return SHADOW_MAT_BUF; }
    public static float getLightDirX() { return lightDirX; }
    public static float getLightDirY() { return lightDirY; }
    public static float getLightDirZ() { return lightDirZ; }
    public static float getSunStrength() { return sunStrength; }
    public static float getDayFactor() { return dayFactor; }

    public static void bindShadowTexture(int texUnit) {
        if (depthTexId == 0) return;
        GL13.glActiveTexture(GL13.GL_TEXTURE0 + texUnit);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, depthTexId);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
    }

    /** Liga shadowtex1 (so opacos, comparacao) na unidade pedida. */
    public static void bindOpaqueShadow(int texUnit) {
        if (depthOpaqueTexId == 0) return;
        GL13.glActiveTexture(GL13.GL_TEXTURE0 + texUnit);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, depthOpaqueTexId);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
    }

    /** Liga shadowtex1 (comparacao), shadowcolor0 e shadowtex1 sem comparacao (sampler object). */
    public static void bindShadowExtras(int opaqueUnit, int colorUnit, int rawUnit) {
        if (depthOpaqueTexId == 0) return;
        GL13.glActiveTexture(GL13.GL_TEXTURE0 + opaqueUnit);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, depthOpaqueTexId);
        GL13.glActiveTexture(GL13.GL_TEXTURE0 + colorUnit);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, colorTexId);
        GL13.glActiveTexture(GL13.GL_TEXTURE0 + rawUnit);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, depthOpaqueTexId);
        GL33.glBindSampler(rawUnit, rawSampler);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
    }

    public static void unbindShadowExtras(int opaqueUnit, int colorUnit, int rawUnit) {
        int[] units = { opaqueUnit, colorUnit, rawUnit };
        for (int u : units) {
            GL13.glActiveTexture(GL13.GL_TEXTURE0 + u);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        }
        GL33.glBindSampler(rawUnit, 0);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
    }

    public static boolean renderShadowPass(Minecraft mc, World world,
            double camX, double camY, double camZ, float partialTicks) {
        if (!HyperionConfig.enableShaders || world == null || mc == null) return false;
        int targetRes = Math.max(512, Math.min(2048, HyperionConfig.shadowResolution));
        if (!ensureResources(targetRes)) return false;

        float halfExtent = getShadowDistance();
        updateLightVectorAndMatrix(world, camX, camY, camZ, partialTicks, halfExtent, curShadowRes);
        if (sunStrength <= 0.01F) return false;

        // Sem glGet por quadro: o vanilla fixa o viewport no tamanho da tela no inicio do renderWorld e o
        // PostProcessRenderer sabe qual FBO ligou. debug.glErrors volta a consultar o GL (e acusa divergencia).
        int prevFbo = PostProcessRenderer.worldTargetFbo();
        PREV_VP.clear();
        if (HyperionConfig.debugGlErrors || prevFbo < 0) {
            int queried = GL11.glGetInteger(GL30.GL_FRAMEBUFFER_BINDING);
            if (prevFbo >= 0 && queried != prevFbo && !fboMismatchLogged) {
                fboMismatchLogged = true;
                System.out.println("[HyperionGL] FBO esperado " + prevFbo + " != ligado " + queried);
            }
            prevFbo = queried;
        }
        if (HyperionConfig.debugGlErrors) {
            GL11.glGetInteger(GL11.GL_VIEWPORT, PREV_VP);
        } else {
            PREV_VP.put(0).put(0).put(mc.displayWidth).put(mc.displayHeight).flip();
        }

        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fboOpaqueId);
        GL11.glViewport(0, 0, curShadowRes, curShadowRes);
        GL11.glDepthMask(true);
        GL11.glClear(GL11.GL_DEPTH_BUFFER_BIT);

        GL11.glEnable(GL11.GL_DEPTH_TEST);
        GL11.glEnable(GL11.GL_CULL_FACE);
        GL11.glDisable(GL11.GL_BLEND);
        // Bloqueadores alem do plano proximo (longe, na direcao do sol) ficam com profundidade 0 em vez de cortados.
        GL11.glEnable(GL32.GL_DEPTH_CLAMP);
        GL11.glEnable(GL11.GL_POLYGON_OFFSET_FILL);
        GL11.glPolygonOffset(1.0F, 1.0F);

        opaqueShadowShader.bind();
        opaqueShadowShader.setUniformMatrix4("u_ShadowMatrix", getShadowMatrix());
        for (RegionBuffer reg : TerrainWork.regions()) {
            if (!reg.hasOpaque() || !inShadowRange(reg, camX, camY, camZ, halfExtent)) continue;
            reg.drawShadowOpaque(opaqueShadowShader, camX, camY, camZ);
        }

        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        mc.renderEngine.bindTexture("/terrain.png");
        cutoutShadowShader.bind();
        cutoutShadowShader.setUniformMatrix4("u_ShadowMatrix", getShadowMatrix());
        cutoutShadowShader.setUniform1i("u_BlockAtlas", 0);
        for (RegionBuffer reg : TerrainWork.regions()) {
            if (!reg.hasCutout() || !inShadowRange(reg, camX, camY, camZ, halfExtent)) continue;
            reg.drawShadowCutout(cutoutShadowShader, camX, camY, camZ);
        }

        // Blocos fallback (display lists ja compiladas): modelview = translacao regiao - camera.
        if (fallbackShadowShader != null && fallbackShadowShader.isValid()) {
            GL30.glBindVertexArray(0);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
            GL11.glDisable(GL11.GL_CULL_FACE);
            fallbackShadowShader.bind();
            fallbackShadowShader.setUniformMatrix4("u_ShadowMatrix", getShadowMatrix());
            fallbackShadowShader.setUniform1i("u_BlockAtlas", 0);
            GL11.glMatrixMode(GL11.GL_MODELVIEW);
            GL11.glPushMatrix();
            GL11.glLoadIdentity();
            for (RegionBuffer reg : TerrainWork.regions()) {
                if (!reg.hasAnyFallbackWork(0) || !inShadowRange(reg, camX, camY, camZ, halfExtent)) continue;
                reg.drawFallback(world, 0, 0xFF, camX, camY, camZ, false);
            }
            GL30.glBindVertexArray(0);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
            if (HyperionConfig.enableEntityShadows) EntityShadowCaster.draw(mc, world, camX, camY, camZ, partialTicks, halfExtent);
            GL11.glPopMatrix();
            GL11.glEnable(GL11.GL_CULL_FACE);
        }

        // Translucidos: copia a profundidade opaca para shadowtex0 e desenha a tinta em shadowcolor0.
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, fboOpaqueId);
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, fboId);
        GL30.glBlitFramebuffer(0, 0, curShadowRes, curShadowRes, 0, 0, curShadowRes, curShadowRes,
                GL11.GL_DEPTH_BUFFER_BIT, GL11.GL_NEAREST);
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fboId);
        GL11.glColorMask(true, true, true, true);
        GL30.glClearBuffer(GL11.GL_COLOR, 0, CLEAR_WHITE);
        translucentShadowShader.bind();
        translucentShadowShader.setUniformMatrix4("u_ShadowMatrix", getShadowMatrix());
        translucentShadowShader.setUniform1i("u_ShadowDistort", 1);
        translucentShadowShader.setUniform1i("u_BlockAtlas", 0);
        for (RegionBuffer reg : TerrainWork.regions()) {
            if (!reg.hasTranslucent() || !inShadowRange(reg, camX, camY, camZ, halfExtent)) continue;
            reg.drawTranslucent(translucentShadowShader, camX, camY, camZ);
        }

        GL20.glUseProgram(0);
        GL30.glBindVertexArray(0);
        GL11.glDisable(GL11.GL_POLYGON_OFFSET_FILL);
        GL11.glDisable(GL32.GL_DEPTH_CLAMP);

        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, prevFbo);
        GL11.glViewport(PREV_VP.get(0), PREV_VP.get(1), PREV_VP.get(2), PREV_VP.get(3));
        return true;
    }

    /** Regiao cuja projecao cai no shadow map e que esta entre o plano distante e MAX_CASTER_DIST rumo ao sol. */
    private static boolean inShadowRange(RegionBuffer reg, double camX, double camY, double camZ, float halfExtent) {
        float dx = (float) (((reg.regionX << 5) + 16) - camX);
        float dy = (float) (((reg.regionY << 5) + 16) - camY);
        float dz = (float) (((reg.regionZ << 5) + 16) - camZ);
        float lim = 1.0F + REGION_RADIUS / halfExtent;
        float sx = SHADOW_MAT[0] * dx + SHADOW_MAT[4] * dy + SHADOW_MAT[8] * dz + SHADOW_MAT[12];
        if (sx > lim || sx < -lim) return false;
        float sy = SHADOW_MAT[1] * dx + SHADOW_MAT[5] * dy + SHADOW_MAT[9] * dz + SHADOW_MAT[13];
        if (sy > lim || sy < -lim) return false;
        float along = lightDirX * dx + lightDirY * dy + lightDirZ * dz;
        return along >= -(Z_HALF + REGION_RADIUS) && along <= MAX_CASTER_DIST;
    }

    private static void updateLightVectorAndMatrix(World world, double camX, double camY, double camZ,
            float pt, float halfExtent, int shadowRes) {
        if (world.provider != null && world.provider.hasNoSky) {
            lightDirX = 0.3F; lightDirY = 0.9F; lightDirZ = 0.3F;
            sunStrength = 0.0F; dayFactor = 0.0F;
            return;
        }
        double theta = (double) world.getCelestialAngle(pt) * (Math.PI * 2.0D);
        float rawX = (float) (-Math.sin(theta));
        float rawY = (float) Math.cos(theta);

        float sx1 = rawX;
        float sy1 = rawY * SUN_COS_TILT;
        float sz1 = rawY * SUN_SIN_TILT;
        float orbX = sx1 * SUN_COS_YAW - sz1 * SUN_SIN_YAW;
        float orbY = sy1;
        float orbZ = sx1 * SUN_SIN_YAW + sz1 * SUN_COS_YAW;

        float absY = Math.abs(orbY);
        float horizonFade = smoothstep(0.02F, 0.20F, absY);
        float rain = 1.0F - world.getRainStrength(pt) * 0.72F;
        dayFactor = smoothstep(-0.08F, 0.14F, orbY);
        sunStrength = horizonFade * rain * (dayFactor > 0.5F ? 1.0F : 0.28F);

        float sign = orbY >= 0.0F ? 1.0F : -1.0F;
        float lx = orbX * sign;
        float ly = absY < 0.18F ? 0.18F : absY;
        float lz = orbZ * sign;
        float invLen = 1.0F / (float) Math.sqrt(lx * lx + ly * ly + lz * lz);
        lx *= invLen; ly *= invLen; lz *= invLen;
        lightDirX = lx; lightDirY = ly; lightDirZ = lz;

        float ux = 0.0F, uy = Math.abs(ly) > 0.98F ? 0.0F : 1.0F, uz = Math.abs(ly) > 0.98F ? 1.0F : 0.0F;
        float xx = uy * lz - uz * ly;
        float xy = uz * lx - ux * lz;
        float xz = ux * ly - uy * lx;
        float invX = 1.0F / (float) Math.sqrt(xx * xx + xy * xy + xz * xz);
        xx *= invX; xy *= invX; xz *= invX;

        float yx = ly * xz - lz * xy;
        float yy = lz * xx - lx * xz;
        float yz = lx * xy - ly * xx;

        float texel = (2.0F * halfExtent) / (float) shadowRes;
        double cx = camX * xx + camY * xy + camZ * xz;
        double cy = camX * yx + camY * yy + camZ * yz;
        float snapX = (float) (cx - Math.floor(cx / texel) * texel);
        float snapY = (float) (cy - Math.floor(cy / texel) * texel);

        float invH = 1.0F / halfExtent;
        float invZ = 1.0F / Z_HALF;
        SHADOW_MAT[0] = xx * invH;  SHADOW_MAT[4] = xy * invH;  SHADOW_MAT[8]  = xz * invH;  SHADOW_MAT[12] = snapX * invH;
        SHADOW_MAT[1] = yx * invH;  SHADOW_MAT[5] = yy * invH;  SHADOW_MAT[9]  = yz * invH;  SHADOW_MAT[13] = snapY * invH;
        SHADOW_MAT[2] = -lx * invZ; SHADOW_MAT[6] = -ly * invZ; SHADOW_MAT[10] = -lz * invZ; SHADOW_MAT[14] = 0.0F;
        SHADOW_MAT[3] = 0.0F;       SHADOW_MAT[7] = 0.0F;       SHADOW_MAT[11] = 0.0F;       SHADOW_MAT[15] = 1.0F;

        SHADOW_MAT_BUF.clear();
        SHADOW_MAT_BUF.put(SHADOW_MAT);
        SHADOW_MAT_BUF.flip();
    }

    private static float smoothstep(float e0, float e1, float x) {
        float t = (x - e0) / (e1 - e0);
        if (t < 0.0F) t = 0.0F;
        if (t > 1.0F) t = 1.0F;
        return t * t * (3.0F - 2.0F * t);
    }

    private static int createDepthTex(int res) {
        int id = GL11.glGenTextures();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, id);
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL14.GL_DEPTH_COMPONENT24,
                res, res, 0, GL11.GL_DEPTH_COMPONENT, GL11.GL_UNSIGNED_INT, (ByteBuffer) null);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL14.GL_TEXTURE_COMPARE_MODE, GL14.GL_COMPARE_R_TO_TEXTURE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL14.GL_TEXTURE_COMPARE_FUNC, GL11.GL_LEQUAL);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        return id;
    }

    private static boolean ensureResources(int targetRes) {
        if (!shadersTried) {
            shadersTried = true;
            if (!GlCapabilities.isGl33Supported()) return false;
            opaqueShadowShader = new ShaderProgram("/hyperion/shaders/shadow.vert", "/hyperion/shaders/shadow_opaque.frag");
            cutoutShadowShader = new ShaderProgram("/hyperion/shaders/shadow.vert", "/hyperion/shaders/shadow_cutout.frag");
            translucentShadowShader = new ShaderProgram("/hyperion/shaders/shadow_translucent.vert",
                    "/hyperion/shaders/shadow_translucent.frag");
            fallbackShadowShader = new ShaderProgram("/hyperion/shaders/shadow_fallback.vert",
                    "/hyperion/shaders/shadow_fallback.frag");
        }
        if (opaqueShadowShader == null || !opaqueShadowShader.isValid()
                || cutoutShadowShader == null || !cutoutShadowShader.isValid()
                || translucentShadowShader == null || !translucentShadowShader.isValid()) {
            return false;
        }
        if (fboTried && curShadowRes != targetRes) {
            destroyFbo();
        }
        if (!fboTried) {
            fboTried = true;
            curShadowRes = targetRes;
            depthTexId = createDepthTex(curShadowRes);
            depthOpaqueTexId = createDepthTex(curShadowRes);
            colorTexId = GL11.glGenTextures();
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, colorTexId);
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8,
                    curShadowRes, curShadowRes, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);

            rawSampler = GL33.glGenSamplers();
            GL33.glSamplerParameteri(rawSampler, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
            GL33.glSamplerParameteri(rawSampler, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            GL33.glSamplerParameteri(rawSampler, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
            GL33.glSamplerParameteri(rawSampler, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
            GL33.glSamplerParameteri(rawSampler, GL14.GL_TEXTURE_COMPARE_MODE, GL11.GL_NONE);

            int prevFbo = GL11.glGetInteger(GL30.GL_FRAMEBUFFER_BINDING);
            fboOpaqueId = GL30.glGenFramebuffers();
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fboOpaqueId);
            GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT,
                    GL11.GL_TEXTURE_2D, depthOpaqueTexId, 0);
            GL11.glDrawBuffer(GL11.GL_NONE);
            GL11.glReadBuffer(GL11.GL_NONE);
            boolean opaqueOk = GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER) == GL30.GL_FRAMEBUFFER_COMPLETE;

            fboId = GL30.glGenFramebuffers();
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fboId);
            GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT,
                    GL11.GL_TEXTURE_2D, depthTexId, 0);
            GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0,
                    GL11.GL_TEXTURE_2D, colorTexId, 0);
            GL11.glDrawBuffer(GL30.GL_COLOR_ATTACHMENT0);
            GL11.glReadBuffer(GL11.GL_NONE);
            fboValid = opaqueOk && GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER) == GL30.GL_FRAMEBUFFER_COMPLETE;
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, prevFbo);
        }
        return fboValid;
    }
}