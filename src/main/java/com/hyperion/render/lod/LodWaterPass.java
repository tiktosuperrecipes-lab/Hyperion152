package com.hyperion.render.lod;

import java.nio.FloatBuffer;
import com.hyperion.core.HyperionConfig;
import com.hyperion.render.gl.GlCapabilities;
import com.hyperion.render.gl.PhotonAtmosphere;
import com.hyperion.render.gl.PostProcessRenderer;
import com.hyperion.render.gl.RealChunkMask;
import com.hyperion.render.gl.ShaderProgram;
import com.hyperion.render.gl.TerrainRenderer;
import net.minecraft.world.World;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

/**
 * Superficies de agua do LOD no G-buffer da agua (passe translucido do terreno), resolvidas pelo post_water
 * como a agua real: ondas, reflexo do ceu, absorcao pela espessura ate o fundo do LOD.
 */
final class LodWaterPass {

    private static final int SCENE_COLOR_UNIT = 10, SCENE_DEPTH_UNIT = 11, NOISE_UNIT = 9;

    private static ShaderProgram shader;
    private static boolean tried = false;
    private static String status = "water: idle";
    private static int drawnSectors, drawnVerts;

    private LodWaterPass() {
    }

    static boolean ensureShader() {
        if (shader != null && shader.isValid()) return true;
        if (tried) return false;
        tried = true;
        if (!GlCapabilities.isGl33Supported()) return false;
        shader = new ShaderProgram("/hyperion/shaders/lod_sh.vert", "/hyperion/shaders/lod_water.frag");
        return shader.isValid();
    }

    static void render(World world, float pt, LodSectors.SectorGpu[] a, int na, LodSectors.SectorGpu[] b, int nb,
            FloatBuffer mv, FloatBuffer proj, double camX, double camY, double camZ,
            float fadeNearStart, float realP10, float realP14) {
        if (!ensureShader()) { status = "water: no shader"; return; }
        if (na == 0 && nb == 0) { status = "water: no sectors"; return; }
        if (!PostProcessRenderer.beginLodWaterPass(SCENE_COLOR_UNIT, SCENE_DEPTH_UNIT)) {
            status = "water: gbuffer unavailable";
            return;
        }
        drawnSectors = 0; drawnVerts = 0;
        GL11.glEnable(GL11.GL_CULL_FACE);

        shader.bind();
        mv.rewind(); proj.rewind();
        shader.setUniformMatrix4("u_ModelView", mv);
        shader.setUniformMatrix4("u_Projection", proj);
        mv.rewind(); proj.rewind();
        LodRenderer.bindPhotonUniforms(shader, world, pt);
        shader.setUniform1i("u_PhLinear", 1);
        shader.setUniform1f("u_FadeNearStart", fadeNearStart);
        shader.setUniform1i("u_SceneColor", SCENE_COLOR_UNIT);
        shader.setUniform1i("u_SceneDepth", SCENE_DEPTH_UNIT);
        shader.setUniform1f("u_RealP10", realP10);
        shader.setUniform1f("u_RealP14", realP14);
        PhotonAtmosphere.bindTextures(-1, -1, -1, NOISE_UNIT);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        shader.setUniform1i("u_WaterNoise", NOISE_UNIT);
        shader.setUniform1f("u_WaterRain", world.getRainStrength(pt));
        shader.setUniform1f("u_Time", TerrainRenderer.getTimeSec());
        shader.setUniform3f("u_CamPos", wrap256(camX), wrap256(camY), wrap256(camZ));
        RealChunkMask.apply(shader, LodRenderer.MASK_UNIT, camX, camZ);

        draw(a, na, camX, camY, camZ);
        draw(b, nb, camX, camY, camZ);

        GL30.glBindVertexArray(0);
        GL20.glUseProgram(0);
        RealChunkMask.unbind(LodRenderer.MASK_UNIT);
        if (HyperionConfig.debugGlErrors) {
            status = "water: sectors=" + drawnSectors + " verts=" + drawnVerts + " glErr=" + GL11.glGetError();
        } else {
            status = "water: ok";
        }
        PostProcessRenderer.endLodWaterPass(SCENE_COLOR_UNIT, SCENE_DEPTH_UNIT);
    }

    private static void draw(LodSectors.SectorGpu[] list, int count, double camX, double camY, double camZ) {
        for (int i = 0; i < count; i++) {
            LodSectors.SectorGpu sec = list[i];
            int n = sec.vertexCount - sec.waterStart;
            if (n <= 0 || sec.vaoId == 0) continue;
            shader.setUniform3f("u_RegionOffset",
                    (float) ((double) (sec.sectorX << 6) - camX), (float) -camY,
                    (float) ((double) (sec.sectorZ << 6) - camZ));
            GL30.glBindVertexArray(sec.vaoId);
            GL11.glDrawArrays(GL11.GL_TRIANGLES, sec.waterStart, n);
            drawnSectors++;
            drawnVerts += n;
        }
    }

    static String debugInfo() {
        return status;
    }

    /** Mesmo envoltorio da camera que o TerrainRenderer usa para v_WorldPos (fase das ondas). */
    private static float wrap256(double v) {
        return (float) (v - Math.floor(v / 256.0D) * 256.0D);
    }
}
