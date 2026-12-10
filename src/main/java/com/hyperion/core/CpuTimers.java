package com.hyperion.core;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.ScaledResolution;
import org.lwjgl.opengl.GL11;

/**
 * Tempo de CPU da thread principal por subsistema (F3). Com o F3 fechado so soma longs em arrays fixos;
 * MXBeans de GC e texto so com o F3 aberto, e o texto e refeito uma vez por janela de 2 s.
 * Mostra a media da janela e o detalhamento do pior quadro dela.
 */
public final class CpuTimers {

    public static final int SCAN = 0, SNAP = 1, UPLOAD = 2, VIS = 3, FB = 4, LOD = 5, LIGHT = 6, MASK = 7, TE = 8,
            TICK = 9;
    private static final int N = 10;
    private static final String[] NAMES = { "scan", "snap", "up", "vis", "fb", "lod", "luz", "mask", "te", "tick" };

    public static final int C_SNAPS = 0, C_MESHES = 1, C_REG_UPLOADS = 2, C_UP_BYTES = 3, C_LOD_UPLOADS = 4;
    private static final int NC = 5;

    private static final long WINDOW_NS = 2000000000L;

    private static final long[] cur = new long[N], sum = new long[N], worst = new long[N];
    private static final int[] cnt = new int[NC], cntSum = new int[NC], worstCnt = new int[NC];
    private static long frameStartNs = 0L, worstFrameNs = 0L, sumFrameNs = 0L, windowStartNs = 0L;
    private static int frames = 0, worstGc = 0;
    private static long tickStartNs = 0L;
    private static boolean enabled = false;

    private static List<GarbageCollectorMXBean> gcBeans;
    private static long gcCountWin0, gcTimeWin0, gcCountFrame;

    private static final String[] lines = new String[5];
    private static int lineCount = 0;

    private CpuTimers() {
    }

    public static void add(int section, long ns) { cur[section] += ns; }

    public static void count(int counter, int n) { cnt[counter] += n; }

    public static void clientTickStart() { tickStartNs = System.nanoTime(); }

    public static void clientTickEnd() {
        if (tickStartNs != 0L) cur[TICK] += System.nanoTime() - tickStartNs;
        tickStartNs = 0L;
    }

    /** Inicio do quadro de render (tickStart RENDER): fecha o quadro anterior. */
    public static void beginFrame() {
        long now = System.nanoTime();
        Minecraft mc = Minecraft.getMinecraft();
        boolean want = mc != null && mc.gameSettings != null && mc.gameSettings.showDebugInfo;
        if (want && !enabled) startWindow(now);
        enabled = want;
        if (enabled && frameStartNs != 0L) closeFrame(now - frameStartNs, now);
        frameStartNs = now;
        for (int i = 0; i < N; i++) cur[i] = 0L;
        for (int i = 0; i < NC; i++) cnt[i] = 0;
    }

    private static void closeFrame(long frameNs, long now) {
        long gcNow = gcCount();
        int gcThisFrame = (int) (gcNow - gcCountFrame);
        gcCountFrame = gcNow;
        frames++;
        sumFrameNs += frameNs;
        for (int i = 0; i < N; i++) sum[i] += cur[i];
        for (int i = 0; i < NC; i++) cntSum[i] += cnt[i];
        if (frameNs > worstFrameNs) {
            worstFrameNs = frameNs;
            System.arraycopy(cur, 0, worst, 0, N);
            System.arraycopy(cnt, 0, worstCnt, 0, NC);
            worstGc = gcThisFrame;
        }
        if (now - windowStartNs >= WINDOW_NS) {
            buildLines(now);
            startWindow(now);
        }
    }

    private static void startWindow(long now) {
        if (gcBeans == null) gcBeans = ManagementFactory.getGarbageCollectorMXBeans();
        windowStartNs = now;
        frames = 0; sumFrameNs = 0L; worstFrameNs = 0L; worstGc = 0;
        for (int i = 0; i < N; i++) sum[i] = 0L;
        for (int i = 0; i < NC; i++) cntSum[i] = 0;
        gcCountWin0 = gcCount(); gcTimeWin0 = gcTime(); gcCountFrame = gcCountWin0;
        HyperionStats.consumeServerTickMaxNs();
    }

    private static long gcCount() {
        long c = 0L;
        for (int i = 0, n = gcBeans.size(); i < n; i++) c += Math.max(0L, gcBeans.get(i).getCollectionCount());
        return c;
    }

    private static long gcTime() {
        long t = 0L;
        for (int i = 0, n = gcBeans.size(); i < n; i++) t += Math.max(0L, gcBeans.get(i).getCollectionTime());
        return t;
    }

    private static void buildLines(long now) {
        if (frames == 0) return;
        double f = frames;
        StringBuilder sb = new StringBuilder(160);
        lines[0] = String.format(Locale.ENGLISH, "CPU quadro %.2f ms (media 2s) | srv %.2f/%.2f ms | GC %dx %d ms",
                sumFrameNs / f / 1e6, HyperionStats.getAvgServerTickMs(), HyperionStats.consumeServerTickMaxNs() / 1e6,
                gcCount() - gcCountWin0, gcTime() - gcTimeWin0);
        lines[1] = sections(sb, sum, f);
        lines[2] = String.format(Locale.ENGLISH, "fila/q: snap %.1f malha %.1f reg %.1f (%.0f KB) lod %.1f",
                cntSum[C_SNAPS] / f, cntSum[C_MESHES] / f, cntSum[C_REG_UPLOADS] / f,
                cntSum[C_UP_BYTES] / f / 1024.0, cntSum[C_LOD_UPLOADS] / f);
        lines[3] = String.format(Locale.ENGLISH, "Pior quadro %.2f ms%s | snap %d malha %d reg %d (%d KB) lod %d",
                worstFrameNs / 1e6, worstGc > 0 ? " [GC]" : "", worstCnt[C_SNAPS], worstCnt[C_MESHES],
                worstCnt[C_REG_UPLOADS], worstCnt[C_UP_BYTES] >> 10, worstCnt[C_LOD_UPLOADS]);
        lines[4] = sections(sb, worst, 1.0);
        lineCount = 5;
    }

    private static String sections(StringBuilder sb, long[] arr, double div) {
        sb.setLength(0);
        for (int i = 0; i < N; i++) {
            if (i > 0) sb.append(' ');
            sb.append(NAMES[i]).append(' ').append(String.format(Locale.ENGLISH, "%.2f", arr[i] / div / 1e6));
        }
        return sb.toString();
    }

    /** Desenha no F3, abaixo dos tempos de GPU (ou no lugar deles). */
    public static void drawF3(int startY) {
        if (!enabled || lineCount == 0) return;
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.currentScreen != null || mc.fontRenderer == null) return;
        mc.entityRenderer.setupOverlayRendering();
        FontRenderer fr = mc.fontRenderer;
        int right = new ScaledResolution(mc.gameSettings, mc.displayWidth, mc.displayHeight).getScaledWidth() - 2;
        GL11.glEnable(GL11.GL_TEXTURE_2D);
        GL11.glColor4f(1.0F, 1.0F, 1.0F, 1.0F);
        int y = startY;
        for (int i = 0; i < lineCount; i++) {
            String s = lines[i];
            fr.drawStringWithShadow(s, right - fr.getStringWidth(s), y, i == 0 ? 0x55FFFF : (i == 3 ? 0xFF7755 : 0xC0C0C0));
            y += 10;
        }
    }
}
