package com.hyperion.render.lod;

import java.io.File;
import java.lang.ref.WeakReference;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;
import com.hyperion.core.HyperionConfig;
import com.hyperion.core.HyperionStats;
import com.hyperion.render.gl.TerrainRenderer;
import com.hyperion.util.LongHashSet;
import cpw.mods.fml.common.FMLLog;
import net.minecraft.client.Minecraft;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.DimensionManager;

/**
 * Geracao distante: preenche em segundo plano, de perto para longe, os setores de LOD ainda sem dados, com detalhe
 * proporcional a distancia. Os resultados so alimentam o {@link LodStorage}; o mundo real nunca e tocado.
 */
public final class LodGenerator {

    private static final int CORES = Runtime.getRuntime().availableProcessors();
    private static final int WORKERS = CORES >= 8 ? 2 : 1;
    private static final int MAX_JOBS = WORKERS * 4;
    private static final int MAX_CHECKS_PER_FRAME = 512;
    private static final double MAX_SERVER_TICK_MS = 40.0D;
    private static final long FLUSH_INTERVAL_NS = 60000000000L;

    /** Geradores de uma dimensao, um por thread. */
    private static final class Setup {
        final WeakReference<WorldServer> real;
        final LodSurfaceGen[] gens = new LodSurfaceGen[WORKERS];

        Setup(WorldServer ws) {
            real = new WeakReference<WorldServer>(ws);
            for (int i = 0; i < WORKERS; i++) gens[i] = new LodSurfaceGen(ws);
        }
    }

    static final class Job {
        final int sx, sz, res, epoch;
        final byte src;
        final File dir;
        final Setup setup;
        boolean changed, ok;

        Job(int sx, int sz, byte src, int res, int epoch, File dir, Setup setup) {
            this.sx = sx; this.sz = sz; this.src = src; this.res = res;
            this.epoch = epoch; this.dir = dir; this.setup = setup;
        }

        boolean isCurrent() { return epoch == LodGenerator.epoch; }
    }

    private static final LinkedBlockingQueue<Job> QUEUE = new LinkedBlockingQueue<Job>();
    private static final ConcurrentLinkedQueue<Job> FINISHED = new ConcurrentLinkedQueue<Job>();
    /** Setores com chunk que deixou de contar como real: precisam passar de novo pela geracao. */
    private static final ConcurrentLinkedQueue<Long> REDO = new ConcurrentLinkedQueue<Long>();
    private static volatile int epoch = 0;
    /** Dimensao pedida pelo cliente para o servidor preparar; null = nada pendente. */
    private static volatile Integer requestedDim = null;
    private static volatile Setup ready = null;
    private static Setup serverSetup = null; // so na thread do servidor
    private static volatile String failure = null;
    private static volatile boolean clientBusy = false;
    private static volatile boolean unsaved = false;
    private static volatile String state = "parada";
    private static final AtomicLong chunksDone = new AtomicLong(), workNs = new AtomicLong();

    // Estado do agendamento (so na thread do cliente).
    private static final LongHashSet DONE_TREES = new LongHashSet(1024), DONE_1 = new LongHashSet(1024), DONE_8 = new LongHashSet(1024),
            DONE_16 = new LongHashSet(1024), PENDING = new LongHashSet(64);
    private static int centerSx = Integer.MIN_VALUE, centerSz, scanRadius, ring, ringPos;
    private static boolean started = false;

    private LodGenerator() {
    }

    static void reset() {
        epoch++;
        QUEUE.clear();
        FINISHED.clear();
        REDO.clear();
        DONE_TREES.clear(); DONE_1.clear(); DONE_8.clear(); DONE_16.clear(); PENDING.clear();
        ready = null;
        requestedDim = null;
        failure = null;
        state = "parada";
        centerSx = Integer.MIN_VALUE;
    }

    static void redo(int cx, int cz) {
        REDO.offer(Long.valueOf(LodSectors.pack2(cx >> 2, cz >> 2)));
    }

    /** Cliente, uma vez por quadro. */
    static void tick(World world, int camCx, int camCz) {
        if (HyperionConfig.lodGenMode == 0) return;
        Job done;
        while ((done = FINISHED.poll()) != null) {
            if (done.epoch != epoch) continue;
            long key = LodSectors.pack2(done.sx, done.sz);
            PENDING.remove(key);
            if (!done.ok) continue;
            (done.src == LodColumnData.SRC_FEATURES ? DONE_TREES : done.res == 1 ? DONE_1 : done.res == 8 ? DONE_8 : DONE_16).add(key);
            if (done.changed) LodSectors.onGenerated(done.sx, done.sz);
        }
        Long again;
        while ((again = REDO.poll()) != null) {
            long key = again.longValue();
            DONE_TREES.remove(key); DONE_1.remove(key); DONE_8.remove(key); DONE_16.remove(key);
            ring = 0; ringPos = 0;
        }
        if (failure != null) return;
        if (!Minecraft.getMinecraft().isSingleplayer() || MinecraftServer.getServer() == null) {
            state = "indisponivel em servidor";
            return;
        }
        if (world.provider.isHellWorld || world.provider.hasNoSky) {
            state = "indisponivel nesta dimensao";
            return;
        }
        clientBusy = TerrainRenderer.wasBusyThisFrame();
        if (ready == null) {
            if (requestedDim == null) {
                state = "preparando";
                requestedDim = Integer.valueOf(world.provider.dimensionId);
            }
            return;
        }
        schedule(camCx, camCz);
    }

    /** Percorre os aneis de setores em volta da camera, continuando de onde parou no quadro anterior. */
    private static void schedule(int camCx, int camCz) {
        int sx = camCx >> 2, sz = camCz >> 2, max = Math.max(4, HyperionConfig.lodDistanceChunks >> 2);
        if (sx != centerSx || sz != centerSz || max != scanRadius) {
            centerSx = sx; centerSz = sz; scanRadius = max;
            ring = 0; ringPos = 0;
        }
        if (ring > max) {
            state = PENDING.isEmpty() ? "completa" : "gerando";
            return;
        }
        state = "gerando";
        File dir = LodStorage.activeDir();
        if (dir == null) return;
        for (int checks = 0; checks < MAX_CHECKS_PER_FRAME && ring <= max && PENDING.size() < MAX_JOBS; checks++) {
            int side = ring * 2, dx = 0, dz = 0;
            if (ring > 0) {
                int o = ringPos % side - ring;
                switch (ringPos / side) {
                    case 0: dx = o; dz = -ring; break;
                    case 1: dx = ring; dz = o; break;
                    case 2: dx = -o; dz = ring; break;
                    default: dx = -ring; dz = -o; break;
                }
            }
            if (++ringPos >= side * 4) { ring++; ringPos = 0; }

            int tx = sx + dx, tz = sz + dz;
            int step = LodSectors.stepFor(tx, tz, camCx, camCz);
            boolean trees = HyperionConfig.lodGenMode == 2 && withinTreeRange(tx, tz, camCx, camCz);
            int res = trees || step <= 4 ? 1 : step;
            long key = LodSectors.pack2(tx, tz);
            if (DONE_TREES.contains(key) || (!trees && (DONE_1.contains(key) || (res >= 8 && DONE_8.contains(key))
                    || (res == 16 && DONE_16.contains(key)))) || !PENDING.add(key)) continue;
            QUEUE.offer(new Job(tx, tz, trees ? LodColumnData.SRC_FEATURES : LodColumnData.SRC_SURFACE, res,
                    epoch, dir, ready));
        }
        if (!started) {
            started = true;
            for (int i = 0; i < WORKERS; i++) {
                new LodGenThread(new Runnable() {
                    @Override
                    public void run() { workerLoop(); }
                }, i).start();
            }
        }
    }

    /** Circulo em volta da camera, medido ate o centro do setor. */
    private static boolean withinTreeRange(int sx, int sz, int camCx, int camCz) {
        int dx = (sx << 2) + 2 - camCx, dz = (sz << 2) + 2 - camCz, r = HyperionConfig.lodFeaturesRange;
        return dx * dx + dz * dz <= r * r;
    }

    /** Servidor, no fim do tick: cria os geradores aqui porque os mods esperam esses eventos nesta thread. */
    public static void serverTick() {
        LodServerPlanting.serverTick();
        Integer dim = requestedDim;
        if (dim == null || ready != null || failure != null) return;
        int e = epoch;
        WorldServer ws = DimensionManager.getWorld(dim.intValue());
        if (ws == null) return;
        try {
            if (serverSetup == null || serverSetup.real.get() != ws) serverSetup = new Setup(ws);
            if (e == epoch) ready = serverSetup;
        } catch (Throwable t) {
            fail("preparar o gerador da dimensao " + dim, t);
        }
    }

    private static void fail(String what, Throwable t) {
        failure = "desativada: erro ao " + what;
        FMLLog.log(Level.WARNING, t, "[Hyperion152] Geracao distante desativada nesta dimensao: erro ao %s", what);
    }

    private static void workerLoop() {
        LodGenThread self = (LodGenThread) Thread.currentThread();
        boolean isolated = self.isIsolated();
        long lastFlush = System.nanoTime();
        while (true) {
            Job job = null;
            try {
                job = QUEUE.poll(5L, TimeUnit.SECONDS);
                if (unsaved && (job == null || System.nanoTime() - lastFlush > FLUSH_INTERVAL_NS)) {
                    unsaved = false;
                    lastFlush = System.nanoTime();
                    LodStorage.flushGradually();
                }
                if (job == null || job.epoch != epoch || failure != null) continue;
                if (!isolated) throw new IllegalStateException("patch do IntCache ausente");
                run(job, job.setup.gens[self.index]);
            } catch (Throwable t) {
                if (job != null && job.epoch == epoch) fail("gerar o setor " + job.sx + "," + job.sz, t);
            } finally {
                if (job != null) FINISHED.offer(job);
            }
        }
    }

    private static void run(Job job, LodSurfaceGen gen) throws Exception {
        if (job.src == LodColumnData.SRC_FEATURES ? runFeatures(job, gen.features) : runSurface(job, gen)) {
            gen.cleanup();
            job.ok = true;
        }
    }

    private static boolean runFeatures(Job job, LodFeaturesGen gen) throws Exception {
        boolean[] need = new boolean[16];
        int count = 0;
        for (int c = 0; c < 16; c++) {
            LodColumnData have = LodStorage.getRaw(job.dir, (job.sx << 2) + (c & 3), (job.sz << 2) + (c >> 2));
            if (have == null || !have.covers(job.src, job.res)) { need[c] = true; count++; }
        }
        if (count == 0) return true;
        long ns = 0L;
        gen.begin(job.sx, job.sz);
        for (int c = 0; c < 16; c++) {
            if (!need[c]) continue;
            throttle(job);
            if (!job.isCurrent()) return false;
            long start = System.nanoTime();
            gen.addTerrain(c);
            ns += rest(System.nanoTime() - start);
        }
        long start = System.nanoTime();
        List<LodFeaturesGen.Planter> modded = gen.plant();
        ns += System.nanoTime() - start;
        if (!modded.isEmpty() && !LodServerPlanting.run(modded, job)) return false;
        start = System.nanoTime();
        for (int c = 0; c < 16; c++) {
            if (need[c]) store(job, gen.finish(c));
        }
        ns += rest(System.nanoTime() - start);
        workNs.addAndGet(ns);
        chunksDone.addAndGet(count);
        return true;
    }

    private static boolean runSurface(Job job, LodSurfaceGen gen) throws Exception {
        LodColumnData[] farCols = null;
        for (int c = 0; c < 16; c++) {
            int cx = (job.sx << 2) + (c & 3), cz = (job.sz << 2) + (c >> 2);
            LodColumnData have = LodStorage.getRaw(job.dir, cx, cz);
            if (have != null && have.covers(job.src, job.res)) continue;

            boolean far = job.res > 1 && gen.far != null;
            if (!far || farCols == null) throttle(job);
            if (!job.isCurrent()) return false;
            long start = System.nanoTime();
            LodColumnData col;
            if (far) {
                if (farCols == null) farCols = gen.far.sector(job.sx, job.sz, job.res);
                col = farCols[c];
            } else {
                col = gen.generate(cx, cz);
                if (col != null) col = col.resample(job.res);
            }
            long ns = System.nanoTime() - start;
            workNs.addAndGet(ns);
            chunksDone.incrementAndGet();
            store(job, col);
            rest(ns);
        }
        return true;
    }

    private static void store(Job job, LodColumnData col) {
        if (col != null && job.isCurrent() && LodStorage.putGenerated(job.dir, col)) {
            job.changed = true;
            unsaved = true;
        }
    }

    /** Com poucos nucleos, descansa o mesmo tempo que trabalhou (no maximo ~50% de um nucleo). */
    private static long rest(long workedNs) throws InterruptedException {
        if (CORES <= 4) Thread.sleep(Math.min(20L, workedNs / 1000000L));
        return workedNs;
    }

    /** Cede CPU e memoria ao jogo antes de cada chunk. */
    private static void throttle(Job job) throws InterruptedException {
        if (clientBusy) Thread.sleep(5L);
        for (int i = 0; i < 100 && job.epoch == epoch; i++) {
            Runtime rt = Runtime.getRuntime();
            boolean lowMemory = rt.totalMemory() - rt.freeMemory() > rt.maxMemory() / 100L * 92L;
            if (!lowMemory && HyperionStats.getAvgServerTickMs() < MAX_SERVER_TICK_MS) return;
            Thread.sleep(50L);
        }
    }

    public static String status() {
        if (HyperionConfig.lodGenMode == 0) return "desligada";
        long n = chunksDone.get();
        return String.format(Locale.ENGLISH, "%s, %s | anel %d/%d | %d chunks (%.2f ms cada) | RAM LOD %d MB",
                HyperionConfig.lodGenMode == 2 ? "Features (" + HyperionConfig.lodFeaturesRange + ")" : "Surface",
                failure != null ? failure : state, Math.min(ring, scanRadius), scanRadius, n,
                n == 0 ? 0.0D : workNs.get() / 1.0e6D / n, LodStorage.memoryBytes() >> 20);
    }
}
