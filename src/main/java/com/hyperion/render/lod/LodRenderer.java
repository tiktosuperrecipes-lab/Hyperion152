package com.hyperion.render.lod;

import java.nio.FloatBuffer;
import java.util.Arrays;
import java.util.Iterator;
import java.util.Map;
import com.hyperion.core.HyperionConfig;
import com.hyperion.core.HyperionStats;
import com.hyperion.render.gl.GlCapabilities;
import com.hyperion.render.gl.PostProcessRenderer;
import com.hyperion.render.gl.ShaderProgram;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.EntityLiving;
import net.minecraft.world.World;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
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

    private LodRenderer() {
    }

    public static void reset() {
        LodSectors.reset();
        LodExtractor.invalidateAtlasCache();
        LodStorage.flushAll();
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
    public static String getDebugInfo() { return LodSectors.debug(); }

    public static boolean render(EntityLiving viewer, double partialTicks) {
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
            LodSectors.tick(world, ((int) Math.floor(camX)) >> 4, ((int) Math.floor(camZ)) >> 4);
        }
        if (LodSectors.isEmpty()) { HyperionStats.lastLodDrawn = 0; return false; }

        MV_BUF.clear(); PROJ_BUF.clear(); FOG_BUF.clear();
        GL11.glGetFloat(GL11.GL_MODELVIEW_MATRIX, MV_BUF);
        GL11.glGetFloat(GL11.GL_PROJECTION_MATRIX, PROJ_BUF);
        GL11.glGetFloat(GL11.GL_FOG_COLOR, FOG_BUF);

        MV_BUF.get(MV_ARR); PROJ_BUF.get(PROJ_ARR);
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
        float fadeStartSq = fadeNearStart * fadeNearStart;
        float nearLimitSq = fadeNearEnd * fadeNearEnd;

        int opCount = 0, nearCount = 0;
        Iterator<Map.Entry<Long, LodSectors.SectorGpu>> it = LodSectors.sectors().entrySet().iterator();
        while (it.hasNext()) {
            LodSectors.SectorGpu sec = it.next().getValue();
            if (sec.vertexCount <= 0 || sec.vaoId == 0) continue;
            float minX = (float) ((double) (sec.sectorX << 6) - camX);
            float minZ = (float) ((double) (sec.sectorZ << 6) - camZ);
            float farX = Math.max(Math.abs(minX), Math.abs(minX + 64.0F));
            float farZ = Math.max(Math.abs(minZ), Math.abs(minZ + 64.0F));
            if (farX * farX + farZ * farZ < fadeStartSq) continue;

            float minY = (float) ((double) sec.minY - camY);
            float maxY = (float) ((double) sec.maxY - camY);
            if (!isSectorVisible(minX, minY, maxY, minZ)) continue;

            float cx = minX < 0.0F ? (minX + 64.0F < 0.0F ? minX + 64.0F : 0.0F) : minX;
            float cz = minZ < 0.0F ? (minZ + 64.0F < 0.0F ? minZ + 64.0F : 0.0F) : minZ;
            if (cx * cx + cz * cz <= nearLimitSq) {
                if (nearCount >= nearSectors.length) nearSectors = Arrays.copyOf(nearSectors, nearSectors.length << 1);
                nearSectors[nearCount++] = sec;
            } else {
                if (opCount >= opaqueSectors.length) opaqueSectors = Arrays.copyOf(opaqueSectors, opaqueSectors.length << 1);
                opaqueSectors[opCount++] = sec;
            }
        }

        if (opCount == 0 && nearCount == 0) {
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

        activeSh.bind();
        activeSh.setUniformMatrix4("u_ModelView", MV_BUF);
        activeSh.setUniformMatrix4("u_Projection", PROJ_BUF);
        activeSh.setUniform1i("u_Lightmap", 1);
        activeSh.setUniform4f("u_FogColor", FOG_BUF.get(0), FOG_BUF.get(1), FOG_BUF.get(2), FOG_BUF.get(3));
        activeSh.setUniform1f("u_FogStart", getFogStart());
        activeSh.setUniform1f("u_FogEnd", getFogEnd());
        activeSh.setUniform1f("u_FadeNearStart", fadeNearStart);
        activeSh.setUniform1f("u_FadeNearEnd", fadeNearEnd);
        if (useRich) applyLightUniforms(activeSh, world, (float) partialTicks);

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
                GL11.glColorMask(true, true, true, true);
                GL11.glDisable(GL11.GL_BLEND);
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
        GL11.glEnable(GL11.GL_ALPHA_TEST);
        if (!HyperionConfig.enableGlRenderer) mc.entityRenderer.disableLightmap(partialTicks);

        GL11.glClear(GL11.GL_DEPTH_BUFFER_BIT);
        int drawn = opCount + nearCount;
        HyperionStats.lastLodDrawn = drawn;
        return drawn > 0;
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

    private static void drawList(ShaderProgram sh, LodSectors.SectorGpu[] list, int count,
            double camX, double camY, double camZ) {
        for (int i = 0; i < count; i++) {
            LodSectors.SectorGpu sec = list[i];
            float offX = (float) ((double) (sec.sectorX << 6) - camX);
            float offY = (float) (-camY);
            float offZ = (float) ((double) (sec.sectorZ << 6) - camZ);
            sh.setUniform3f("u_RegionOffset", offX, offY, offZ);
            GL30.glBindVertexArray(sec.vaoId);
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, sec.vertexCount);
        }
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

    private static boolean isSectorVisible(float minX, float minY, float maxY, float minZ) {
        float maxX = minX + 64.0F, maxZ = minZ + 64.0F;
        for (int p = 0; p < 6; p++) {
            float a = FRUSTUM[p][0], b = FRUSTUM[p][1], c = FRUSTUM[p][2], d = FRUSTUM[p][3];
            float px = a >= 0.0F ? maxX : minX, py = b >= 0.0F ? maxY : minY, pz = c >= 0.0F ? maxZ : minZ;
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