package com.hyperion.opt.chunk;

import com.hyperion.core.HyperionConfig;

public final class ChunkSendBudget {

    private static long tickStartNs = 0L;
    private static int opsThisTick = 0;

    private ChunkSendBudget() {
    }

    public static void beginTick() {
        tickStartNs = System.nanoTime();
        opsThisTick = 0;
    }

    public static boolean hasRemainingBudget() {
        if (!HyperionConfig.enableChunkOpts) {
            return true;
        }
        long budgetNs = (long) HyperionConfig.chunkSendBudgetMs * 1000000L;
        if (opsThisTick < 2) {
            return true;
        }
        return (System.nanoTime() - tickStartNs) < budgetNs;
    }

    public static void recordOp() {
        opsThisTick++;
    }

    public static long getElapsedMs() {
        return tickStartNs == 0L ? 0L : (System.nanoTime() - tickStartNs) / 1000000L;
    }
}