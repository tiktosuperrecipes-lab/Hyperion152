package com.hyperion.render.lod;

import java.nio.FloatBuffer;
import java.util.Arrays;
import com.hyperion.core.CpuTimers;
import com.hyperion.core.HyperionConfig;
import com.hyperion.core.HyperionStats;
import com.hyperion.render.gl.FrameState;
import com.hyperion.render.gl.GlCapabilities;
import com.hyperion.render.gl.PhotonAtmosphere;
import com.hyperion.render.gl.PhotonLightColors;
import com.hyperion.render.gl.PostProcessRenderer;
import com.hyperion.render.gl.RealChunkMask;
import com.hyperion.render.gl.ShaderProgram;
import com.hyperion.render.gl.ShadowRenderer;
import com.hyperion.render.gl.TerrainRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.EntityLiving;
import net.minecraft.world.World;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

public final class LodRenderer {

    private static final float SUN_COS_TILT = 0.84726F;
    private static final float SUN_SIN_TILT = 0.53118F;
    private static final float SUN_COS_YAW = 0.93590F;
    private static final float SUN_SIN_YAW = 0.35227F;

    private static ShaderProgram shader;
    private static boolean shaderTried = false;
    private static ShaderProgram richShader;
    private static boolean richTried = false;
    private static World lastWorld = null;
    private static int lastDim = Integer.MIN_VALUE;

    private static final FloatBuffer MV_BUF = BufferUtils.createFloatBuffer(16);
    private static final FloatBuffer PROJ_BUF = BufferUtils.createFloatBuffer(16);
    private static final FloatBuffer FOG_BUF = BufferUtils.createFloatBuffer(16);
    private static final float[] MV_ARR = new float[16];
    private static final float[] PROJ_ARR = new float[16];
    private static final float[] MVP_ARR = new float[16];
    private static final float[][] FRUSTUM = new float[6][4];

    private static LodSectors.SectorGpu[] opaqueSectors = new LodSectors.SectorGpu[512];
    private static LodSectors.SectorGpu[] nearSectors = new LodSectors.SectorGpu[128];

    /** Estado do passe opaco guardado para as superficies de agua (desenhadas no passe translucido do terreno). */
    private static boolean waterPending = false;
    private static int waterOpCount = 0, waterNearCount = 0;
    private static double waterCamX, waterCamY, waterCamZ;
    private static boolean drawOpaqueOnly = false;
    private static float waterFadeNearStart, realP10, realP14, waterPt;

    private LodRenderer() {
    }

    public static void reset() {
        LodSectors.reset();
        LodExtractor.invalidateAtlasCache();
        LodStorage.flushAll();
        LodStorage.forgetSavedTimes();
        lastWorld = null;
        lastDim = Integer.MIN_VALUE;
    }

    public static int clearCache() {
        LodSectors.reset();
        LodExtractor.invalidateAtlasCache();
        lastWorld = null;
        lastDim = Integer.MIN_VALUE;
        return LodStorage.clearActiveCache();
    }

    public static boolean isActive() {
        return HyperionConfig.enableLodRenderer && !LodSectors.isEmpty() && shader != null && shader.isValid();
    }

    public static float getFogStart() { return Math.max(256.0F, HyperionConfig.lodDistanceChunks * 16.0F) * 0.55F; }
    public static float getFogEnd() { return Math.max(256.0F, HyperionConfig.lodDistanceChunks * 16.0F) * 1.02F; }
    static final int MASK_UNIT = 12;
    /** Diagnostico da frame (/hyperion stats). */
    private static String frameInfo = "";

    public static String getDebugInfo() { return LodSectors.debug() + " | " + frameInfo + " | " + LodWaterPass.debugInfo(); }

    public static boolean render(EntityLiving viewer, double partialTicks) {
        waterPending = false;
        RealChunkMask.setLodDrawn(false);
        if (!HyperionConfig.enableLodRenderer) { HyperionStats.lastLodDrawn = 0; return false; }
        Minecraft mc = Minecraft.getMinecraft();
        World world = mc != null ? mc.theWorld : null;
        if (world == null || viewer == null || world.provider == null) return false;
        if (!ensureShader()) return false;

        int dim = world.provider.dimensionId;
        if (world != lastWorld || dim != lastDim) {
            reset();
            lastWorld = world;
            lastDim = dim;
            LodStorage.initForDimension(dim);
        }

        boolean atlasReady = LodExtractor.ensureAtlasCache(mc);
        double camX = viewer.lastTickPosX + (viewer.posX - viewer.lastTickPosX) * partialTicks;
        double camY = viewer.lastTickPosY + (viewer.posY - viewer.lastTickPosY) * partialTicks;
        double camZ = viewer.lastTickPosZ + (viewer.posZ - viewer.lastTickPosZ) * partialTicks;

        if (atlasReady) {
            long lodStart = System.nanoTime();
            LodSectors.tick(world, ((int) Math.floor(camX)) >> 4, ((int) Math.floor(camZ)) >> 4);
            CpuTimers.add(CpuTimers.LOD, System.nanoTime() - lodStart);
        }
        if (LodSectors.isEmpty()) { HyperionStats.lastLodDrawn = 0; return false; }

        // Mesmas leituras do terreno neste passe (FrameState): sem glGet duplicado.
        FrameState.ensureMatrices();
        System.arraycopy(FrameState.modelViewArr(), 0, MV_ARR, 0, 16);
        System.arraycopy(FrameState.projArr(), 0, PROJ_ARR, 0, 16);
        MV_BUF.clear(); MV_BUF.put(MV_ARR); MV_BUF.flip();
        FOG_BUF.clear();
        FOG_BUF.put(FrameState.fogR()).put(FrameState.fogG()).put(FrameState.fogB()).put(FrameState.fogA());
        FOG_BUF.clear();
        realP10 = PROJ_ARR[10]; realP14 = PROJ_ARR[14];
        float lodDistBlocks = Math.max(256.0F, HyperionConfig.lodDistanceChunks * 16.0F);
        float zNear = 16.0F, zFar = lodDistBlocks * 2.4F;
        PROJ_ARR[10] = -(zFar + zNear) / (zFar - zNear);
        PROJ_ARR[14] = -(2.0F * zFar * zNear) / (zFar - zNear);
        PROJ_BUF.clear(); PROJ_BUF.put(PROJ_ARR); PROJ_BUF.flip();
        MV_BUF.rewind();
        buildFrustum();

        int realRadiusChunks = Math.max(2, 16 >> mc.gameSettings.renderDistance);
        float realEdge = realRadiusChunks * 16.0F;
        float fadeNearStart = Math.max(16.0F, realEdge - 24.0F);
        float fadeNearEnd = Math.max(fadeNearStart + 4.0F, realEdge - 6.0F);
        // Mascara dos chunks reais: o LOD some exatamente onde o terreno real desenha (sem circulo nem faixa de fade).
        int camCx = ((int) Math.floor(camX)) >> 4, camCz = ((int) Math.floor(camZ)) >> 4;
        if (HyperionConfig.enableGlRenderer) {
            long maskStart = System.nanoTime();
            RealChunkMask.update(camCx, camCz, realRadiusChunks, COVERAGE, LodSectors.coverVersion);
            CpuTimers.add(CpuTimers.MASK, System.nanoTime() - maskStart);
        }
        boolean masked = HyperionConfig.enableGlRenderer && RealChunkMask.isActive();
        if (masked) {
            fadeNearStart = -1.0F;
            fadeNearEnd = 0.0F;
        }
        float fadeStartSq = fadeNearStart * fadeNearStart;
        float nearLimitSq = fadeNearEnd * fadeNearEnd;

        int opCount = 0, nearCount = 0;
        LodOcclusion.beginFrame(MV_ARR, camX, camY, camZ);
        LodGroups.Group[] groups = LodGroups.nearFirst(camCx, camCz);
        for (int gi = 0; gi < groups.length; gi++) {
            LodGroups.Group g = groups[gi];
            float gMinX = (float) (g.gx * 256.0D - camX), gMinZ = (float) (g.gz * 256.0D - camZ);
            float gMinY = (float) (g.minY - camY), gMaxY = (float) (g.maxY - camY);
            if (!isBoxVisible(gMinX, gMinY, gMaxY, gMinZ, LodGroups.SIZE)) {
                LodOcclusion.outOfView(g);
                continue;
            }
            boolean whole = isBoxInside(gMinX, gMinY, gMaxY, gMinZ, LodGroups.SIZE);
            if (LodOcclusion.isHidden(g, whole)) continue;

            for (int si = 0; si < 16; si++) {
                LodSectors.SectorGpu sec = g.sectors[si];
                if (sec == null || sec.vertexCount <= 0) continue;
                float minX = (float) ((double) (sec.sectorX << 6) - camX);
                float minZ = (float) ((double) (sec.sectorZ << 6) - camZ);
                float farX = Math.max(Math.abs(minX), Math.abs(minX + 64.0F));
                float farZ = Math.max(Math.abs(minZ), Math.abs(minZ + 64.0F));
                if (masked ? fullyReal(sec) : farX * farX + farZ * farZ < fadeStartSq) continue;
                if (!whole && !isBoxVisible(minX, (float) (sec.minY - camY), (float) (sec.maxY - camY), minZ, 64.0F)) {
                    continue;
                }

                float cx = minX < 0.0F ? (minX + 64.0F < 0.0F ? minX + 64.0F : 0.0F) : minX;
                float cz = minZ < 0.0F ? (minZ + 64.0F < 0.0F ? minZ + 64.0F : 0.0F) : minZ;
                if (!masked && cx * cx + cz * cz <= nearLimitSq) {
                    if (nearCount >= nearSectors.length) nearSectors = Arrays.copyOf(nearSectors, nearSectors.length << 1);
                    nearSectors[nearCount++] = sec;
                } else {
                    if (opCount >= opaqueSectors.length) opaqueSectors = Arrays.copyOf(opaqueSectors, opaqueSectors.length << 1);
                    opaqueSectors[opCount++] = sec;
                }
            }
        }

        if (opCount == 0 && nearCount == 0) {
            frameInfo = "nothing visible " + LodOcclusion.debug();
            RealChunkMask.setLodDrawn(masked && LodOcclusion.hiddenCount() > 0);
            HyperionStats.lastLodDrawn = 0;
            return false;
        }

        mc.entityRenderer.enableLightmap(partialTicks);
        GL11.glEnable(GL11.GL_DEPTH_TEST);
        GL11.glDepthMask(true);
        GL11.glEnable(GL11.GL_CULL_FACE);
        GL11.glDisable(GL11.GL_ALPHA_TEST);

        boolean useRich = HyperionConfig.enableShaders && ensureRichShader();
        boolean encodeDist = useRich && PostProcessRenderer.isReady();
        ShaderProgram activeSh = useRich ? richShader : shader;
        // Com o G-buffer da agua disponivel, as superficies de agua saem do passe opaco (vao para o post_water).
        boolean deferWater = encodeDist && HyperionConfig.enableGlRenderer && PostProcessRenderer.canDeferLodWater()
                && LodWaterPass.ensureShader();
        drawOpaqueOnly = deferWater;

        activeSh.bind();
        activeSh.setUniformMatrix4("u_ModelView", MV_BUF);
        activeSh.setUniformMatrix4("u_Projection", PROJ_BUF);
        activeSh.setUniform1i("u_Lightmap", 1);
        activeSh.setUniform4f("u_FogColor", FOG_BUF.get(0), FOG_BUF.get(1), FOG_BUF.get(2), FOG_BUF.get(3));
        boolean photonFog = PhotonAtmosphere.isActive() || TerrainRenderer.isPostFog();
        activeSh.setUniform1f("u_FogStart", photonFog ? 1.0e6F : getFogStart());
        activeSh.setUniform1f("u_FogEnd", photonFog ? 1.0e6F + 1.0F : getFogEnd());
        activeSh.setUniform1f("u_FadeNearStart", fadeNearStart);
        activeSh.setUniform1f("u_FadeNearEnd", fadeNearEnd);
        RealChunkMask.apply(activeSh, MASK_UNIT, camX, camZ);
        if (useRich) {
            bindPhotonUniforms(activeSh, world, (float) partialTicks);
            activeSh.setUniform1i("u_ShadowMap", 2);
            activeSh.setUniform1i("u_ShadowMapOpaque", 4);
            activeSh.setUniform1i("u_ShadowColor", 5);
            activeSh.setUniform1i("u_ShadowDepth", 6);
            activeSh.setUniform1i("u_PhLinear", encodeDist ? 1 : 0);
            boolean noise = PhotonAtmosphere.hasNoiseTexture();
            if (noise) {
                PhotonAtmosphere.bindTextures(-1, -1, -1, 8);
                GL13.glActiveTexture(GL13.GL_TEXTURE0);
            }
            activeSh.setUniform1i("u_LodNoise", 8);
            activeSh.setUniform1i("u_LodNoiseOn", noise ? 1 : 0);
            activeSh.setUniform3f("u_NoiseOrigin", mod5(camX), mod5(camY), mod5(camZ));
        }

        if (opCount > 0) {
            GL11.glDisable(GL11.GL_BLEND);
            if (useRich) activeSh.setUniform1i("u_EncodeDist", encodeDist ? 1 : 0);
            drawList(activeSh, opaqueSectors, opCount, camX, camY, camZ);
        }
        if (nearCount > 0) {
            if (encodeDist) {
                GL11.glDisable(GL11.GL_BLEND);
                GL11.glColorMask(true, true, true, true);
                activeSh.setUniform1i("u_EncodeDist", 1);
                drawList(activeSh, nearSectors, nearCount, camX, camY, camZ);

                GL11.glEnable(GL11.GL_BLEND);
                GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
                GL11.glColorMask(true, true, true, false);
                activeSh.setUniform1i("u_EncodeDist", 2);
                drawList(activeSh, nearSectors, nearCount, camX, camY, camZ);
                GL11.glDisable(GL11.GL_BLEND);

                GL11.glColorMask(false, false, false, true);
                GL11.glDepthMask(false);
                GL11.glDepthFunc(GL11.GL_LEQUAL);
                activeSh.setUniform1i("u_EncodeDist", 3);
                drawList(activeSh, nearSectors, nearCount, camX, camY, camZ);
                GL11.glDepthMask(true);
                GL11.glColorMask(true, true, true, true);
            } else {
                GL11.glEnable(GL11.GL_BLEND);
                GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
                if (useRich) activeSh.setUniform1i("u_EncodeDist", 0);
                drawList(activeSh, nearSectors, nearCount, camX, camY, camZ);
                GL11.glDisable(GL11.GL_BLEND);
            }
        }

        GL30.glBindVertexArray(0);
        GL20.glUseProgram(0);
        RealChunkMask.unbind(MASK_UNIT);
        GL11.glEnable(GL11.GL_ALPHA_TEST);
        frameInfo = "op=" + opCount + " near=" + nearCount + " " + LodOcclusion.debug() + " mask=" + (masked ? 1 : 0)
                + " deferWater=" + (deferWater ? 1 : 0) + " rich=" + (useRich ? 1 : 0) + " enc=" + (encodeDist ? 1 : 0);
        if (!HyperionConfig.enableGlRenderer) mc.entityRenderer.disableLightmap(partialTicks);

        GL11.glClear(GL11.GL_DEPTH_BUFFER_BIT);
        if (deferWater) {
            waterPending = true;
            waterOpCount = opCount; waterNearCount = nearCount;
            waterCamX = camX; waterCamY = camY; waterCamZ = camZ;
            waterFadeNearStart = fadeNearStart;
            waterPt = (float) partialTicks;
        }
        int drawn = opCount + nearCount;
        RealChunkMask.setLodDrawn(masked && drawn > 0);
        HyperionStats.lastLodDrawn = drawn;
        return drawn > 0;
    }

    /** O passe translucido do terreno vai desenhar a agua do LOD nesta frame (precisa abrir o G-buffer). */
    public static boolean hasWaterThisFrame() {
        return waterPending;
    }

    /** Superficies de agua do LOD no G-buffer da agua; chamar logo apos abrir o passe translucido. */
    public static void renderWaterGbuffer() {
        // Sem consumir: em Fancy o passe translucido roda duas vezes (sortAndRender e renderAllRenderLists) e o
        // segundo limpa o G-buffer; waterPending so zera no proximo LodRenderer.render.
        if (!waterPending) return;
        World world = lastWorld;
        if (world == null) return;
        LodWaterPass.render(world, waterPt, opaqueSectors, waterOpCount, nearSectors, waterNearCount,
                MV_BUF, PROJ_BUF, waterCamX, waterCamY, waterCamZ, waterFadeNearStart, realP10, realP14);
    }

    /** Uniforms de luz/cores do Photon comuns aos shaders do LOD (unidades 3 e 7). */
    static void bindPhotonUniforms(ShaderProgram sh, World world, float pt) {
        applyLightUniforms(sh, world, pt);
        PhotonLightColors.bind(3);
        sh.setUniform1i("u_PhColors", 3);
        PhotonLightColors.bindCloudShadow(7);
        sh.setUniform1i("u_CloudShadow", 7);
        sh.setUniform3f("u_CloudShadowDir",
                ShadowRenderer.getLightDirX(), ShadowRenderer.getLightDirY(), ShadowRenderer.getLightDirZ());
    }

    private static void applyLightUniforms(ShaderProgram sh, World world, float pt) {
        if (world.provider != null && world.provider.hasNoSky) {
            sh.setUniform3f("u_LightDir", 0.3F, 0.9F, 0.3F);
            sh.setUniform1f("u_SunStrength", 0.0F);
            sh.setUniform1f("u_DayFactor", 0.0F);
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
        float df = smoothstep(-0.08F, 0.14F, orbY);
        float ss = smoothstep(0.02F, 0.20F, absY) * (1.0F - world.getRainStrength(pt) * 0.72F) * (df > 0.5F ? 1.0F : 0.28F);
        float sign = orbY >= 0.0F ? 1.0F : -1.0F;
        float lx = orbX * sign;
        float ly = absY < 0.18F ? 0.18F : absY;
        float lz = orbZ * sign;
        float inv = 1.0F / (float) Math.sqrt(lx * lx + ly * ly + lz * lz);
        sh.setUniform3f("u_LightDir", lx * inv, ly * inv, lz * inv);
        sh.setUniform1f("u_SunStrength", ss);
        sh.setUniform1f("u_DayFactor", df);
    }

    private static float smoothstep(float e0, float e1, float x) {
        float t = (x - e0) / (e1 - e0);
        if (t < 0.0F) t = 0.0F;
        if (t > 1.0F) t = 1.0F;
        return t * t * (3.0F - 2.0F * t);
    }

    /** O ruido do Photon repete a cada 5 blocos (uv = mundo * 0.2): so o resto da camera importa. */
    private static float mod5(double v) {
        return (float) (v - 5.0 * Math.floor(v / 5.0));
    }

    private static final RealChunkMask.Coverage COVERAGE = new RealChunkMask.Coverage() {
        @Override
        public boolean covers(int cx, int cz) {
            return LodSectors.hasMesh(cx >> 2, cz >> 2);
        }
    };

    /** Setor inteiro bem dentro do terreno real (o shader descartaria tudo). */
    private static boolean fullyReal(LodSectors.SectorGpu sec) {
        int cx0 = sec.sectorX << 2, cz0 = sec.sectorZ << 2;
        for (int dz = 0; dz < 4; dz++) {
            for (int dx = 0; dx < 4; dx++) {
                if (!RealChunkMask.isDeep(cx0 + dx, cz0 + dz)) return false;
            }
        }
        return true;
    }

    private static void drawList(ShaderProgram sh, LodSectors.SectorGpu[] list, int count,
            double camX, double camY, double camZ) {
        LodGroups.draw(sh, list, count, drawOpaqueOnly ? LodGroups.OPAQUE : LodGroups.ALL, camX, camY, camZ);
    }

    private static void buildFrustum() {
        for (int row = 0; row < 4; row++) {
            for (int col = 0; col < 4; col++) {
                float sum = 0.0F;
                for (int k = 0; k < 4; k++) sum += MV_ARR[col * 4 + k] * PROJ_ARR[k * 4 + row];
                MVP_ARR[col * 4 + row] = sum;
            }
        }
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

    private static boolean isBoxVisible(float minX, float minY, float maxY, float minZ, float size) {
        float maxX = minX + size, maxZ = minZ + size;
        for (int p = 0; p < 6; p++) {
            float a = FRUSTUM[p][0], b = FRUSTUM[p][1], c = FRUSTUM[p][2], d = FRUSTUM[p][3];
            float px = a >= 0.0F ? maxX : minX, py = b >= 0.0F ? maxY : minY, pz = c >= 0.0F ? maxZ : minZ;
            if (a * px + b * py + c * pz + d < 0.0F) return false;
        }
        return true;
    }

    /** Inteira dentro dos quatro lados da tela. */
    private static boolean isBoxInside(float minX, float minY, float maxY, float minZ, float size) {
        float maxX = minX + size, maxZ = minZ + size;
        for (int p = 0; p < 4; p++) {
            float a = FRUSTUM[p][0], b = FRUSTUM[p][1], c = FRUSTUM[p][2], d = FRUSTUM[p][3];
            float px = a >= 0.0F ? minX : maxX, py = b >= 0.0F ? minY : maxY, pz = c >= 0.0F ? minZ : maxZ;
            if (a * px + b * py + c * pz + d < 0.0F) return false;
        }
        return true;
    }

    private static boolean ensureShader() {
        if (shader != null && shader.isValid()) return true;
        if (shaderTried) return false;
        shaderTried = true;
        if (!GlCapabilities.isGl33Supported()) return false;
        shader = new ShaderProgram("/hyperion/shaders/lod.vert", "/hyperion/shaders/lod.frag");
        return shader.isValid();
    }

    private static boolean ensureRichShader() {
        if (richShader != null && richShader.isValid()) return true;
        if (richTried) return false;
        richTried = true;
        if (!GlCapabilities.isGl33Supported()) return false;
        richShader = new ShaderProgram("/hyperion/shaders/lod_sh.vert", "/hyperion/shaders/lod_sh.frag");
        return richShader.isValid();
    }
}