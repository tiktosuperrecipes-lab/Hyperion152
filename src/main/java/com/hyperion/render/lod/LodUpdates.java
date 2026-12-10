package com.hyperion.render.lod;

import java.io.File;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import com.hyperion.core.HyperionConfig;
import com.hyperion.core.HyperionStats;
import com.hyperion.render.gl.TerrainRenderer;
import com.hyperion.util.LongHashSet;
import net.minecraft.client.Minecraft;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.ForgeSubscribe;
import net.minecraftforge.event.world.ChunkEvent;
import net.minecraftforge.event.world.WorldEvent;

/**
 * Mantem o LOD igual ao mundo: todo chunk recebido ou alterado fica pendente ate ser copiado, com ele parado por um
 * instante ou, no maximo, ao descarregar. A thread do jogo so copia os arrays; a varredura roda em segundo plano.
 */
public final class LodUpdates {

    /** Raio (chunks) da busca periodica; na saida do mundo vale o alcance maximo de chunks carregados. */
    private static final int RADIUS = 8, EXIT_RADIUS = 16;
    private static final long SCAN_INTERVAL_NS = 100000000L;
    private static final long BUDGET_IDLE_NS = 500000L, BUDGET_BUSY_NS = 200000L;
    /** Copia depois de 2 s sem mudancas, ou a cada 10 s se elas nao param. */
    private static final long QUIET_NS = 2000000000L, MAX_WAIT_NS = 10000000000L;
    /** Cada conferencia le e descompacta um chunk inteiro: no maximo ~50 por segundo, para nao pesar no GC. */
    private static final long RECHECK_PAUSE_MS = 20L;
    /** Servidor sobrecarregado: as conferencias com o .mca esperam. */
    private static final double MAX_SERVER_TICK_MS = 40.0D;
    private static final long FLUSH_INTERVAL_NS = 60000000000L;
    /** Espera o servidor salvar um chunk que o cliente largou antes de ter todos os vizinhos. */
    private static final int[] EDGE_DELAYS_S = { 10, 30, 60 };

    // So na thread do cliente.
    private static World world;
    private static File dir;
    private static boolean local;
    private static int camCx, camCz;
    private static long lastScan = System.nanoTime();
    /** Chunks cuja ultima versao ja foi copiada. */
    private static final LongHashSet CLEAN = new LongHashSet(2048);
    /** Chunks que ja tiveram os 8 vizinhos: o servidor terminou de decora-los. */
    private static final LongHashSet COMPLETE = new LongHashSet(2048);
    /** Primeira e ultima mudanca de cada chunk pendente. */
    private static final Map<Long, long[]> CHANGED = new HashMap<Long, long[]>();

    private static final LinkedBlockingQueue<Capture> CAPTURES = new LinkedBlockingQueue<Capture>();
    private static final PriorityBlockingQueue<Recheck> RECHECKS = new PriorityBlockingQueue<Recheck>();
    private static final AtomicInteger PENDING = new AtomicInteger(0);
    private static volatile boolean flushSoon = false;
    private static Thread worker;

    private static final class Capture {
        final File dir;
        final LodChunkSnapshot chunk;
        final int stamp = (int) (System.currentTimeMillis() / 1000L);

        Capture(File dir, LodChunkSnapshot chunk) { this.dir = dir; this.chunk = chunk; }
    }

    private static final class Recheck implements Comparable<Recheck> {
        final File dir;
        final int cx, cz, attempt;
        final long due;

        Recheck(File dir, int cx, int cz, int attempt, long delayMs) {
            this.dir = dir; this.cx = cx; this.cz = cz; this.attempt = attempt;
            this.due = System.currentTimeMillis() + delayMs;
        }

        @Override public int compareTo(Recheck o) { return due < o.due ? -1 : (due > o.due ? 1 : 0); }
    }

    private LodUpdates() {
    }

    public static void register() {
        MinecraftForge.EVENT_BUS.register(new LodUpdates());
    }

    static String debug() {
        return "ok=" + CLEAN.size() + ", pend=" + CHANGED.size() + ", fila=" + PENDING.get() + "/" + RECHECKS.size();
    }

    /** Antes de trocar de dimensao ou de texturas: termina o que ja foi copiado e marca tudo como pendente. */
    static void reset() {
        awaitCaptures(3000L);
        CLEAN.clear();
        COMPLETE.clear();
        CHANGED.clear();
        RECHECKS.clear();
    }

    /** Cliente, uma vez por quadro. */
    static void tick(World w, int cx, int cz) {
        world = w;
        camCx = cx;
        camCz = cz;
        long now = System.nanoTime();
        if (now - lastScan < SCAN_INTERVAL_NS) return;
        lastScan = now;
        dir = LodStorage.activeDir();
        local = Minecraft.getMinecraft().isSingleplayer();
        startWorker();

        for (Iterator<long[]> it = CHANGED.values().iterator(); it.hasNext();) {
            if (now - it.next()[1] > MAX_WAIT_NS * 3L) it.remove(); // ja descarregado, ou sem pressa nenhuma
        }
        copyPending(now, TerrainRenderer.wasBusyThisFrame() ? BUDGET_BUSY_NS : BUDGET_IDLE_NS);
    }

    /** Do mais perto para o mais longe. now = 0: todos os pendentes, sem esperar nem limitar o tempo. */
    private static void copyPending(long now, long budgetNs) {
        int radius = now != 0L ? RADIUS : EXIT_RADIUS;
        for (int r = 0; r <= radius; r++) {
            for (int dx = -r; dx <= r; dx++) {
                int stepZ = r == 0 || Math.abs(dx) == r ? 1 : r * 2;
                for (int dz = -r; dz <= r; dz += stepZ) {
                    int cx = camCx + dx, cz = camCz + dz;
                    long key = LodSectors.pack2(cx, cz);
                    if (CLEAN.contains(key)) continue;
                    Chunk chunk = loaded(cx, cz);
                    if (chunk == null || !isComplete(key, cx, cz)) continue;
                    if (now != 0L) {
                        long[] t = CHANGED.get(Long.valueOf(key));
                        if (t != null && now - t[1] < QUIET_NS && now - t[0] < MAX_WAIT_NS) continue;
                    }
                    copy(key, chunk);
                    if (now != 0L && System.nanoTime() - now > budgetNs) return;
                }
            }
        }
    }

    private static Chunk loaded(int cx, int cz) {
        Chunk c = world.getChunkFromChunkCoords(cx, cz);
        return c == null || c.isEmpty() ? null : c;
    }

    private static boolean isComplete(long key, int cx, int cz) {
        if (!local || COMPLETE.contains(key)) return true;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) if (loaded(cx + dx, cz + dz) == null) return false;
        }
        COMPLETE.add(key);
        return true;
    }

    private static void copy(long key, Chunk chunk) {
        if (!LodExtractor.ensureAtlasCache(Minecraft.getMinecraft())) return;
        LodChunkSnapshot snap = LodChunkSnapshot.copyOf(world, chunk);
        CLEAN.add(key);
        CHANGED.remove(Long.valueOf(key));
        if (snap == null) return;
        PENDING.incrementAndGet();
        CAPTURES.offer(new Capture(dir, snap));
    }

    /** Aviso de mudanca do terreno (limites ja com a margem de 1 bloco do RenderGlobal). */
    public static void blocksChanged(int minX, int minZ, int maxX, int maxZ) {
        if (!HyperionConfig.enableLodRenderer || world == null) return;
        long now = System.nanoTime();
        for (int cx = (minX + 1) >> 4; cx <= (maxX - 1) >> 4; cx++) {
            for (int cz = (minZ + 1) >> 4; cz <= (maxZ - 1) >> 4; cz++) {
                long key = LodSectors.pack2(cx, cz);
                CLEAN.remove(key);
                long[] t = CHANGED.get(Long.valueOf(key));
                if (t == null) CHANGED.put(Long.valueOf(key), new long[] { now, now });
                else t[1] = now;
            }
        }
    }

    /** Ultima chance de copiar: depois deste evento o jogo solta o chunk. */
    @ForgeSubscribe
    public void onChunkUnload(ChunkEvent.Unload event) {
        Chunk chunk = event.getChunk();
        if (!event.world.isRemote || event.world != world || dir == null || !HyperionConfig.enableLodRenderer) return;
        int cx = chunk.xPosition, cz = chunk.zPosition;
        long key = LodSectors.pack2(cx, cz);
        if (!CLEAN.contains(key)) {
            if (isComplete(key, cx, cz)) copy(key, chunk);
            else recheckLater(dir, cx, cz, 1);
        }
        CLEAN.remove(key);
        COMPLETE.remove(key);
        CHANGED.remove(Long.valueOf(key));
    }

    /** Saida do mundo ou troca de dimensao: os chunks somem sem o evento de descarregar. */
    @ForgeSubscribe
    public void onWorldUnload(WorldEvent.Unload event) {
        if (event.world != world || world == null) return;
        if (dir != null && HyperionConfig.enableLodRenderer) copyPending(0L, 0L);
        world = null;
        CLEAN.clear();
        COMPLETE.clear();
        CHANGED.clear();
        RECHECKS.clear(); // o que faltar e conferido na proxima entrada
        flushSoon = true;
    }

    /** Compara depois com o .mca, em segundo plano. attempt 0: agora e uma vez so; 1+: espera o servidor salvar. */
    static void recheckLater(File dir, int cx, int cz, int attempt) {
        RECHECKS.offer(new Recheck(dir, cx, cz, attempt, attempt == 0 ? 0L : EDGE_DELAYS_S[attempt - 1] * 1000L));
    }

    private static void awaitCaptures(long timeoutMs) {
        long end = System.currentTimeMillis() + timeoutMs;
        while (PENDING.get() > 0 && System.currentTimeMillis() < end) {
            try {
                Thread.sleep(1L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private static void startWorker() {
        if (worker != null) return;
        worker = new Thread("Hyperion-LodUpdates") {
            @Override
            public void run() { workerLoop(); }
        };
        worker.setDaemon(true);
        worker.setPriority(Thread.MIN_PRIORITY + 1);
        worker.start();
        Runtime.getRuntime().addShutdownHook(new Thread("Hyperion-LodFlush") {
            @Override
            public void run() {
                awaitCaptures(3000L);
                LodStorage.flushAndWait(10000L);
            }
        });
    }

    private static void workerLoop() {
        long lastFlush = System.nanoTime();
        while (true) {
            try {
                Recheck next = RECHECKS.peek();
                boolean due = next != null && next.due <= System.currentTimeMillis()
                        && HyperionStats.getAvgServerTickMs() < MAX_SERVER_TICK_MS;
                // A pausa entre conferencias tambem deixa CPU para a malha e para o jogo.
                Capture c = CAPTURES.poll(due ? RECHECK_PAUSE_MS : 100L, TimeUnit.MILLISECONDS);
                if (c != null) {
                    process(c);
                } else if (due && LodExtractor.hasAtlas() && (next = RECHECKS.poll()) != null) {
                    if (!LodStorage.recheck(next.dir, next.cx, next.cz)
                            && next.attempt > 0 && next.attempt < EDGE_DELAYS_S.length) {
                        recheckLater(next.dir, next.cx, next.cz, next.attempt + 1);
                    }
                }
                if (PENDING.get() == 0 && (flushSoon || System.nanoTime() - lastFlush > FLUSH_INTERVAL_NS)) {
                    flushSoon = false;
                    lastFlush = System.nanoTime();
                    LodStorage.flushReal();
                }
            } catch (Throwable t) {
                t.printStackTrace();
            }
        }
    }

    private static void process(Capture c) {
        try {
            LodColumnData col = c.chunk.scan();
            if (col == null) return;
            col.stamp = c.stamp;
            LodStorage.putLive(c.dir, col);
        } finally {
            PENDING.decrementAndGet();
        }
    }
}
