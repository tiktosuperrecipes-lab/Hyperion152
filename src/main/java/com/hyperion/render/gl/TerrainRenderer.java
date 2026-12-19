package com.hyperion.render.gl;

import java.nio.FloatBuffer;
import java.util.Arrays;
import java.util.Locale;
import com.hyperion.core.HyperionConfig;
import com.hyperion.core.CpuTimers;
import com.hyperion.core.HyperionStats;
import com.hyperion.render.lod.LodOcclusion;
import com.hyperion.render.lod.LodUpdates;
import com.hyperion.render.lod.LodRenderer;
import net.minecraft.block.material.Material;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.EntityLiving;
import net.minecraft.world.World;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

public final class TerrainRenderer {

    private static final int MAX_FALLBACK_REBUILDS_PER_FRAME = 24;
    private static final long FALLBACK_BUDGET_NS = 1500000L;
    private static final long START_NS = System.nanoTime();

    private static ShaderProgram opaqueShader, cutoutShader;
    private static boolean shaderTried = false;
    private static ShaderProgram shOpaqueShader, shCutoutShader, shWaterShader;
    private static ShaderProgram shFallbackShader;
    private static boolean fallbackShTried;
    private static boolean richTried = false;

    private static RegionBuffer[] visibleOpaque = new RegionBuffer[1024];
    private static RegionBuffer[] visibleCutout = new RegionBuffer[1024];
    private static RegionBuffer[] visibleTrans = new RegionBuffer[512];
    private static RegionBuffer[] visibleFbSolid = new RegionBuffer[512];
    private static RegionBuffer[] visibleFbTrans = new RegionBuffer[256];
    private static int visOpaqueCount = 0, visCutoutCount = 0, visTransCount = 0;
    private static int visFbSolidCount = 0, visFbTransCount = 0;

    private static final FloatBuffer MODEL_VIEW_BUF = FrameState.modelViewBuf();
    private static final FloatBuffer PROJ_BUF = FrameState.projBuf();
    private static final FloatBuffer MVP_BUF = FrameState.mvpBuf();
    private static final float[][] FRUSTUM = FrameState.FRUSTUM;

    private static float cachedFogR, cachedFogG, cachedFogB, cachedFogA;
    private static float cachedFogStart, cachedFogEnd;
    // Nevoa vanilla aplicada no composite (fora do Photon): modo 0 nenhum, 1 linear, 2 exp, 3 exp2; meio 0 ar, 1 agua, 2 lava.
    private static int postFogMode = 0, postFogMedium = 0;
    private static float postFogStart, postFogEnd, postFogDensity;
    private static float lastTimeSec = 0.0F;
    private static boolean extendedFogActive = false;
    private static boolean shadowReadyThisFrame = false;

    public static boolean isShadowReadyThisFrame() { return shadowReadyThisFrame; }
    private static float lastWCamX, lastWCamY, lastWCamZ;
    private static double lastCamX, lastCamZ;
    private static final int REAL_MASK_UNIT = 12;

    /** Uniforms do Photon do quadro (luz, sombras, volume de luz) para outros programas (entidades, mao). */
    static void applyFrameUniforms(ShaderProgram sh) {
        bindCommonUniforms(sh, true, lastWCamX, lastWCamY, lastWCamZ, lastTimeSec);
    }
    private static int frameFbRebuilds = 0;
    private static long frameFbSpentNs = 0L;
    private static int fbRotate = 0;
    private static World lastWorld = null;
    private static double maxScanMs, maxSnapMs, maxUploadMs, maxFbMs, maxDrawMs, maxVisMs;

    private TerrainRenderer() {
    }

    public static void reset() {
        BlockLightVolume.reset();
        TerrainWork.reset();
        VisibilityCuller.reset();
        ShadowRenderer.reset();
        PostProcessRenderer.reset();
        visOpaqueCount = 0; visCutoutCount = 0; visTransCount = 0;
        visFbSolidCount = 0; visFbTransCount = 0;
        ChunkMesherPool.clearAll(); AnimatedTexTracker.reset(); RegionBuffer.resetDiag();
        frameFbRebuilds = 0; frameFbSpentNs = 0L; fbRotate = 0;
        shadowReadyThisFrame = false;
    }

    public static FloatBuffer getModelViewBuf() { return MODEL_VIEW_BUF; }
    public static FloatBuffer getProjBuf() { return PROJ_BUF; }
    public static float getTimeSec() { return lastTimeSec; }
    public static float getFogR() { return cachedFogR; }
    public static boolean isPostFog() { return postFogMode != 0; }
    public static int getPostFogMode() { return postFogMode; }
    public static int getPostFogMedium() { return postFogMedium; }
    public static float getPostFogStart() { return postFogStart; }
    public static float getPostFogEnd() { return postFogEnd; }
    public static float getPostFogDensity() { return postFogDensity; }

    /** Uniforms de lib/ph_vanilla_fog.glsl. */
    static void applyPostFogUniforms(ShaderProgram sh) {
        sh.setUniform1i("u_FogMode", postFogMode);
        sh.setUniform4f("u_FogParams", postFogStart, postFogEnd, postFogDensity, (float) postFogMedium);
        sh.setUniform3f("u_FogColor", cachedFogR, cachedFogG, cachedFogB);
    }
    public static float getFogG() { return cachedFogG; }
    public static float getFogB() { return cachedFogB; }

    public static boolean isActive() {
        return HyperionConfig.enableGlRenderer
                && opaqueShader != null && opaqueShader.isValid()
                && cutoutShader != null && cutoutShader.isValid();
    }

    public static boolean wasBusyThisFrame() { return TerrainWork.wasBusy(); }

    public static String getDebugInfo() {
        String shStatus;
        if (!HyperionConfig.enableShaders) {
            shStatus = "OFF";
        } else {
            boolean richOk = shOpaqueShader != null && shOpaqueShader.isValid()
                    && shCutoutShader != null && shCutoutShader.isValid()
                    && shWaterShader != null && shWaterShader.isValid();
            shStatus = richOk ? ("ON(" + ShadowRenderer.getDiag() + ",pp=" + (PostProcessRenderer.isReady() ? 1 : 0) + ")") : "ERR";
        }
        return TerrainWork.getDebugInfo() + " | sh=" + shStatus;
    }

    public static String consumePerfReport() {
        String s = String.format(Locale.ENGLISH,
                "scan=%.2f snap=%.2f up=%.2f vis=%.2f fb=%.2f draw=%.2f light=%.2f ms pcull=%d",
                maxScanMs, maxSnapMs, maxUploadMs, maxVisMs, maxFbMs, maxDrawMs,
                BlockLightVolume.consumeSnapshotMs(), ParticleCuller.consumeCulled());
        maxScanMs = 0.0D; maxSnapMs = 0.0D; maxVisMs = 0.0D; maxUploadMs = 0.0D; maxFbMs = 0.0D; maxDrawMs = 0.0D;
        return s;
    }

    public static String inspectFallbackAt(int wx, int wy, int wz) { return TerrainWork.inspectFallbackAt(wx, wy, wz); }
    public static void markBlocksDirty(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        TerrainWork.markBlocksDirty(minX, minY, minZ, maxX, maxY, maxZ);
        LodUpdates.blocksChanged(minX, minZ, maxX, maxZ);
    }

    public static int renderPass(EntityLiving viewer, int pass, double partialTicks) {
        Minecraft mc = Minecraft.getMinecraft();
        World world = mc != null ? mc.theWorld : null;
        if (world == null || viewer == null) return 0;
        if (world != lastWorld) { reset(); lastWorld = world; }
        if (!ensureShaders()) { VisibilityCuller.reset(); return -1; }
        if (pass != 0) GpuTimers.mark(GpuTimers.ENTITIES);

        double camX = viewer.lastTickPosX + (viewer.posX - viewer.lastTickPosX) * partialTicks;
        double camY = viewer.lastTickPosY + (viewer.posY - viewer.lastTickPosY) * partialTicks;
        double camZ = viewer.lastTickPosZ + (viewer.posZ - viewer.lastTickPosZ) * partialTicks;

        if (pass == 0) {
            frameFbRebuilds = 0;
            frameFbSpentNs = 0L;
            lastTimeSec = (float) (((System.nanoTime() - START_NS) / 1000000000.0D) % 3600.0D);
            int camCx = ((int) Math.floor(camX)) >> 4, camCz = ((int) Math.floor(camZ)) >> 4;
            int radius = getRenderRadiusChunks(mc);
            TerrainWork.tick(world, camCx, camCz, camY, radius, mc.gameSettings.ambientOcclusion > 0);
            maxScanMs = Math.max(maxScanMs, TerrainWork.lastScanNs / 1000000.0D);
            maxSnapMs = Math.max(maxSnapMs, TerrainWork.lastSnapNs / 1000000.0D);
            maxUploadMs = Math.max(maxUploadMs, TerrainWork.lastUploadNs / 1000000.0D);
            FrameState.ensureMatrices();
            HandheldLight.update(world, camX, camY, camZ, partialTicks);
            readFogState(viewer);
            long visStart = System.nanoTime();
            VisibilityCuller.compute(camX, camY, camZ, radius, FRUSTUM);
            long visNs = System.nanoTime() - visStart;
            maxVisMs = Math.max(maxVisMs, visNs / 1000000.0D);
            CpuTimers.add(CpuTimers.VIS, visNs);
            collectAndSortVisible(camX, camY, camZ, camCx, camCz, radius);
            shadowReadyThisFrame = HyperionConfig.enableShaders && ensureRichShaders()
                    && ShadowRenderer.renderShadowPass(mc, world, camX, camY, camZ, (float) partialTicks);
            GpuTimers.mark(GpuTimers.SHADOW);
        } else if (visTransCount == 0 && visFbTransCount == 0 && !LodRenderer.hasWaterThisFrame()) {
            return 0;
        }

        if (extendedFogActive) {
            GL11.glFogf(GL11.GL_FOG_START, cachedFogStart);
            GL11.glFogf(GL11.GL_FOG_END, cachedFogEnd);
        }

        long drawStart = System.nanoTime();
        GL11.glEnable(GL11.GL_DEPTH_TEST);
        GL11.glEnable(GL11.GL_CULL_FACE);
        GL11.glEnable(GL11.GL_ALPHA_TEST);
        GL11.glAlphaFunc(GL11.GL_GREATER, 0.1F);
        GL11.glDisable(GL11.GL_LIGHTING);
        if (pass == 0) {
            GL11.glDepthMask(true);
            GL11.glDisable(GL11.GL_BLEND);
        } else {
            GL11.glDepthMask(false);
            GL11.glColorMask(true, true, true, false);
            GL11.glEnable(GL11.GL_BLEND);
            GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        }

        mc.entityRenderer.enableLightmap(partialTicks);
        GL11.glEnable(GL11.GL_TEXTURE_2D);
        mc.renderEngine.bindTexture("/terrain.png");

        boolean useRich = HyperionConfig.enableShaders && ensureRichShaders();
        boolean boundShadow = false;
        if (useRich && ShadowRenderer.hasDepthTex()) {
            ShadowRenderer.bindShadowTexture(2);
            ShadowRenderer.bindShadowExtras(4, 5, 6);
            boundShadow = true;
        }
        if (useRich) {
            PhotonLightColors.bind(3);
            PhotonLightColors.bindCloudShadow(7);
            if (pass == 0 && HyperionConfig.enableColoredLight) BlockLightVolume.update(world, camX, camY, camZ);
            BlockLightVolume.bind(8);
            BlockLightVolume.captureOrigin(camX, camY, camZ);
        }
        float wCamX = wrap256(camX), wCamY = wrap256(camY), wCamZ = wrap256(camZ);
        lastWCamX = wCamX; lastWCamY = wCamY; lastWCamZ = wCamZ;
        lastCamX = camX; lastCamZ = camZ;

        int drawCalls = 0, drawnRegions = 0;
        if (pass == 0) {
            GpuTimers.mark(GpuTimers.TERRAIN_PREP);
            if (visOpaqueCount > 0) {
                ShaderProgram sh = useRich ? shOpaqueShader : opaqueShader;
                bindCommonUniforms(sh, useRich, wCamX, wCamY, wCamZ, lastTimeSec);
                GrassSide.applyUniform(sh);
                for (int i = 0; i < visOpaqueCount; i++) {
                    RegionBuffer reg = visibleOpaque[i];
                    int mask = VisibilityCuller.getRegionVisibleMask(reg.regionX, reg.regionY, reg.regionZ);
                    int d = reg.drawSolidOpaque(sh, mask, camX, camY, camZ);
                    if (d > 0) { drawCalls += d; drawnRegions++; }
                }
            }
            GpuTimers.mark(GpuTimers.OPAQUE);
            if (visCutoutCount > 0) {
                ShaderProgram sh = useRich ? shCutoutShader : cutoutShader;
                bindCommonUniforms(sh, useRich, wCamX, wCamY, wCamZ, lastTimeSec);
                sh.setUniform1f("u_AlphaCutoff", 0.1F);
                for (int i = 0; i < visCutoutCount; i++) {
                    RegionBuffer reg = visibleCutout[i];
                    int mask = VisibilityCuller.getRegionVisibleMask(reg.regionX, reg.regionY, reg.regionZ);
                    int d = reg.drawSolidCutout(sh, mask, camX, camY, camZ);
                    if (d > 0) { drawCalls += d; drawnRegions++; }
                }
            }
            GL20.glUseProgram(0);
            GL30.glBindVertexArray(0);
            LodOcclusion.test();
            GpuTimers.mark(GpuTimers.CUTOUT);
        } else if (visTransCount > 0 || LodRenderer.hasWaterThisFrame()) {
            ShaderProgram sh = useRich ? shWaterShader : opaqueShader;
            boolean gbuf = useRich && PostProcessRenderer.beginTranslucentPass();
            // Agua do LOD primeiro: a agua real (com teste de profundidade) sobrescreve onde estiver na frente.
            if (gbuf) LodRenderer.renderWaterGbuffer();
            // G-buffer guarda so o mais proximo: sem culling a superficie da agua tambem aparece vista de baixo.
            if (gbuf) GL11.glDisable(GL11.GL_CULL_FACE);
            bindCommonUniforms(sh, useRich, wCamX, wCamY, wCamZ, lastTimeSec);
            if (useRich) {
                sh.setUniform1i("u_TransPass", gbuf ? 1 : 0);
                PhotonAtmosphere.bindTextures(-1, -1, -1, 9); // noisetex das ondas
                sh.setUniform1i("u_WaterNoise", 9);
                sh.setUniform1f("u_WaterRain", world.getRainStrength((float) partialTicks));
                net.minecraft.util.Icon portal = net.minecraft.block.Block.portal.getBlockTextureFromSide(0);
                if (portal != null) sh.setUniform4f("u_PortalTile", portal.getMinU(), portal.getMinV(),
                        portal.getMaxU() - portal.getMinU(), portal.getMaxV() - portal.getMinV());
            }
            for (int i = 0; i < visTransCount; i++) {
                RegionBuffer reg = visibleTrans[i];
                int mask = VisibilityCuller.getRegionVisibleMask(reg.regionX, reg.regionY, reg.regionZ);
                int d = reg.drawTranslucent(sh, mask, camX, camY, camZ);
                if (d > 0) { drawCalls += d; drawnRegions++; }
            }
            GL11.glEnable(GL11.GL_CULL_FACE);
            // Segunda camada da agua (espessura real do volume para a absorcao em post_water).
            ShaderProgram back = gbuf ? PostProcessRenderer.beginWaterBackFaces(MVP_BUF) : null;
            if (back != null) {
                for (int i = 0; i < visTransCount; i++) {
                    RegionBuffer reg = visibleTrans[i];
                    int mask = VisibilityCuller.getRegionVisibleMask(reg.regionX, reg.regionY, reg.regionZ);
                    reg.drawTranslucent(back, mask, camX, camY, camZ);
                }
                PostWater.endBackFaces();
            }
            GL20.glUseProgram(0);
            GL30.glBindVertexArray(0);
            if (gbuf) {
                PostProcessRenderer.endTranslucentPass();
                GL11.glDepthMask(false);
                GL11.glColorMask(true, true, true, false);
                GL11.glEnable(GL11.GL_BLEND);
            }
        }

        long fbStart = System.nanoTime();
        RegionBuffer[] fbList = pass == 0 ? visibleFbSolid : visibleFbTrans;
        int fbCount = pass == 0 ? visFbSolidCount : visFbTransCount;
        int fbDrawn = 0;
        boolean fbShaderBound = false;
        if (fbCount > 0) {
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
            GL11.glColor4f(1.0F, 1.0F, 1.0F, 1.0F);
            GL11.glShadeModel(GL11.GL_SMOOTH);
            // Os dois passes usam o mesmo shader: blocos de mod desenhados nos dois ficam com a mesma profundidade.
            if (useRich && ensureFallbackShader()) {
                bindCommonUniforms(shFallbackShader, true, wCamX, wCamY, wCamZ, lastTimeSec);
                shFallbackShader.setUniform1f("u_AlphaCutoff", pass == 0 ? 0.1F : 0.004F);
                shFallbackShader.setUniform1i("u_FallbackTrans", pass == 0 ? 0 : 1);
                fbShaderBound = true;
                boolean split = pass != 0 && PostProcessRenderer.beginFallbackCoverage();
                shFallbackShader.setUniform1i("u_FbSplit", split ? 1 : 0);
                shFallbackShader.setUniform1i("u_FbTransDepth", 10);
                shFallbackShader.setUniform1i("u_FbTransData", 11);
                PostProcessRenderer.bindTex(10, split ? PostWater.depthTex() : 0);
                PostProcessRenderer.bindTex(11, split ? PostWater.dataTex() : 0);
                GL13.glActiveTexture(GL13.GL_TEXTURE0);
            }

            if (fbRotate >= fbCount) fbRotate = 0;
            int startRot = fbRotate, rebuildsNow = 0;
            for (int k = 0; k < fbCount; k++) {
                int idx = startRot + k;
                if (idx >= fbCount) idx -= fbCount;
                RegionBuffer reg = fbList[idx];
                int mask = VisibilityCuller.getRegionVisibleMask(reg.regionX, reg.regionY, reg.regionZ);
                long used = frameFbSpentNs + (System.nanoTime() - fbStart);
                boolean allowRebuild = frameFbRebuilds < MAX_FALLBACK_REBUILDS_PER_FRAME
                        && used < FALLBACK_BUDGET_NS;
                int res = reg.drawFallback(world, pass, mask, camX, camY, camZ, allowRebuild);
                if ((res & 1) != 0) { frameFbRebuilds++; rebuildsNow++; }
                if ((res & 2) != 0) fbDrawn++;
            }
            if (rebuildsNow > 0) fbRotate = (startRot + rebuildsNow) % fbCount;
        }
        if (fbShaderBound) {
            GL20.glUseProgram(0);
            PostProcessRenderer.endFallbackCoverage();
            PostProcessRenderer.bindTex(10, 0);
            PostProcessRenderer.bindTex(11, 0);
            GL13.glActiveTexture(GL13.GL_TEXTURE0);
        }
        if (boundShadow) {
            ShadowRenderer.unbindShadowExtras(4, 5, 6);
            GL13.glActiveTexture(GL13.GL_TEXTURE2);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            GL13.glActiveTexture(GL13.GL_TEXTURE0);
        }
        GpuTimers.mark(pass == 0 ? GpuTimers.FALLBACK : GpuTimers.TRANSLUCENT);
        long fbEnd = System.nanoTime();
        long fbPassNs = fbEnd - fbStart;
        frameFbSpentNs += fbPassNs;
        CpuTimers.add(CpuTimers.FB, fbPassNs);
        maxFbMs = Math.max(maxFbMs, fbPassNs / 1000000.0D);
        maxDrawMs = Math.max(maxDrawMs, (fbEnd - drawStart) / 1000000.0D);

        if (pass != 0) {
            GL11.glColorMask(true, true, true, true);
            GL11.glDepthMask(true);
        }
        GL11.glColor4f(1.0F, 1.0F, 1.0F, 1.0F);
        mc.entityRenderer.disableLightmap(partialTicks);
        if (pass == 0) {
            HyperionStats.lastDrawCalls = drawCalls;
            HyperionStats.lastChunksDrawn = drawnRegions;
            return drawnRegions;
        }
        return drawnRegions > 0 ? drawnRegions : (fbDrawn > 0 ? 1 : 0);
    }

    private static float wrap256(double v) { return (float) (v - Math.floor(v / 256.0D) * 256.0D); }

    private static void bindCommonUniforms(ShaderProgram sh, boolean rich,
            float wCamX, float wCamY, float wCamZ, float timeSec) {
        sh.bind();
        sh.setUniformMatrix4("u_ModelView", MODEL_VIEW_BUF);
        sh.setUniformMatrix4("u_Projection", PROJ_BUF);
        sh.setUniform1i("u_BlockAtlas", 0);
        sh.setUniform1i("u_Lightmap", 1);
        sh.setUniform4f("u_FogColor", cachedFogR, cachedFogG, cachedFogB, cachedFogA);
        sh.setUniform1f("u_FogStart", cachedFogStart);
        sh.setUniform1f("u_FogEnd", cachedFogEnd);
        HandheldLight.applyUniforms(sh);
        if (rich) {
            sh.setUniform3f("u_CamPos", wCamX, wCamY, wCamZ);
            sh.setUniform1f("u_Time", timeSec);
            sh.setUniform1i("u_ShadowMap", 2);
            sh.setUniform1i("u_PhColors", 3);
            sh.setUniform1i("u_ShadowMapOpaque", 4);
            sh.setUniform1i("u_ShadowColor", 5);
            sh.setUniform1i("u_ShadowDepth", 6);
            sh.setUniform1i("u_CloudShadow", 7);
            sh.setUniform1f("u_FrameOffset", PostTemporal.frameOffset());
            RealChunkMask.applyFade(sh, REAL_MASK_UNIT, lastCamX, lastCamZ);
            sh.setUniform1i("u_Debug", DebugView.mode());
            BlockLightVolume.applyUniforms(sh, 8);
            sh.setUniform1f("u_ShadowDepthRange", ShadowRenderer.getDepthRangeBlocks());
            sh.setUniform3f("u_CloudShadowDir",
                    ShadowRenderer.getLightDirX(), ShadowRenderer.getLightDirY(), ShadowRenderer.getLightDirZ());
            sh.setUniform1i("u_PhLinear", PostProcessRenderer.isReady() ? 1 : 0);
            sh.setUniform1i("u_ShadowValid", shadowReadyThisFrame ? 1 : 0);
            sh.setUniform1f("u_ShadowDist", ShadowRenderer.getShadowDistance());
            sh.setUniform1f("u_ShadowRes", (float) ShadowRenderer.getShadowResolution());
            if (shadowReadyThisFrame) sh.setUniformMatrix4("u_ShadowMatrix", ShadowRenderer.getShadowMatrix());
            sh.setUniform3f("u_LightDir",
                    ShadowRenderer.getLightDirX(), ShadowRenderer.getLightDirY(), ShadowRenderer.getLightDirZ());
            sh.setUniform1f("u_SunStrength", ShadowRenderer.getSunStrength());
            sh.setUniform1f("u_DayFactor", ShadowRenderer.getDayFactor());
        }
    }

    private static void collectAndSortVisible(double camX, double camY, double camZ, int camCx, int camCz, int radius) {
        visOpaqueCount = 0; visCutoutCount = 0; visTransCount = 0;
        visFbSolidCount = 0; visFbTransCount = 0;
        int culledRegions = 0;

        for (RegionBuffer reg : TerrainWork.regions()) {
            if (reg.isEmpty()) continue;
            // Mesmo recorte da RealChunkMask: alem dele quem desenha e o LOD.
            if (!RealChunkMask.regionInRange(reg.regionX, reg.regionZ, camCx, camCz, radius)) continue;
            if (!isRegionVisible(reg, camX, camY, camZ)) { culledRegions++; continue; }
            if (VisibilityCuller.getRegionVisibleMask(reg.regionX, reg.regionY, reg.regionZ) == 0) {
                culledRegions++; continue;
            }
            float dx = (float) ((double) ((reg.regionX << 5) + 16) - camX);
            float dy = (float) ((double) ((reg.regionY << 5) + 16) - camY);
            float dz = (float) ((double) ((reg.regionZ << 5) + 16) - camZ);
            reg.sortDistSq = dx * dx + dy * dy + dz * dz;

            if (reg.hasOpaque()) { visibleOpaque = ensureCapacity(visibleOpaque, visOpaqueCount + 1); visibleOpaque[visOpaqueCount++] = reg; }
            if (reg.hasCutout()) { visibleCutout = ensureCapacity(visibleCutout, visCutoutCount + 1); visibleCutout[visCutoutCount++] = reg; }
            if (reg.hasTranslucent()) { visibleTrans = ensureCapacity(visibleTrans, visTransCount + 1); visibleTrans[visTransCount++] = reg; }
            if (reg.hasAnyFallbackWork(0)) { visibleFbSolid = ensureCapacity(visibleFbSolid, visFbSolidCount + 1); visibleFbSolid[visFbSolidCount++] = reg; }
            if (reg.hasAnyFallbackWork(1)) { visibleFbTrans = ensureCapacity(visibleFbTrans, visFbTransCount + 1); visibleFbTrans[visFbTransCount++] = reg; }
        }
        HyperionStats.lastChunksCulled = culledRegions;

        if (visOpaqueCount > 1) sortByDist(visibleOpaque, 0, visOpaqueCount - 1, true);
        if (visCutoutCount > 1) sortByDist(visibleCutout, 0, visCutoutCount - 1, true);
        if (visTransCount > 1) sortByDist(visibleTrans, 0, visTransCount - 1, false);
    }

    private static void sortByDist(RegionBuffer[] arr, int lo, int hi, boolean ascending) {
        if (lo >= hi) return;
        int i = lo, j = hi;
        float pivot = arr[(lo + hi) >>> 1].sortDistSq;
        while (i <= j) {
            if (ascending) { while (arr[i].sortDistSq < pivot) i++; while (arr[j].sortDistSq > pivot) j--; }
            else { while (arr[i].sortDistSq > pivot) i++; while (arr[j].sortDistSq < pivot) j--; }
            if (i <= j) { RegionBuffer tmp = arr[i]; arr[i] = arr[j]; arr[j] = tmp; i++; j--; }
        }
        if (lo < j) sortByDist(arr, lo, j, ascending);
        if (i < hi) sortByDist(arr, i, hi, ascending);
    }

    private static RegionBuffer[] ensureCapacity(RegionBuffer[] arr, int minCap) {
        if (arr.length >= minCap) return arr;
        int newCap = arr.length << 1;
        return Arrays.copyOf(arr, newCap < minCap ? minCap : newCap);
    }

    private static boolean ensureShaders() {
        if (!HyperionConfig.enableGlRenderer) return false;
        if (opaqueShader != null && opaqueShader.isValid() && cutoutShader != null && cutoutShader.isValid()) return true;
        if (shaderTried) return false;
        shaderTried = true;
        if (!GlCapabilities.isGl33Supported()) return false;
        opaqueShader = new ShaderProgram("/hyperion/shaders/terrain.vert", "/hyperion/shaders/terrain_opaque.frag");
        cutoutShader = new ShaderProgram("/hyperion/shaders/terrain.vert", "/hyperion/shaders/terrain.frag");
        return opaqueShader.isValid() && cutoutShader.isValid();
    }

    private static boolean ensureRichShaders() {
        if (shOpaqueShader != null && shOpaqueShader.isValid()
                && shCutoutShader != null && shCutoutShader.isValid()
                && shWaterShader != null && shWaterShader.isValid()) return true;
        if (richTried) return false;
        richTried = true;
        if (!GlCapabilities.isGl33Supported()) return false;
        shOpaqueShader = new ShaderProgram("/hyperion/shaders/terrain_sh.vert", "/hyperion/shaders/terrain_sh_opaque.frag");
        shCutoutShader = new ShaderProgram("/hyperion/shaders/terrain_sh_cutout.vert", "/hyperion/shaders/terrain_sh_cutout.frag");
        shWaterShader = new ShaderProgram("/hyperion/shaders/terrain_sh.vert", "/hyperion/shaders/terrain_sh_water.frag");
        return shOpaqueShader.isValid() && shCutoutShader.isValid() && shWaterShader.isValid();
    }

    private static boolean ensureFallbackShader() {
        if (shFallbackShader != null && shFallbackShader.isValid()) return true;
        if (fallbackShTried) return false;
        fallbackShTried = true;
        shFallbackShader = new ShaderProgram("/hyperion/shaders/terrain_sh_fallback.vert", "/hyperion/shaders/terrain_sh_cutout.frag");
        return shFallbackShader.isValid();
    }

    private static int getRenderRadiusChunks(Minecraft mc) {
        if (mc.gameSettings.renderDistance < 1) mc.gameSettings.renderDistance = 1; // maximo de 8 chunks
        int chunks = 16 >> mc.gameSettings.renderDistance;
        return chunks < 2 ? 2 : chunks;
    }

    private static void readFogState(EntityLiving viewer) {
        cachedFogR = FrameState.fogR(); cachedFogG = FrameState.fogG();
        cachedFogB = FrameState.fogB(); cachedFogA = FrameState.fogA();
        boolean linear = FrameState.fogMode() == GL11.GL_LINEAR;
        boolean underwater = viewer.isInsideOfMaterial(Material.water) || viewer.isInsideOfMaterial(Material.lava);
        if (PhotonAtmosphere.isActive()) {
            // Nevoa vanilla desligada: a nevoa aerea e aplicada no composite (terreno e LOD iguais).
            cachedFogStart = 1.0e6F; cachedFogEnd = 1.0e6F + 1.0F; extendedFogActive = true;
        } else if (LodRenderer.isActive() && linear && !underwater) {
            cachedFogStart = LodRenderer.getFogStart(); cachedFogEnd = LodRenderer.getFogEnd(); extendedFogActive = true;
        } else {
            cachedFogStart = FrameState.fogStart(); cachedFogEnd = FrameState.fogEnd(); extendedFogActive = false;
        }
        postFogMode = 0;
        if (!PhotonAtmosphere.isActive() && HyperionConfig.enableShaders && PostProcessRenderer.isReady()
                && FrameState.fogEnabled()) {
            int mode = FrameState.fogMode();
            postFogMode = mode == GL11.GL_LINEAR ? 1 : mode == GL11.GL_EXP ? 2 : 3;
            postFogMedium = viewer.isInsideOfMaterial(Material.water) ? 1 : viewer.isInsideOfMaterial(Material.lava) ? 2 : 0;
            postFogStart = cachedFogStart; postFogEnd = cachedFogEnd;
            postFogDensity = FrameState.fogDensity();
            // Terreno, LOD e entidades sem nevoa propria: o composite aplica pela profundidade.
            cachedFogStart = 1.0e6F; cachedFogEnd = 1.0e6F + 1.0F; extendedFogActive = true;
        }
        if (HyperionConfig.enableShaders && PostProcessRenderer.isReady() && viewer.isInsideOfMaterial(Material.water)) {
            // Agua: nevoa EXP vanilla (start/end lineares invalidos); o composite aplica a nevoa da agua do Photon.
            cachedFogStart = 1.0e6F; cachedFogEnd = 1.0e6F + 1.0F; extendedFogActive = true;
        }
    }

    private static boolean isRegionVisible(RegionBuffer reg, double camX, double camY, double camZ) {
        float minX = (float) ((double) (reg.regionX << 5) - camX);
        float minY = (float) ((double) (reg.regionY << 5) - camY);
        float minZ = (float) ((double) (reg.regionZ << 5) - camZ);
        return FrameState.isRelBoxInFrustum(minX, minY, minZ, minX + 32.0F, minY + 32.0F, minZ + 32.0F);
    }
}