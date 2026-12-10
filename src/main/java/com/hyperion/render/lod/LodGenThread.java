package com.hyperion.render.lod;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.gen.layer.IntCache;

/** Thread da geracao distante, com IntCache proprio (ver WorldGenPatches). */
public final class LodGenThread extends Thread {

    final int index;
    private final List<int[]> small = new ArrayList<int[]>();
    private final List<int[]> large = new ArrayList<int[]>();
    private int smallUsed = 0, largeUsed = 0;

    LodGenThread(Runnable task, int index) {
        super(task, "Hyperion-LodGen-" + (index + 1));
        this.index = index;
        setDaemon(true);
        setPriority(Thread.MIN_PRIORITY);
    }

    /** Null nas threads do jogo: segue o codigo original. */
    public static int[] hookGetIntCache(int size) {
        Thread t = Thread.currentThread();
        return t instanceof LodGenThread ? ((LodGenThread) t).take(size) : null;
    }

    public static boolean hookResetIntCache() {
        Thread t = Thread.currentThread();
        if (!(t instanceof LodGenThread)) return false;
        LodGenThread g = (LodGenThread) t;
        g.smallUsed = 0;
        g.largeUsed = 0;
        return true;
    }

    private int[] take(int size) {
        boolean isSmall = size <= 256;
        List<int[]> pool = isSmall ? small : large;
        int i = isSmall ? smallUsed++ : largeUsed++;
        if (i == pool.size()) pool.add(new int[isSmall ? 256 : size]);
        int[] a = pool.get(i);
        if (a.length < size) {
            a = new int[size];
            pool.set(i, a);
        }
        return a;
    }

    /** Confere se o patch do IntCache esta mesmo valendo nesta thread; sem ele gerar aqui corromperia o mundo real. */
    boolean isIsolated() {
        IntCache.resetIntCache();
        int[] a = IntCache.getIntCache(16);
        boolean ok = smallUsed == 1 && small.get(0) == a;
        IntCache.resetIntCache();
        return ok && smallUsed == 0;
    }
}
