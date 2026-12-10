package com.hyperion.render.lod;

import java.nio.IntBuffer;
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
import com.hyperion.render.gl.TerrainRenderer;
import com.hyperion.util.LongHashSet;
import net.minecraft.client.Minecraft;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

final class LodSectors {

    private static final int MAX_EXTRACTS_PER_FRAME = 4;
    private static final long EXTRACT_BUDGET_NS = 400000L;
    private static final int MAX_IN_FLIGHT_TASKS = 4;
    private static final int MAX_UPLOADS_PER_FRAME = 4;

    private static final Map<Long, SectorGpu> SECTORS = new HashMap<Long, SectorGpu>();
    // Chaves long sem boxing (rodam toda vez que a camera cruza chunk/setor).
    private static final LongHashSet EXTRACTED_CHUNKS = new LongHashSet(4096);
    private static final LongHashSet DIRTY_SECTORS = new LongHashSet(256);
    private static final LongHashSet QUEUED_SECTORS = new LongHashSet(64);
    private static final LongHashSet EMPTY_SECTORS = new LongHashSet(1024);
    /** Setores com malha (vertexCount > 0): hasMesh sem boxing (RealChunkMask consulta 4096 celulas). */
    private static final LongHashSet MESHED_SECTORS = new LongHashSet(1024);
    private static final long[] DIRTY_PICK = new long[MAX_IN_FLIGHT_TASKS];
    private static final ConcurrentLinkedQueue<SectorMeshResult> BUILT_QUEUE =
            new ConcurrentLinkedQueue<SectorMeshResult>();
    private static final AtomicInteger IN_FLIGHT = new AtomicInteger(0);

    private static ExecutorService meshPool;
    private static int lastExtCamCx = Integer.MIN_VALUE, lastExtCamCz = Integer.MIN_VALUE;
    private static int extCooldown = 0;
    private static int lastSchedSx = Integer.MIN_VALUE, lastSchedSz = Integer.MIN_VALUE, lastSchedMaxSec = -1;
    private static int lastEvictSx = Integer.MIN_VALUE, lastEvictSz = Integer.MIN_VALUE;
    private static boolean schedUpToDate = false;
    private static int schedCooldown = 0;
    private static int realEdge = 128, lastSchedRealEdge = -1;

    private static IntBuffer uploadBuf = BufferUtils.createIntBuffer(32768);

    private LodSectors() {
    }

    static void tick(World world, int camCx, int camCz) {
        if (!TerrainRenderer.wasBusyThisFrame()) {
            extractNearbyChunks(world, camCx, camCz);
        }
        uploadCompletedSectors();
        scheduleSectors(camCx, camCz);
        evictFar(camCx, camCz);
    }

    static void reset() {
        for (SectorGpu s : SECTORS.values()) s.destroy();
        SECTORS.clear(); coverVersion++; EXTRACTED_CHUNKS.clear(); DIRTY_SECTORS.clear();
        QUEUED_SECTORS.clear(); EMPTY_SECTORS.clear(); MESHED_SECTORS.clear(); BUILT_QUEUE.clear();
        lastExtCamCx = Integer.MIN_VALUE; lastExtCamCz = Integer.MIN_VALUE;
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
    static Map<Long, SectorGpu> sectors() { return SECTORS; }

    static String debug() {
        return "sec=" + SECTORS.size() + ", ext=" + EXTRACTED_CHUNKS.size()
                + ", dirty=" + DIRTY_SECTORS.size() + ", empty=" + EMPTY_SECTORS.size()
                + ", q=" + QUEUED_SECTORS.size() + ", run=" + IN_FLIGHT.get();
    }

    private static void extractNearbyChunks(World world, int camCx, int camCz) {
        boolean moved = (camCx != lastExtCamCx || camCz != lastExtCamCz);
        if (!moved && (++extCooldown & 15) != 0) return;
        lastExtCamCx = camCx; lastExtCamCz = camCz;

        long start = System.nanoTime();
        int[] count = new int[1];
        for (int r = 0; r <= 14 && count[0] < MAX_EXTRACTS_PER_FRAME; r++) {
            if ((System.nanoTime() - start) > EXTRACT_BUDGET_NS) return;
            if (r == 0) { tryExtractChunk(world, camCx, camCz, count); continue; }
            for (int dx = -r; dx <= r && count[0] < MAX_EXTRACTS_PER_FRAME; dx++) {
                if ((System.nanoTime() - start) > EXTRACT_BUDGET_NS) return;
                tryExtractChunk(world, camCx + dx, camCz - r, count);
                if (count[0] < MAX_EXTRACTS_PER_FRAME) tryExtractChunk(world, camCx + dx, camCz + r, count);
            }
            for (int dz = -r + 1; dz <= r - 1 && count[0] < MAX_EXTRACTS_PER_FRAME; dz++) {
                if ((System.nanoTime() - start) > EXTRACT_BUDGET_NS) return;
                tryExtractChunk(world, camCx - r, camCz + dz, count);
                if (count[0] < MAX_EXTRACTS_PER_FRAME) tryExtractChunk(world, camCx + r, camCz + dz, count);
            }
        }
    }

    private static void tryExtractChunk(World world, int cx, int cz, int[] count) {
        long key = pack2(cx, cz);
        if (EXTRACTED_CHUNKS.contains(key)) return;
        if (!world.blockExists(cx << 4, 64, cz << 4)) return;
        Chunk chunk = world.getChunkFromChunkCoords(cx, cz);
        if (chunk == null) return;
        LodColumnData col = LodExtractor.extractFromChunk(world, chunk);
        if (col != null) {
            EXTRACTED_CHUNKS.add(key);
            LodStorage.put(col);
            long sKey = pack2(cx >> 2, cz >> 2);
            EMPTY_SECTORS.remove(sKey);
            DIRTY_SECTORS.add(sKey);
            // A malha usa 1 celula do setor vizinho: chunk de borda tambem suja o vizinho.
            if ((cx & 3) == 0) markDirtyIfBuilt((cx >> 2) - 1, cz >> 2);
            if ((cx & 3) == 3) markDirtyIfBuilt((cx >> 2) + 1, cz >> 2);
            if ((cz & 3) == 0) markDirtyIfBuilt(cx >> 2, (cz >> 2) - 1);
            if ((cz & 3) == 3) markDirtyIfBuilt(cx >> 2, (cz >> 2) + 1);
            schedUpToDate = false;
            count[0]++;
        }
    }

    private static void markDirtyIfBuilt(int sx, int sz) {
        long k = pack2(sx, sz);
        if (SECTORS.containsKey(Long.valueOf(k))) DIRTY_SECTORS.add(k);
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
        if (IN_FLIGHT.get() < MAX_IN_FLIGHT_TASKS && DIRTY_SECTORS.isEmpty()) schedUpToDate = true;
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
     * Passo pela distancia alem da borda dos chunks reais: detalhe total logo depois da borda.
     * Setores inteiramente escondidos sob os chunks reais ficam no passo mais barato.
     */
    private static int stepFor(int sx, int sz, int camCx, int camCz) {
        float cx = (camCx << 4) + 8.0F, cz = (camCz << 4) + 8.0F;
        float x0 = (sx << 6) - cx, x1 = x0 + 64.0F, z0 = (sz << 6) - cz, z1 = z0 + 64.0F;
        float nx = x0 > 0.0F ? x0 : (x1 < 0.0F ? -x1 : 0.0F);
        float nz = z0 > 0.0F ? z0 : (z1 < 0.0F ? -z1 : 0.0F);
        float fx = Math.max(Math.abs(x0), Math.abs(x1)), fz = Math.max(Math.abs(z0), Math.abs(z1));
        float hidden = Math.max(16.0F, realEdge - 24.0F) - 16.0F;
        if (fx * fx + fz * fz < hidden * hidden) return 4; // coberto pelo terreno real; aparece so onde o carregamento real ainda nao chegou
        float beyond = (float) Math.sqrt(nx * nx + nz * nz) - realEdge;
        if (beyond < 48.0F) return 1;
        if (beyond < 192.0F) return 2;
        if (beyond < 512.0F) return 4;
        if (beyond < 1024.0F) return 8;
        return 16;
    }

    private static void submitSectorTask(final int sx, final int sz, final int fStep, final long sKey) {
        IN_FLIGHT.incrementAndGet();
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
                            LodColumnData c = LodStorage.get(baseCx + lx, baseCz + lz);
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
        int uploads = 0;
        SectorMeshResult res;
        while (uploads < MAX_UPLOADS_PER_FRAME && (res = BUILT_QUEUE.poll()) != null) {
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
            sec.upload(res.step, res.verts, res.waterStart);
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
        Iterator<Map.Entry<Long, SectorGpu>> it = SECTORS.entrySet().iterator();
        while (it.hasNext()) {
            SectorGpu sec = it.next().getValue();
            if (Math.abs(sec.sectorX - camSx) > maxSecDist || Math.abs(sec.sectorZ - camSz) > maxSecDist) {
                MESHED_SECTORS.remove(pack2(sec.sectorX, sec.sectorZ));
                sec.destroy();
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

    private static long pack2(int x, int z) { return (((long) x) << 32) | (z & 0xFFFFFFFFL); }

    static final class SectorMeshResult {
        final int sx, sz, step, waterStart; final int[] verts; final long sKey;
        SectorMeshResult(int sx, int sz, int step, int[] verts, int waterStart, long sKey) {
            this.sx = sx; this.sz = sz; this.step = step; this.verts = verts; this.waterStart = waterStart; this.sKey = sKey;
        }
    }

    static final class SectorGpu {
        final int sectorX, sectorZ;
        /** Vertices opacos em [0, waterStart); superficies de agua em [waterStart, vertexCount). */
        int step = 0, vaoId = 0, vboId = 0, vertexCount = 0, waterStart = 0;
        float minY = 0.0F, maxY = 256.0F;

        SectorGpu(int sx, int sz) { this.sectorX = sx; this.sectorZ = sz; }

        void upload(int newStep, int[] verts, int newWaterStart) {
            this.step = newStep;
            if (verts == null || verts.length == 0) { this.vertexCount = 0; this.waterStart = 0; return; }
            this.waterStart = newWaterStart;
            float lo = 256.0F, hi = 0.0F;
            for (int i = 1; i < verts.length; i += LodMesher.INTS_PER_VERTEX) {
                float y = Float.intBitsToFloat(verts[i]);
                if (y < lo) lo = y;
                if (y > hi) hi = y;
            }
            this.minY = lo;
            this.maxY = hi > lo ? hi : lo + 1.0F;

            if (vaoId == 0) {
                vaoId = GL30.glGenVertexArrays();
                vboId = GL15.glGenBuffers();
                GL30.glBindVertexArray(vaoId);
                GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vboId);
                GL20.glEnableVertexAttribArray(0);
                GL20.glVertexAttribPointer(0, 3, GL11.GL_FLOAT, false, 16, 0L);
                GL20.glEnableVertexAttribArray(1);
                GL20.glVertexAttribPointer(1, 4, GL11.GL_UNSIGNED_BYTE, true, 16, 12L);
                GL30.glBindVertexArray(0);
            }
            if (uploadBuf.capacity() < verts.length) {
                uploadBuf = BufferUtils.createIntBuffer(Math.max(uploadBuf.capacity() << 1, verts.length));
            }
            uploadBuf.clear(); uploadBuf.put(verts); uploadBuf.flip();
            this.vertexCount = verts.length / LodMesher.INTS_PER_VERTEX;
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vboId);
            GL15.glBufferData(GL15.GL_ARRAY_BUFFER, uploadBuf, GL15.GL_STATIC_DRAW);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
        }

        void destroy() {
            if (vboId != 0) { GL15.glDeleteBuffers(vboId); vboId = 0; }
            if (vaoId != 0) { GL30.glDeleteVertexArrays(vaoId); vaoId = 0; }
            vertexCount = 0;
            waterStart = 0;
        }
    }
}