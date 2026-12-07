package com.hyperion.render.lod;

import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;
import com.hyperion.core.HyperionConfig;
import com.hyperion.render.gl.TerrainRenderer;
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
    private static final Set<Long> EXTRACTED_CHUNKS = new HashSet<Long>();
    private static final Set<Long> DIRTY_SECTORS = new HashSet<Long>();
    private static final Set<Long> QUEUED_SECTORS = new HashSet<Long>();
    private static final Set<Long> EMPTY_SECTORS = new HashSet<Long>();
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
        SECTORS.clear(); EXTRACTED_CHUNKS.clear(); DIRTY_SECTORS.clear();
        QUEUED_SECTORS.clear(); EMPTY_SECTORS.clear(); BUILT_QUEUE.clear();
        lastExtCamCx = Integer.MIN_VALUE; lastExtCamCz = Integer.MIN_VALUE;
        lastSchedSx = Integer.MIN_VALUE; lastSchedSz = Integer.MIN_VALUE; lastSchedMaxSec = -1;
        lastEvictSx = Integer.MIN_VALUE; lastEvictSz = Integer.MIN_VALUE;
        schedUpToDate = false;
    }

    static boolean isEmpty() { return SECTORS.isEmpty(); }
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
        Long key = Long.valueOf(pack2(cx, cz));
        if (EXTRACTED_CHUNKS.contains(key)) return;
        if (!world.blockExists(cx << 4, 64, cz << 4)) return;
        Chunk chunk = world.getChunkFromChunkCoords(cx, cz);
        if (chunk == null) return;
        LodColumnData col = LodExtractor.extractFromChunk(world, chunk);
        if (col != null) {
            EXTRACTED_CHUNKS.add(key);
            LodStorage.put(col);
            Long sKey = Long.valueOf(pack2(cx >> 2, cz >> 2));
            EMPTY_SECTORS.remove(sKey);
            DIRTY_SECTORS.add(sKey);
            schedUpToDate = false;
            count[0]++;
        }
    }

    private static void scheduleSectors(int camCx, int camCz) {
        if (IN_FLIGHT.get() >= MAX_IN_FLIGHT_TASKS) return;
        int camSx = camCx >> 2, camSz = camCz >> 2;
        int maxSec = Math.max(4, HyperionConfig.lodDistanceChunks >> 2);

        if (!DIRTY_SECTORS.isEmpty()) {
            List<Long> dirtyList = new ArrayList<Long>(DIRTY_SECTORS);
            for (int i = 0; i < dirtyList.size() && IN_FLIGHT.get() < MAX_IN_FLIGHT_TASKS; i++) {
                Long sKey = dirtyList.get(i);
                int sx = (int) (sKey.longValue() >> 32), sz = (int) sKey.longValue();
                int r = Math.max(Math.abs(sx - camSx), Math.abs(sz - camSz));
                if (r > maxSec) continue;
                if (QUEUED_SECTORS.add(sKey)) {
                    DIRTY_SECTORS.remove(sKey);
                    submitSectorTask(sx, sz, stepForRadius(r), sKey);
                }
            }
        }

        if (camSx != lastSchedSx || camSz != lastSchedSz || maxSec != lastSchedMaxSec) {
            lastSchedSx = camSx; lastSchedSz = camSz; lastSchedMaxSec = maxSec;
            schedUpToDate = false;
        }
        if (schedUpToDate && (++schedCooldown & 63) != 0) return;

        for (int r = 0; r <= maxSec && IN_FLIGHT.get() < MAX_IN_FLIGHT_TASKS; r++) {
            int step = stepForRadius(r);
            if (r == 0) { tryScheduleSector(camSx, camSz, step); continue; }
            for (int dx = -r; dx <= r && IN_FLIGHT.get() < MAX_IN_FLIGHT_TASKS; dx++) {
                tryScheduleSector(camSx + dx, camSz - r, step);
                if (IN_FLIGHT.get() < MAX_IN_FLIGHT_TASKS) tryScheduleSector(camSx + dx, camSz + r, step);
            }
            for (int dz = -r + 1; dz <= r - 1 && IN_FLIGHT.get() < MAX_IN_FLIGHT_TASKS; dz++) {
                tryScheduleSector(camSx - r, camSz + dz, step);
                if (IN_FLIGHT.get() < MAX_IN_FLIGHT_TASKS) tryScheduleSector(camSx + r, camSz + dz, step);
            }
        }
        if (IN_FLIGHT.get() < MAX_IN_FLIGHT_TASKS && DIRTY_SECTORS.isEmpty()) schedUpToDate = true;
    }

    private static void tryScheduleSector(int sx, int sz, int step) {
        Long sKey = Long.valueOf(pack2(sx, sz));
        if (EMPTY_SECTORS.contains(sKey)) return;
        SectorGpu existing = SECTORS.get(sKey);
        if (existing != null && existing.step == step && !DIRTY_SECTORS.contains(sKey)) return;
        if (!QUEUED_SECTORS.add(sKey)) return;
        DIRTY_SECTORS.remove(sKey);
        submitSectorTask(sx, sz, step, sKey);
    }

    private static int stepForRadius(int r) {
        return r <= 4 ? 2 : (r <= 10 ? 4 : (r <= 20 ? 8 : 16));
    }

    private static void submitSectorTask(final int sx, final int sz, final int fStep, final Long sKey) {
        IN_FLIGHT.incrementAndGet();
        getMeshPool().submit(new Runnable() {
            @Override
            public void run() {
                try {
                    LodColumnData[] grid = new LodColumnData[16];
                    boolean any = false;
                    int baseCx = sx << 2, baseCz = sz << 2;
                    for (int lz = 0; lz < 4; lz++) {
                        for (int lx = 0; lx < 4; lx++) {
                            LodColumnData c = LodStorage.get(baseCx + lx, baseCz + lz);
                            grid[(lz << 2) | lx] = c;
                            if (c != null) any = true;
                        }
                    }
                    int[] verts = any ? LodMesher.buildSector(sx, sz, grid, fStep) : null;
                    BUILT_QUEUE.offer(new SectorMeshResult(sx, sz, fStep, verts, sKey));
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
            SectorGpu sec = SECTORS.get(res.sKey);
            if (sec == null) { sec = new SectorGpu(res.sx, res.sz); SECTORS.put(res.sKey, sec); }
            sec.upload(res.step, res.verts);
            uploads++;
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
                sec.destroy();
                it.remove();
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
        final int sx, sz, step; final int[] verts; final Long sKey;
        SectorMeshResult(int sx, int sz, int step, int[] verts, Long sKey) {
            this.sx = sx; this.sz = sz; this.step = step; this.verts = verts; this.sKey = sKey;
        }
    }

    static final class SectorGpu {
        final int sectorX, sectorZ;
        int step = 0, vaoId = 0, vboId = 0, vertexCount = 0;
        float minY = 0.0F, maxY = 256.0F;

        SectorGpu(int sx, int sz) { this.sectorX = sx; this.sectorZ = sz; }

        void upload(int newStep, int[] verts) {
            this.step = newStep;
            if (verts == null || verts.length == 0) { this.vertexCount = 0; return; }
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
        }
    }
}