package com.hyperion.core;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicLong;

public final class HyperionStats {

    private static final int FRAME_HISTORY = 120;
    private static final long[] frameTimesNs = new long[FRAME_HISTORY];
    private static int frameIdx = 0;
    private static long lastFrameNs = 0L;

    public static volatile String glTierInfo = "Vanilla FFP (OpenGL 3.3+ pendente)";
    public static volatile int lastDrawCalls = 0;
    public static volatile int lastChunksDrawn = 0;
    public static volatile int lastChunksCulled = 0;
    public static volatile int lastLodDrawn = 0;

    public static final AtomicLong entitiesAiSkipped = new AtomicLong(0L);
    public static final AtomicLong asyncChunksLoaded = new AtomicLong(0L);
    public static final AtomicLong asmPatchedClasses = new AtomicLong(0L);

    private static volatile double avgServerTickMs = 0.0D;
    private static long serverTickStartNs = 0L;
    private static volatile long serverTickMaxNs = 0L;

    private HyperionStats() {
    }

    public static void onClientFrame() {
        long now = System.nanoTime();
        if (lastFrameNs != 0L) {
            long dt = now - lastFrameNs;
            synchronized (frameTimesNs) {
                frameTimesNs[frameIdx] = dt;
                frameIdx = (frameIdx + 1) % FRAME_HISTORY;
            }
        }
        lastFrameNs = now;
    }

    public static void onServerTickStart() {
        serverTickStartNs = System.nanoTime();
    }

    public static void onServerTickEnd() {
        if (serverTickStartNs == 0L) {
            return;
        }
        long ns = System.nanoTime() - serverTickStartNs;
        if (ns > serverTickMaxNs) serverTickMaxNs = ns;
        double ms = ns / 1000000.0D;
        avgServerTickMs = avgServerTickMs == 0.0D ? ms : (avgServerTickMs * 0.95D + ms * 0.05D);
    }

    public static double getAvgFrameMs() {
        long sum = 0L;
        int count = 0;
        synchronized (frameTimesNs) {
            for (int i = 0; i < FRAME_HISTORY; i++) {
                if (frameTimesNs[i] > 0L) {
                    sum += frameTimesNs[i];
                    count++;
                }
            }
        }
        return count == 0 ? 0.0D : (sum / (double) count) / 1000000.0D;
    }

    public static double getOnePercentLowFps() {
        long[] copy = new long[FRAME_HISTORY];
        int count = 0;
        synchronized (frameTimesNs) {
            for (int i = 0; i < FRAME_HISTORY; i++) {
                if (frameTimesNs[i] > 0L) {
                    copy[count++] = frameTimesNs[i];
                }
            }
        }
        if (count == 0) {
            return 0.0D;
        }
        Arrays.sort(copy, 0, count);
        int idx = (int) Math.floor((count - 1) * 0.99D);
        long worstNs = copy[idx];
        return worstNs <= 0L ? 0.0D : 1000000000.0D / (double) worstNs;
    }

    /** Pior tick do servidor desde a ultima leitura (diagnostico do F3). */
    public static long consumeServerTickMaxNs() {
        long v = serverTickMaxNs;
        serverTickMaxNs = 0L;
        return v;
    }

    public static double getAvgServerTickMs() {
        return avgServerTickMs;
    }
}