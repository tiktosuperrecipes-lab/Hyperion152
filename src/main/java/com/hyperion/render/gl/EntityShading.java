package com.hyperion.render.gl;

import java.nio.FloatBuffer;
import com.hyperion.core.HyperionConfig;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;

/**
 * Conteudo vanilla (entidades, tile entities, particulas, mao) com a iluminacao do Photon: um programa de
 * compatibilidade fica ligado do fim do passe opaco do terreno ate o passe translucido, e de novo durante a mao.
 * A saida e codificada no espaco "vanilla" que o composite linearizar (inversa de linearize()).
 */
public final class EntityShading {

    private static ShaderProgram shader;
    private static boolean tried = false, bound = false;
    private static final float[] MV = new float[16], INV = new float[16];
    private static final FloatBuffer INV_BUF = BufferUtils.createFloatBuffer(16);

    private EntityShading() {
    }

    public static void reset() {
        end();
        if (shader != null) { shader.destroy(); shader = null; }
        tried = false;
    }

    /** Liga o programa; hand = desenho da mao (posicao relativa aproximada pela camera). */
    public static void begin(boolean hand) {
        if (bound || !HyperionConfig.enableShaders || !PostProcessRenderer.isActiveThisFrame()) return;
        if (!tried) {
            tried = true;
            shader = new ShaderProgram("/hyperion/shaders/entity_sh.vert", "/hyperion/shaders/entity_sh.frag");
        }
        if (shader == null || !shader.isValid()) return;

        ShadowRenderer.bindShadowTexture(2);
        ShadowRenderer.bindShadowExtras(4, 5, 6);
        PhotonLightColors.bind(3);
        PhotonLightColors.bindCloudShadow(7);
        BlockLightVolume.bind(8);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);

        TerrainRenderer.applyFrameUniforms(shader);
        FloatBuffer mv = TerrainRenderer.getModelViewBuf();
        mv.rewind(); mv.get(MV); mv.rewind();
        PostProcessRenderer.invert4x4(MV, INV);
        INV_BUF.clear(); INV_BUF.put(INV); INV_BUF.flip();
        shader.setUniformMatrix4("u_InvModelView", INV_BUF);
        shader.setUniform1i("u_Hand", hand ? 1 : 0);
        bound = true;
    }

    public static void end() {
        if (!bound) return;
        bound = false;
        GL20.glUseProgram(0);
        ShadowRenderer.unbindShadowExtras(4, 5, 6);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
    }
}
