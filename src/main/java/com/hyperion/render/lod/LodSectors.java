package com.hyperion.render.lod;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;
import com.hyperion.core.CpuTimers;
import com.hyperion.core.HyperionConfig;
import com.hyperion.util.LongHashSet;
import net.minecraft.client.Minecraft;
import net.minecraft.world.World;

final class LodSectors {

    static final long NO_SECTOR = Long.MIN_VALUE;
    private static final int MAX_IN_FLIGHT_TASKS = 4;
    private static final int MAX_UPLOADS_PER_FRAME = 4;
    /** Depois de passar disto (1 MB) o resto das malhas prontas fica para o proximo quadro. */
    private static final int MAX_UPLOAD_INTS = 1 << 18;

    private static final Map<Long, SectorGpu> SECTORS = new HashMap<Long, SectorGpu>();
    // Chaves long sem boxing (rodam toda vez que a camera cruza chunk/setor).
    private static final LongHashSet DIRTY_SECTORS = new LongHashSet(256);
    /** Malhas prontas com algum chunk mudado: refeitas juntas, no maximo uma vez por REFRESH_NS. */
    private static final LongHashSet STALE_SECTORS = new LongHashSet(256);
    private static final long REFRESH_NS = 1000000000L;
    private static long staleSince = 0L;
    private static final LongHashSet QUEUED_SECTORS = new LongHashSet(64);
    private static final LongHashSet EMPTY_SECTORS = new LongHashSet(1024);
    /** Setores com malha (vertexCount > 0): hasMesh sem boxing (RealChunkMask consulta 4096 celulas). */
    private static final LongHashSet MESHED_SECTORS = new LongHashSet(1024);
    private static final long[] DIRTY_PICK = new long[MAX_IN_FLIGHT_TASKS];
    private static final ConcurrentLinkedQueue<SectorMeshResult> BUILT_QUEUE =
            new ConcurrentLinkedQueue<SectorMeshResult>();
    private static final AtomicInteger IN_FLIGHT = new AtomicInteger(0);

    private static final ConcurrentLinkedQueue<long[]> CHANGED_CHUNKS = new ConcurrentLinkedQueue<long[]>();

    private static ExecutorService meshPool;
    private static int lastSchedSx = Integer.MIN_VALUE, lastSchedSz = Integer.MIN_VALUE, lastSchedMaxSec = -1;
    private static int lastEvictSx = Integer.MIN_VALUE, lastEvictSz = Integer.MIN_VALUE;
    private static boolean schedUpToDate = false;
    private static int schedCooldown = 0;
    private static int realEdge = 128, lastSchedRealEdge = -1;

    private LodSectors() {
    }

    static void tick(World world, int camCx, int camCz) {
        LodUpdates.tick(world, camCx, camCz);
        LodGenerator.tick(world, camCx, camCz);
        applyChanges();
        releaseStale();
        uploadCompletedSectors();
        scheduleSectors(camCx, camCz);
        evictFar(camCx, camCz);
    }

    static void reset() {
        LodGenerator.reset();
        LodUpdates.reset();
        LodGroups.clear();
        SECTORS.clear(); coverVersion++; CHANGED_CHUNKS.clear(); DIRTY_SECTORS.clear(); STALE_SECTORS.clear();
        QUEUED_SECTORS.clear(); EMPTY_SECTORS.clear(); MESHED_SECTORS.clear(); BUILT_QUEUE.clear();
        lastSchedSx = Integer.MIN_VALUE; lastSchedSz = Integer.MIN_VALUE; lastSchedMaxSec = -1;
        lastEvictSx = Integer.MIN_VALUE; lastEvictSz = Integer.MIN_VALUE;
        schedUpToDate = false;
    }

    static boolean isEmpty() { return SECTORS.isEmpty(); }

    /** Muda quando um setor ganha ou perde malha (RealChunkMask refaz o campo da borda). */
    static int coverVersion = 0;

    static boolean hasMesh(int sx, int sz) {
        return MESHED_SECTORS.contains(pack2(sx, sz));
    }

    static String debug() {
        return "sec=" + SECTORS.size() + ", " + LodUpdates.debug()
                + ", dirty=" + DIRTY_SECTORS.size() + ", empty=" + EMPTY_SECTORS.size()
                + ", q=" + QUEUED_SECTORS.size() + ", run=" + IN_FLIGHT.get();
    }

    /** Qualquer thread: a coluna guardada mudou. reader: setor que ja vai usar o dado novo, ou NO_SECTOR. */
    static void notifyChanged(int cx, int cz, long reader) {
        CHANGED_CHUNKS.offer(new long[] { pack2(cx, cz), reader });
    }

    private static void applyChanges() {
        long[] c;
        while ((c = CHANGED_CHUNKS.poll()) != null) {
            int cx = (int) (c[0] >> 32), cz = (int) c[0], sx = cx >> 2, sz = cz >> 2;
            if (EMPTY_SECTORS.remove(pack2(sx, sz))) schedUpToDate = false;
            markStaleIfBuilt(sx, sz, c[1]);
            // A malha usa 1 celula do setor vizinho: chunk de borda tambem suja o vizinho.
            if ((cx & 3) == 0) markStaleIfBuilt(sx - 1, sz, c[1]);
            if ((cx & 3) == 3) markStaleIfBuilt(sx + 1, sz, c[1]);
            if ((cz & 3) == 0) markStaleIfBuilt(sx, sz - 1, c[1]);
            if ((cz & 3) == 3) markStaleIfBuilt(sx, sz + 1, c[1]);
        }
    }

    private static void releaseStale() {
        if (STALE_SECTORS.isEmpty() || System.nanoTime() - staleSince < REFRESH_NS) return;
        for (int slot = STALE_SECTORS.nextSlot(0); slot >= 0; slot = STALE_SECTORS.nextSlot(slot + 1)) {
            DIRTY_SECTORS.add(STALE_SECTORS.keyAt(slot));
        }
        STALE_SECTORS.clear();
    }

    /** Um setor recebeu terreno gerado: refaz a malha dele e dos vizinhos que usam sua borda. */
    static void onGenerated(int sx, int sz) {
        long sKey = pack2(sx, sz);
        EMPTY_SECTORS.remove(sKey);
        DIRTY_SECTORS.add(sKey);
        markStaleIfBuilt(sx - 1, sz, NO_SECTOR);
        markStaleIfBuilt(sx + 1, sz, NO_SECTOR);
        markStaleIfBuilt(sx, sz - 1, NO_SECTOR);
        markStaleIfBuilt(sx, sz + 1, NO_SECTOR);
    }

    private static void markStaleIfBuilt(int sx, int sz, long reader) {
        long k = pack2(sx, sz);
        if (k != reader && (QUEUED_SECTORS.contains(k) || SECTORS.containsKey(Long.valueOf(k)))) {
            if (STALE_SECTORS.isEmpty()) staleSince = System.nanoTime();
            STALE_SECTORS.add(k);
        }
    }

    private static void scheduleSectors(int camCx, int camCz) {
        if (IN_FLIGHT.get() >= MAX_IN_FLIGHT_TASKS) return;
        Minecraft mc = Minecraft.getMinecraft();
        if (mc != null && mc.gameSettings != null) {
            realEdge = Math.max(2, 16 >> mc.gameSettings.renderDistance) * 16;
        }
        int camSx = camCx >> 2, camSz = camCz >> 2;
        int maxSec = Math.max(4, HyperionConfig.lodDistanceChunks >> 2);

        if (!DIRTY_SECTORS.isEmpty()) {
            // Escolhe primeiro e remove depois: remover durante a varredura desloca slots do LongHashSet.
            int free = MAX_IN_FLIGHT_TASKS - IN_FLIGHT.get(), picked = 0;
            for (int slot = DIRTY_SECTORS.nextSlot(0); slot >= 0 && picked < free; slot = DIRTY_SECTORS.nextSlot(slot + 1)) {
                long sKey = DIRTY_SECTORS.keyAt(slot);
                int sx = (int) (sKey >> 32), sz = (int) sKey;
                int r = Math.max(Math.abs(sx - camSx), Math.abs(sz - camSz));
                if (r > maxSec || QUEUED_SECTORS.contains(sKey)) continue;
                DIRTY_PICK[picked++] = sKey;
            }
            for (int i = 0; i < picked; i++) {
                long sKey = DIRTY_PICK[i];
                int sx = (int) (sKey >> 32), sz = (int) sKey;
                QUEUED_SECTORS.add(sKey);
                DIRTY_SECTORS.remove(sKey);
                submitSectorTask(sx, sz, stepFor(sx, sz, camCx, camCz), sKey);
            }
        }

        if (camSx != lastSchedSx || camSz != lastSchedSz || maxSec != lastSchedMaxSec || realEdge != lastSchedRealEdge) {
            lastSchedSx = camSx; lastSchedSz = camSz; lastSchedMaxSec = maxSec; lastSchedRealEdge = realEdge;
            schedUpToDate = false;
        }
        if (schedUpToDate && (++schedCooldown & 63) != 0) return;

        for (int r = 0; r <= maxSec && IN_FLIGHT.get() < MAX_IN_FLIGHT_TASKS; r++) {
            if (r == 0) { tryScheduleSector(camSx, camSz, camCx, camCz); continue; }
            for (int dx = -r; dx <= r && IN_FLIGHT.get() < MAX_IN_FLIGHT_TASKS; dx++) {
                tryScheduleSector(camSx + dx, camSz - r, camCx, camCz);
                if (IN_FLIGHT.get() < MAX_IN_FLIGHT_TASKS) tryScheduleSector(camSx + dx, camSz + r, camCx, camCz);
            }
            for (int dz = -r + 1; dz <= r - 1 && IN_FLIGHT.get() < MAX_IN_FLIGHT_TASKS; dz++) {
                tryScheduleSector(camSx - r, camSz + dz, camCx, camCz);
                if (IN_FLIGHT.get() < MAX_IN_FLIGHT_TASKS) tryScheduleSector(camSx + r, camSz + dz, camCx, camCz);
            }
        }
        // Os sujos tem a propria fila acima: nao precisam desta varredura em todo quadro.
        if (IN_FLIGHT.get() < MAX_IN_FLIGHT_TASKS) schedUpToDate = true;
    }

    private static void tryScheduleSector(int sx, int sz, int camCx, int camCz) {
        int step = stepFor(sx, sz, camCx, camCz);
        long sKey = pack2(sx, sz);
        if (EMPTY_SECTORS.contains(sKey)) return;
        SectorGpu existing = SECTORS.get(Long.valueOf(sKey));
        if (existing != null && existing.step == step && !DIRTY_SECTORS.contains(sKey)) return;
        if (!QUEUED_SECTORS.add(sKey)) return;
        DIRTY_SECTORS.remove(sKey);
        submitSectorTask(sx, sz, step, sKey);
    }

    /**
     * Fim (blocos alem da borda dos chunks reais) dos passos 1, 2, 4 e 8 por qualidade: Baixo, Medio, Alto, Ultra.
     * Ate o fim do passo 4 o terreno gerado e lido bloco a bloco (LodGenerator).
     */
    private static final float[][] STEP_LIMITS = {
            { 16.0F, 96.0F, 320.0F, 768.0F },
            { 48.0F, 192.0F, 512.0F, 1024.0F },
            { 128.0F, 384.0F, 512.0F, 1024.0F },
            { 256.0F, 512.0F, 768.0F, 1536.0F } };

    /**
     * Passo pela distancia alem da borda dos chunks reais: detalhe total logo depois da borda.
     * Setores inteiramente escondidos sob os chunks reais ficam no passo mais barato.
     */
    static int stepFor(int sx, int sz, int camCx, int camCz) {
        float cx = (camCx << 4) + 8.0F, cz = (camCz << 4) + 8.0F;
        float x0 = (sx << 6) - cx, x1 = x0 + 64.0F, z0 = (sz << 6) - cz, z1 = z0 + 64.0F;
        float nx = x0 > 0.0F ? x0 : (x1 < 0.0F ? -x1 : 0.0F);
        float nz = z0 > 0.0F ? z0 : (z1 < 0.0F ? -z1 : 0.0F);
        float fx = Math.max(Math.abs(x0), Math.abs(x1)), fz = Math.max(Math.abs(z0), Math.abs(z1));
        float hidden = Math.max(16.0F, realEdge - 24.0F) - 16.0F;
        if (fx * fx + fz * fz < hidden * hidden) return 4; // coberto pelo terreno real; aparece so onde o carregamento real ainda nao chegou
        float beyond = (float) Math.sqrt(nx * nx + nz * nz) - realEdge;
        float[] lim = STEP_LIMITS[Math.max(0, Math.min(3, HyperionConfig.lodQuality))];
        if (beyond < lim[0]) return 1;
        if (beyond < lim[1]) return 2;
        if (beyond < lim[2]) return 4;
        if (beyond < lim[3]) return 8;
        return 16;
    }

    private static void submitSectorTask(final int sx, final int sz, final int fStep, final long sKey) {
        IN_FLIGHT.incrementAndGet();
        STALE_SECTORS.remove(sKey); // a malha ja vai ler os dados novos
        getMeshPool().submit(new Runnable() {
            @Override
            public void run() {
                try {
                    // Setor 4x4 no centro + anel de chunks vizinhos (laterais na borda do setor).
                    LodColumnData[] grid = new LodColumnData[36];
                    boolean any = false;
                    int baseCx = sx << 2, baseCz = sz << 2;
                    for (int lz = -1; lz <= 4; lz++) {
                        for (int lx = -1; lx <= 4; lx++) {
                            boolean inner = lx >= 0 && lx < 4 && lz >= 0 && lz < 4;
                            if (!inner && (lx < 0 || lx > 3) && (lz < 0 || lz > 3)) continue;
                            LodColumnData c = LodStorage.get(baseCx + lx, baseCz + lz, sKey);
                            grid[(lz + 1) * 6 + (lx + 1)] = c;
                            if (inner && c != null) any = true;
                        }
                    }
                    LodMesher.Mesh mesh = any ? LodMesher.buildSector(sx, sz, grid, fStep) : null;
                    BUILT_QUEUE.offer(new SectorMeshResult(sx, sz, fStep,
                            mesh != null ? mesh.verts : null, mesh != null ? mesh.waterStart : 0, sKey));
                } finally {
                    IN_FLIGHT.decrementAndGet();
                }
            }
        });
    }

    private static void uploadCompletedSectors() {
        int uploads = 0, ints = 0;
        SectorMeshResult res;
        while (uploads < MAX_UPLOADS_PER_FRAME && ints < MAX_UPLOAD_INTS && (res = BUILT_QUEUE.poll()) != null) {
            QUEUED_SECTORS.remove(res.sKey);
            if (res.verts == null || res.verts.length == 0) {
                EMPTY_SECTORS.add(res.sKey);
                continue;
            }
            EMPTY_SECTORS.remove(res.sKey);
            Long boxed = Long.valueOf(res.sKey);
            SectorGpu sec = SECTORS.get(boxed);
            if (sec == null) { sec = new SectorGpu(res.sx, res.sz); SECTORS.put(boxed, sec); }
            boolean had = sec.vertexCount > 0;
            sec.step = res.step;
            sec.waterStart = res.waterStart;
            sec.minY = res.minY;
            sec.maxY = res.maxY;
            LodGroups.upload(sec, res.verts);
            ints += res.verts.length;
            if (had != sec.vertexCount > 0) {
                coverVersion++;
                if (sec.vertexCount > 0) MESHED_SECTORS.add(res.sKey); else MESHED_SECTORS.remove(res.sKey);
            }
            uploads++;
            CpuTimers.count(CpuTimers.C_LOD_UPLOADS, 1);
        }
    }

    private static void evictFar(int camCx, int camCz) {
        int camSx = camCx >> 2, camSz = camCz >> 2;
        if (camSx == lastEvictSx && camSz == lastEvictSz) return;
        lastEvictSx = camSx; lastEvictSz = camSz;
        int maxSecDist = (HyperionConfig.lodDistanceChunks >> 2) + 2;
        for (int slot = DIRTY_SECTORS.nextSlot(0); slot >= 0;) { // gerados que sairam do alcance antes de ter malha
            long k = DIRTY_SECTORS.keyAt(slot);
            boolean far = Math.abs((int) (k >> 32) - camSx) > maxSecDist || Math.abs((int) k - camSz) > maxSecDist;
            if (far) DIRTY_SECTORS.remove(k);
            slot = DIRTY_SECTORS.nextSlot(far ? slot : slot + 1);
        }
        Iterator<Map.Entry<Long, SectorGpu>> it = SECTORS.entrySet().iterator();
        while (it.hasNext()) {
            SectorGpu sec = it.next().getValue();
            if (Math.abs(sec.sectorX - camSx) > maxSecDist || Math.abs(sec.sectorZ - camSz) > maxSecDist) {
                MESHED_SECTORS.remove(pack2(sec.sectorX, sec.sectorZ));
                STALE_SECTORS.remove(pack2(sec.sectorX, sec.sectorZ));
                DIRTY_SECTORS.remove(pack2(sec.sectorX, sec.sectorZ)); // ao voltar a malha e refeita do zero
                LodGroups.remove(sec);
                it.remove();
                coverVersion++;
            }
        }
    }

    private static ExecutorService getMeshPool() {
        if (meshPool == null) {
            meshPool = Executors.newSingleThreadExecutor(new ThreadFactory() {
                @Override
                public Thread newThread(Runnable r) {
                    Thread t = new Thread(r, "Hyperion-LodMesher");
                    t.setDaemon(true);
                    t.setPriority(Thread.MIN_PRIORITY + 1);
                    return t;
                }
            });
        }
        return meshPool;
    }

    static long pack2(int x, int z) { return (((long) x) << 32) | (z & 0xFFFFFFFFL); }

    static final class SectorMeshResult {
        final int sx, sz, step, waterStart; final int[] verts; final long sKey;
        float minY = 256.0F, maxY = 0.0F;

        /** Na thread da malha: passa os vertices para a origem do grupo (4x4 setores) e mede a altura. */
        SectorMeshResult(int sx, int sz, int step, int[] verts, int waterStart, long sKey) {
            this.sx = sx; this.sz = sz; this.step = step; this.verts = verts; this.waterStart = waterStart; this.sKey = sKey;
            if (verts == null) return;
            float ox = (sx & 3) << 6, oz = (sz & 3) << 6;
            for (int i = 0; i < verts.length; i += LodMesher.INTS_PER_VERTEX) {
                float y = Float.intBitsToFloat(verts[i + 1]);
                if (y < minY) minY = y;
                if (y > maxY) maxY = y;
                verts[i] = Float.floatToRawIntBits(Float.intBitsToFloat(verts[i]) + ox);
                verts[i + 2] = Float.floatToRawIntBits(Float.intBitsToFloat(verts[i + 2]) + oz);
            }
            if (maxY <= minY) maxY = minY + 1.0F;
        }
    }

    static final class SectorGpu {
        final int sectorX, sectorZ;
        /** Vertices opacos em [0, waterStart); superficies de agua em [waterStart, vertexCount). */
        int step = 0, vertexCount = 0, waterStart = 0;
        float minY = 0.0F, maxY = 256.0F;
        /** Lugar no buffer do grupo, em vertices. */
        LodGroups.Group group = null;
        int first = 0, slotSize = 0;

        SectorGpu(int sx, int sz) { this.sectorX = sx; this.sectorZ = sz; }
    }
}
