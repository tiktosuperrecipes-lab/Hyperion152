package com.hyperion.render.lod;

import java.nio.FloatBuffer;
import com.hyperion.core.HyperionConfig;
import com.hyperion.render.gl.FrameState;
import com.hyperion.render.gl.ShaderProgram;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL33;

/**
 * Pula os grupos do LOD totalmente tapados pelo terreno real. Depois dos blocos solidos e recortados (a profundidade so
 * tem terreno real e os furos de vidro e folhas continuam abertos) a GPU testa a caixa de cada grupo; a resposta vale
 * para os quadros seguintes. Agua, translucidos, blocos com modelo de mod e entidades nunca escondem nada.
 */
public final class LodOcclusion {

    /** Testes seguidos sem nenhum pixel ate esconder; um pixel ja traz de volta. */
    private static final int HIDE_AFTER = 3;
    /** Folga da caixa (blocos + fracao da distancia): o grupo volta um pouco antes de aparecer na quina da parede. */
    private static final float MARGIN = 4.0F, MARGIN_XZ = 0.06F, MARGIN_Y = 0.03F;
    /** Giro por quadro (cosseno de ~0,5 grau) a partir do qual grupos cortados pela borda da tela sao desenhados. */
    private static final float TURNING = 0.99996F;

    private static ShaderProgram shader;
    private static boolean tried = false;
    private static int vao = 0;

    private static LodGroups.Group[] candidates = new LodGroups.Group[128];
    private static int candidateCount = 0, hiddenCount = 0;
    private static boolean active = false, turning = false, tested = false;
    private static int frame = 0;
    private static double camX, camY, camZ;
    private static float dirX, dirY, dirZ;

    private LodOcclusion() {
    }

    static String debug() {
        return active ? "ocl=" + hiddenCount + "/" + candidateCount : "ocl=off";
    }

    static int hiddenCount() { return hiddenCount; }

    /** Antes de escolher o que desenhar. mv: matriz de visao do quadro. */
    static void beginFrame(float[] mv, double x, double y, double z) {
        frame++;
        double dx = x - camX, dy = y - camY, dz = z - camZ;
        boolean jumped = dx * dx + dy * dy + dz * dz > 16.0D;
        camX = x; camY = y; camZ = z;
        turning = mv[2] * dirX + mv[6] * dirY + mv[10] * dirZ < TURNING;
        dirX = mv[2]; dirY = mv[6]; dirZ = mv[10];
        // Sem teste no quadro anterior ou depois de um teletransporte as respostas nao valem.
        active = HyperionConfig.enableLodOcclusion && HyperionConfig.enableGlRenderer && tested && !jumped;
        tested = false;
        candidateCount = 0;
        hiddenCount = 0;
    }

    /** Fora da tela: ao voltar comeca visivel. */
    static void outOfView(LodGroups.Group g) {
        g.hidden = false;
        g.zeros = 0;
        if (g.pending) g.discard = true;
    }

    /** Grupo na tela: entra no teste deste quadro; true se os anteriores dizem que esta tapado. */
    static boolean isHidden(LodGroups.Group g, boolean fullyInView) {
        if (candidateCount == candidates.length) {
            candidates = java.util.Arrays.copyOf(candidates, candidateCount << 1);
        }
        candidates[candidateCount++] = g;
        if (!active) outOfView(g);
        if (g.pending && GL15.glGetQueryObjectui(g.query, GL15.GL_QUERY_RESULT_AVAILABLE) != 0) {
            boolean seen = GL15.glGetQueryObjectui(g.query, GL15.GL_QUERY_RESULT) != 0;
            g.pending = false;
            if (g.discard) {
                g.discard = false;
            } else if (seen) {
                g.zeros = 0;
                g.hidden = false;
            } else if (++g.zeros >= HIDE_AFTER) {
                g.hidden = true;
            }
        }
        // Girando, a parte do grupo que estava fora da tela pode entrar sem nunca ter sido testada.
        if (!g.hidden || (turning && !fullyInView)) return false;
        hiddenCount++;
        return true;
    }

    /** Logo apos o terreno real solido e recortado, com a profundidade dele ligada. */
    public static void test() {
        if (!HyperionConfig.enableLodOcclusion || !HyperionConfig.enableLodRenderer || !ensureShader()) return;
        tested = true;
        if (candidateCount == 0) return;

        GL11.glColorMask(false, false, false, false);
        GL11.glDepthMask(false);
        GL11.glDisable(GL11.GL_CULL_FACE);
        GL11.glDisable(GL11.GL_ALPHA_TEST);
        GL11.glEnable(GL32.GL_DEPTH_CLAMP); // o LOD passa do plano distante da projecao real
        shader.bind();
        shader.setUniformMatrix4("u_Mvp", FrameState.mvpBuf());
        GL30.glBindVertexArray(vao);
        for (int i = 0; i < candidateCount; i++) {
            LodGroups.Group g = candidates[i];
            // Os visiveis sao testados a cada 4 quadros; os que podem estar tapados, em todos.
            if (g.pending || (g.zeros == 0 && ((frame + g.gx + g.gz * 2) & 3) != 0)) continue;
            testBox(g);
        }
        if (HyperionConfig.enableLodOcclusionDebug) drawDebug();
        GL30.glBindVertexArray(0);
        GL20.glUseProgram(0);
        GL11.glDisable(GL32.GL_DEPTH_CLAMP);
        GL11.glEnable(GL11.GL_ALPHA_TEST);
        GL11.glEnable(GL11.GL_CULL_FACE);
        GL11.glDepthMask(true);
        GL11.glColorMask(true, true, true, true);
    }

    private static void testBox(LodGroups.Group g) {
        float x0 = (float) (g.gx * 256.0D - camX), z0 = (float) (g.gz * 256.0D - camZ);
        float x1 = x0 + LodGroups.SIZE, z1 = z0 + LodGroups.SIZE;
        float nx = Math.max(0.0F, Math.max(x0, -x1)), nz = Math.max(0.0F, Math.max(z0, -z1));
        float dist = (float) Math.sqrt(nx * nx + nz * nz);
        float m = MARGIN + dist * MARGIN_XZ, my = MARGIN + dist * MARGIN_Y;
        x0 -= m; z0 -= m; x1 += m; z1 += m;
        float y0 = (float) (g.minY - camY) - my, y1 = (float) (g.maxY - camY) + my;
        if (x0 < 1.0F && x1 > -1.0F && y0 < 1.0F && y1 > -1.0F && z0 < 1.0F && z1 > -1.0F) { // camera dentro da caixa
            g.zeros = 0;
            g.hidden = false;
            return;
        }
        if (g.query == 0) g.query = GL15.glGenQueries();
        shader.setUniform3f("u_BoxMin", x0, y0, z0);
        shader.setUniform3f("u_BoxMax", x1, y1, z1);
        GL15.glBeginQuery(GL33.GL_ANY_SAMPLES_PASSED, g.query);
        GL11.glDrawArrays(GL11.GL_TRIANGLE_STRIP, 0, 14);
        GL15.glEndQuery(GL33.GL_ANY_SAMPLES_PASSED);
        g.pending = true;
    }

    /** Caixas em arame vistas atraves de tudo: verde visivel, amarelo suspeito, vermelho escondido. */
    private static void drawDebug() {
        GL11.glColorMask(true, true, true, true);
        GL11.glDisable(GL11.GL_DEPTH_TEST);
        GL11.glPolygonMode(GL11.GL_FRONT_AND_BACK, GL11.GL_LINE);
        for (int i = 0; i < candidateCount; i++) {
            LodGroups.Group g = candidates[i];
            if (g.hidden) shader.setUniform4f("u_Color", 1.0F, 0.15F, 0.15F, 1.0F);
            else if (g.zeros > 0) shader.setUniform4f("u_Color", 1.0F, 0.85F, 0.1F, 1.0F);
            else shader.setUniform4f("u_Color", 0.2F, 1.0F, 0.3F, 1.0F);
            float x0 = (float) (g.gx * 256.0D - camX) + 0.5F, z0 = (float) (g.gz * 256.0D - camZ) + 0.5F;
            shader.setUniform3f("u_BoxMin", x0, (float) (g.minY - camY), z0);
            shader.setUniform3f("u_BoxMax", x0 + LodGroups.SIZE - 1.0F, (float) (g.maxY - camY), z0 + LodGroups.SIZE - 1.0F);
            GL11.glDrawArrays(GL11.GL_TRIANGLE_STRIP, 0, 14);
        }
        GL11.glPolygonMode(GL11.GL_FRONT_AND_BACK, GL11.GL_FILL);
        GL11.glEnable(GL11.GL_DEPTH_TEST);
        GL11.glColorMask(false, false, false, false);
    }

    private static boolean ensureShader() {
        if (shader != null) return shader.isValid();
        if (tried) return false;
        tried = true;
        shader = new ShaderProgram("/hyperion/shaders/lod_box.vert", "/hyperion/shaders/lod_box.frag");
        if (!shader.isValid()) return false;
        FloatBuffer cube = BufferUtils.createFloatBuffer(14 * 3); // cubo unitario numa unica tira
        for (int i = 0; i < 14; i++) {
            cube.put((0x287A >> i) & 1).put((0x02AF >> i) & 1).put((0x31E3 >> i) & 1);
        }
        cube.flip();
        vao = GL30.glGenVertexArrays();
        GL30.glBindVertexArray(vao);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, GL15.glGenBuffers());
        GL15.glBufferData(GL15.GL_ARRAY_BUFFER, cube, GL15.GL_STATIC_DRAW);
        GL20.glEnableVertexAttribArray(0);
        GL20.glVertexAttribPointer(0, 3, GL11.GL_FLOAT, false, 12, 0L);
        GL30.glBindVertexArray(0);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
        return true;
    }
}
