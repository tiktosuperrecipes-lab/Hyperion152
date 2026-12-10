package com.hyperion.render.gl;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.ScaledResolution;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL33;

/**
 * Tempo de GPU por passe (F3 aberto + shaders ativos). Marcas GL_TIMESTAMP (ARB_timer_query, GL 3.3) em sequencia:
 * mark(X) fecha o trecho X (desde a marca anterior). Anel de RING quadros: le o slot de RING-1 quadros atras
 * e so se ja estiver disponivel, sem stall. Rotulos repetidos no quadro somam.
 */
public final class GpuTimers {

    public static final int PRE = 1, SKY = 2, LOD = 3, SHADOW = 4, TERRAIN_PREP = 5, OPAQUE = 6, CUTOUT = 7,
            FALLBACK = 8, ENTITIES = 9, TRANSLUCENT = 10, MISC = 11, HAND = 12,
            ENV = 13, COMPOSITE = 14, WATER = 15, TAA = 16, EFFECTS = 17, FINAL = 18, FRAME_END = 19;
    private static final int LABEL_COUNT = 20;
    private static final int SCENE_FIRST = SKY, SCENE_LAST = HAND;
    private static final String[] LABELS = { null, "Antes da cena", "Céu/preparo vanilla", "LOD", "Sombras (shadow pass)",
            "Preparo terreno (luz de blocos)", "Terreno opaco", "Terreno cutout", "Blocos de mod (fallback)",
            "Entidades/partículas", "Translúcidos (água/vidro)", "Chuva/clima/outros", "Mão",
            "Env (AO/VL/nuvens)", "Composite", "Água", "TAA + exposição", "Efeitos + bloom", "Final + FXAA", "HUD/resto" };

    private static final int RING = 4, MAXQ = 48;
    private static final int[][] Q = new int[RING][MAXQ];
    private static final int[][] LBL = new int[RING][MAXQ];
    private static final int[] count = new int[RING];
    private static final float[] ms = new float[LABEL_COUNT];
    private static final float[] sum = new float[LABEL_COUNT];
    private static float totalMs = 0.0F;
    private static int slot = 0;
    private static boolean created = false, frameOpen = false, hasData = false;
    private static final int F3_TOP = 2 + 10 * 9;
    private static int bottomY = F3_TOP;

    private GpuTimers() {
    }

    private static boolean wanted() {
        Minecraft mc = Minecraft.getMinecraft();
        return mc != null && mc.gameSettings != null && mc.gameSettings.showDebugInfo
                && PostProcessRenderer.isReady() && GlCapabilities.isGl33Supported();
    }

    /** Inicio do quadro de render (tickStart RENDER). */
    public static void beginFrame() {
        frameOpen = false;
        bottomY = F3_TOP;
        if (!wanted()) {
            if (created) release();
            return;
        }
        if (!created) {
            for (int r = 0; r < RING; r++) {
                for (int i = 0; i < MAXQ; i++) Q[r][i] = GL15.glGenQueries();
                count[r] = 0;
            }
            created = true;
            hasData = false;
        }
        slot = (slot + 1) % RING;
        collect(slot);
        count[slot] = 0;
        frameOpen = true;
        mark(0);
    }

    /** Fecha o trecho 'label' (tempo desde a marca anterior do quadro). */
    public static void mark(int label) {
        if (!frameOpen || count[slot] >= MAXQ) return;
        int i = count[slot]++;
        LBL[slot][i] = label;
        GL33.glQueryCounter(Q[slot][i], GL33.GL_TIMESTAMP);
    }

    /** Le o slot se a ultima marca ja terminou; senao descarta sem esperar. */
    private static void collect(int s) {
        int n = count[s];
        if (n < 2 || LBL[s][n - 1] != FRAME_END) return;
        if (GL15.glGetQueryObjecti(Q[s][n - 1], GL15.GL_QUERY_RESULT_AVAILABLE) == GL11.GL_FALSE) return;
        for (int l = 0; l < LABEL_COUNT; l++) sum[l] = 0.0F;
        long first = GL33.glGetQueryObjectui64(Q[s][0], GL15.GL_QUERY_RESULT);
        long prevT = first;
        for (int i = 1; i < n; i++) {
            long t = GL33.glGetQueryObjectui64(Q[s][i], GL15.GL_QUERY_RESULT);
            sum[LBL[s][i]] += (t - prevT) / 1.0e6F;
            prevT = t;
        }
        for (int l = 1; l < LABEL_COUNT; l++) ms[l] = hasData ? ms[l] + (sum[l] - ms[l]) * 0.1F : sum[l];
        float tot = (prevT - first) / 1.0e6F;
        totalMs = hasData ? totalMs + (tot - totalMs) * 0.1F : tot;
        hasData = true;
    }

    /** Fim do quadro (tickEnd RENDER): fecha a medicao e desenha os tempos no F3. */
    public static void endFrame() {
        if (!frameOpen) return;
        mark(FRAME_END);
        frameOpen = false;
        Minecraft mc = Minecraft.getMinecraft();
        if (!hasData || mc.currentScreen != null || mc.fontRenderer == null) return;
        mc.entityRenderer.setupOverlayRendering();
        FontRenderer fr = mc.fontRenderer;
        int right = new ScaledResolution(mc.gameSettings, mc.displayWidth, mc.displayHeight).getScaledWidth() - 2;
        int y = F3_TOP;
        GL11.glEnable(GL11.GL_TEXTURE_2D);
        GL11.glColor4f(1.0F, 1.0F, 1.0F, 1.0F);
        y = line(fr, right, y, String.format("GPU %.2f ms", totalMs), 0xFFFF55);
        y = line(fr, right, y, String.format("%s: %.2f ms", LABELS[PRE], ms[PRE]), 0xE0E0E0);
        float scene = 0.0F;
        for (int l = SCENE_FIRST; l <= SCENE_LAST; l++) scene += ms[l];
        y = line(fr, right, y, String.format("Cena: %.2f ms", scene), 0xFFFFFF);
        for (int l = SCENE_FIRST; l <= SCENE_LAST; l++) {
            y = line(fr, right, y, String.format("%s: %.2f ms", LABELS[l], ms[l]), 0xA0A0A0);
        }
        for (int l = SCENE_LAST + 1; l < LABEL_COUNT; l++) {
            y = line(fr, right, y, String.format("%s: %.2f ms", LABELS[l], ms[l]), 0xE0E0E0);
        }
        bottomY = y + 4;
    }

    /** Primeira linha livre do F3 abaixo dos tempos de GPU (CpuTimers desenha ali). */
    public static int f3BottomY() { return bottomY; }

    private static int line(FontRenderer fr, int right, int y, String s, int color) {
        fr.drawStringWithShadow(s, right - fr.getStringWidth(s), y, color);
        return y + 10;
    }

    private static void release() {
        for (int r = 0; r < RING; r++) {
            for (int i = 0; i < MAXQ; i++) {
                if (Q[r][i] != 0) GL15.glDeleteQueries(Q[r][i]);
                Q[r][i] = 0;
            }
            count[r] = 0;
        }
        created = false;
        hasData = false;
        frameOpen = false;
    }
}
