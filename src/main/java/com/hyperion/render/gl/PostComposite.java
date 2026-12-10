package com.hyperion.render.gl;

import java.nio.FloatBuffer;
import com.hyperion.core.HyperionConfig;
import net.minecraft.world.World;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

/** Passo 2 do pos-processo: composite (ceu, nuvens, nevoa) em HDR linear no FBO/viewport ja ligados. */
final class PostComposite {

    private PostComposite() {
    }

    static void draw(ShaderProgram cs, World world, boolean photon, boolean vl, boolean hasHand,
            int sceneColorTex, int worldDepth, int envCloudTex, int envAoTex, int handDepth, int sceneCovTex, int hw, int hh,
            double camX, double camY, double camZ, FloatBuffer mvBuf, FloatBuffer prBuf, FloatBuffer invProj, FloatBuffer invView) {
        PostProcessRenderer.bindTex(0, sceneColorTex);
        PostProcessRenderer.bindTex(1, worldDepth);
        PostProcessRenderer.bindTex(2, envCloudTex);
        PostProcessRenderer.bindTex(3, envAoTex);
        PostProcessRenderer.bindTex(4, handDepth);
        PostProcessRenderer.bindTex(9, PostWater.hasFrame() ? PostWater.dataTex() : 0);
        PostProcessRenderer.bindTex(10, PostWater.hasFrame() ? PostWater.depthTex() : 0);
        PostProcessRenderer.bindTex(11, sceneCovTex);
        PhotonAtmosphere.bindTextures(5, -1, -1, 6);

        cs.bind();
        cs.setUniform1i("u_FbCovTex", 11);
        cs.setUniform1i("u_SceneTex", 0);
        cs.setUniform1i("u_DepthTex", 1);
        cs.setUniform1i("u_CloudTex", 2);
        cs.setUniform1i("u_AoTex", 3);
        cs.setUniform1i("u_HandDepth", 4);
        cs.setUniform1i("u_TransData", 9);
        cs.setUniform1i("u_TransDepth", 10);
        cs.setUniform1i("u_HasTrans", PostWater.hasFrame() ? 1 : 0);
        cs.setUniform1i("u_HasHand", hasHand ? 1 : 0);
        PhotonAtmosphere.applyUniforms(cs, 5, 6);
        cs.setUniformMatrix4("u_InvProj", invProj);
        cs.setUniformMatrix4("u_InvView", invView);
        cs.setUniform3f("u_CamPos", (float) camX, (float) camY, (float) camZ);
        cs.setUniform1i("u_PhotonActive", photon ? 1 : 0);
        cs.setUniform1i("u_Debug", DebugView.mode());
        cs.setUniform1i("u_VlActive", vl ? 1 : 0);
        cs.setUniform1f("u_FarDist", PhotonAtmosphere.getFarDist());
        cs.setUniform2f("u_EnvTexel", 1.0F / (float) hw, 1.0F / (float) hh);
        cs.setUniform1f("u_FrameOffset", PostTemporal.frameOffset());
        cs.setUniform1i("u_SkyExtras", HyperionConfig.enableSkyExtras ? 1 : 0);
        TerrainRenderer.applyPostFogUniforms(cs);
        cs.setUniform1i("u_Dimension", world.provider != null ? world.provider.dimensionId : 0);
        cs.setUniformMatrix4("u_Proj", prBuf);
        cs.setUniformMatrix4("u_View", mvBuf);
        cs.setUniform3f("u_LightDir",
                ShadowRenderer.getLightDirX(), ShadowRenderer.getLightDirY(), ShadowRenderer.getLightDirZ());
        boolean shadowOk = TerrainRenderer.isShadowReadyThisFrame();
        cs.setUniform1i("u_ShadowValid", shadowOk ? 1 : 0);
        cs.setUniform1f("u_ShadowDist", ShadowRenderer.getShadowDistance());
        if (shadowOk) cs.setUniformMatrix4("u_ShadowMatrix", ShadowRenderer.getShadowMatrix());
        prBuf.rewind(); mvBuf.rewind();
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 6);
        PostProcessRenderer.bindTex(11, 0);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        PhotonAtmosphere.unbindTextures(5, 6);
    }
}
