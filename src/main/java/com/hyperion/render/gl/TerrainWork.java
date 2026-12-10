package com.hyperion.render.gl;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import com.hyperion.core.CpuTimers;
import com.hyperion.util.LongDeque;
import com.hyperion.util.LongHashSet;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

/**
 * Fila de trabalho do terreno: varredura de chunks, enfileiramento de subchunks
 * sujos, captura de snapshots, upload de regioes VBO e eviccao. Separado do
 * {@link TerrainRenderer} para manter o renderer focado no desenho.
 */
final class TerrainWork {

    private static final int MAX_SNAPSHOTS_PER_FRAME = 24;
    private static final long SNAPSHOT_BUDGET_NORMAL_NS = 2500000L;
    private static final long SNAPSHOT_BUDGET_BURST_NS = 4500000L;
    private static final long UPLOAD_BUDGET_NS = 2500000L;
    private static final int MAX_REGION_UPLOADS_PER_FRAME = 8;
    /** Quadros que uma regiao pode esperar para juntar as malhas dos seus subchunks num upload so. */
    private static final int MAX_COALESCE_FRAMES = 2;

    private static final Map<Long, RegionBuffer> REGIONS = new HashMap<Long, RegionBuffer>();
    // Colecoes de long sem boxing: a varredura toca ~radius^2 * 16 chaves a cada 8 quadros.
    private static final LongHashSet LOADED_CHUNKS = new LongHashSet(2048);
    private static final LongHashSet BUILT_SUBCHUNKS = new LongHashSet(16384);
    private static final LongHashSet INCOMPLETE_SUBCHUNKS = new LongHashSet(1024);
    /** Muda sempre que BUILT_SUBCHUNKS muda (RealChunkMask so refaz a mascara nesse caso). */
    static int builtVersion = 0;
    /** Muda quando uma malha e aplicada ou uma regiao e criada/removida (VisibilityCuller reaproveita o BFS). */
    static int meshVersion = 0;
    private static int lastEvictRx = Integer.MIN_VALUE, lastEvictRz = Integer.MIN_VALUE, lastEvictDist = -1;
    private static final LongHashSet DIRTY_SET = new LongHashSet(4096);
    /** Subchunks com snapshot enviado ao pool e malha ainda nao aplicada. */
    private static final LongHashSet IN_FLIGHT = new LongHashSet(1024);
    /** Subchunks sujos por edicao pequena (colocar/quebrar bloco): a regiao sobe sem esperar. */
    private static final LongHashSet URGENT = new LongHashSet(64);
    private static int frameNo = 0;
    private static final LongDeque NEAR_QUEUE = new LongDeque(1024);
    private static final LongDeque MID_QUEUE = new LongDeque(1024);
    private static final LongDeque FAR_QUEUE = new LongDeque(2048);
    private static final LongDeque DEEP_QUEUE = new LongDeque(4096);
    private static final List<RegionBuffer> PENDING_UPLOADS = new ArrayList<RegionBuffer>();
    private static final Set<RegionBuffer> PENDING_UPLOAD_SET = new HashSet<RegionBuffer>();

    private static int lastScanCamCx = Integer.MIN_VALUE;
    private static int lastScanCamCz = Integer.MIN_VALUE;
    private static double lastCamY = 64.0D;
    private static int lastRenderDist = -1;
    private static int rescanCooldown = 0;
    private static int workOpsThisFrame = 0;
    private static boolean busyThisFrame = false;

    static long lastScanNs, lastSnapNs, lastUploadNs;

    private TerrainWork() {
    }

    static void reset() {
        for (RegionBuffer reg : REGIONS.values()) reg.destroy();
        REGIONS.clear(); LOADED_CHUNKS.clear(); BUILT_SUBCHUNKS.clear(); INCOMPLETE_SUBCHUNKS.clear(); builtVersion++;
        meshVersion++; lastEvictRx = Integer.MIN_VALUE; lastEvictRz = Integer.MIN_VALUE; lastEvictDist = -1;
        DIRTY_SET.clear(); IN_FLIGHT.clear(); URGENT.clear(); NEAR_QUEUE.clear(); MID_QUEUE.clear(); FAR_QUEUE.clear(); DEEP_QUEUE.clear();
        PENDING_UPLOADS.clear(); PENDING_UPLOAD_SET.clear();
        lastScanCamCx = Integer.MIN_VALUE; lastScanCamCz = Integer.MIN_VALUE;
        rescanCooldown = 0; workOpsThisFrame = 0; busyThisFrame = false;
        lastScanNs = 0L; lastSnapNs = 0L; lastUploadNs = 0L;
    }

    static void tick(World world, int camCx, int camCz, double camY, int radius, boolean smoothLighting) {
        workOpsThisFrame = 0;
        frameNo++;
        lastCamY = camY;
        MeshBuilder.beginFrame();
        long t0 = System.nanoTime();
        scanVisibleSubchunks(world, camCx, camCz, camY, radius);
        long t1 = System.nanoTime();
        processDirtySnapshots(world, smoothLighting);
        long t2 = System.nanoTime();
        processCompletedUploads(camCx, camCz, radius);
        long t3 = System.nanoTime();
        lastScanNs = t1 - t0; lastSnapNs = t2 - t1; lastUploadNs = t3 - t2;
        CpuTimers.add(CpuTimers.SCAN, lastScanNs);
        CpuTimers.add(CpuTimers.SNAP, lastSnapNs);
        CpuTimers.add(CpuTimers.UPLOAD, lastUploadNs);
        busyThisFrame = workOpsThisFrame > 0 || !NEAR_QUEUE.isEmpty() || !PENDING_UPLOADS.isEmpty();
    }

    static boolean wasBusy() {
        return busyThisFrame;
    }

    static LongHashSet builtSubchunks() {
        return BUILT_SUBCHUNKS;
    }

    static Collection<RegionBuffer> regions() {
        return REGIONS.values();
    }

    static String getDebugInfo() {
        return "reg=" + REGIONS.size() + ", built=" + BUILT_SUBCHUNKS.size()
                + ", inc=" + INCOMPLETE_SUBCHUNKS.size()
                + ", q=" + NEAR_QUEUE.size() + "/" + MID_QUEUE.size()
                + "/" + FAR_QUEUE.size() + "/" + DEEP_QUEUE.size()
                + ", up=" + PENDING_UPLOADS.size();
    }

    static void markBlocksDirty(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        int minCx = minX >> 4, maxCx = maxX >> 4;
        int minSy = Math.max(0, minY >> 4), maxSy = Math.min(15, maxY >> 4);
        int minCz = minZ >> 4, maxCz = maxZ >> 4;
        boolean smallEdit = (maxX - minX <= 4 && maxY - minY <= 4 && maxZ - minZ <= 4);
        boolean aboveGround = lastCamY >= 48.0D;
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                for (int sy = minSy; sy <= maxSy; sy++) {
                    enqueueDirty(cx, sy, cz, smallEdit, !aboveGround || sy >= 3);
                }
            }
        }
    }

    static String inspectFallbackAt(int wx, int wy, int wz) {
        int cx = wx >> 4, sy = wy >> 4, cz = wz >> 4;
        boolean built = BUILT_SUBCHUNKS.contains(ChunkMesherPool.packKey(cx, sy, cz));
        RegionBuffer reg = REGIONS.get(Long.valueOf(ChunkMesherPool.packKey(cx >> 1, sy >> 1, cz >> 1)));
        if (reg == null) return "built=" + built + ",reg=null";
        int slot = ((sy & 1) << 2) | ((cz & 1) << 1) | (cx & 1);
        int packed = (wx & 15) | ((wy & 15) << 4) | ((wz & 15) << 8);
        return "built=" + built + ",inFb=" + reg.hasFallbackCoord(slot, packed)
                + ",mask=" + reg.fallbackSlotMask(slot)
                + ",sD=" + (reg.fallbackSolidDirtyAt(slot) ? 1 : 0)
                + ",tD=" + (reg.fallbackTransDirtyAt(slot) ? 1 : 0)
                + ",sH=" + (reg.fallbackSolidHasAt(slot) ? 1 : 0)
                + ",tH=" + (reg.fallbackTransHasAt(slot) ? 1 : 0)
                + ",sL=" + reg.fallbackSolidListAt(slot)
                + ",tL=" + reg.fallbackTransListAt(slot);
    }

    private static void scanVisibleSubchunks(World world, int camCx, int camCz, double camY, int radius) {
        boolean moved = (camCx != lastScanCamCx || camCz != lastScanCamCz || radius != lastRenderDist);
        if (!moved && (++rescanCooldown & 7) != 0) return;
        lastScanCamCx = camCx; lastScanCamCz = camCz; lastRenderDist = radius;
        boolean aboveGround = camY >= 48.0D;

        // Aneis de dentro para fora, na mesma ordem de antes (dx crescente, dz crescente), sem varrer o quadrado inteiro.
        for (int r = 0; r <= radius; r++) {
            for (int dx = -r; dx <= r; dx++) {
                if (dx == -r || dx == r || r == 0) {
                    for (int dz = -r; dz <= r; dz++) scanChunk(world, camCx + dx, camCz + dz, aboveGround);
                } else {
                    scanChunk(world, camCx + dx, camCz - r, aboveGround);
                    scanChunk(world, camCx + dx, camCz + r, aboveGround);
                }
            }
        }
    }

    private static void scanChunk(World world, int cx, int cz, boolean aboveGround) {
        if (!world.blockExists(cx << 4, 64, cz << 4)) return;
        Chunk chunk = world.getChunkFromChunkCoords(cx, cz);
        if (chunk == null) return;

        boolean newlySeen = LOADED_CHUNKS.add(pack2(cx, cz));
        ExtendedBlockStorage[] ebs = chunk.getBlockStorageArray();
        for (int sy = 0; sy < 16; sy++) {
            if (ebs[sy] != null && !ebs[sy].isEmpty()) {
                long key = ChunkMesherPool.packKey(cx, sy, cz);
                if (!BUILT_SUBCHUNKS.contains(key)) {
                    enqueueDirty(cx, sy, cz, false, !aboveGround || sy >= 3);
                }
            }
        }
        if (newlySeen) {
            requeueIncompleteNeighbor(cx - 1, cz, aboveGround);
            requeueIncompleteNeighbor(cx + 1, cz, aboveGround);
            requeueIncompleteNeighbor(cx, cz - 1, aboveGround);
            requeueIncompleteNeighbor(cx, cz + 1, aboveGround);
        }
    }

    private static void requeueIncompleteNeighbor(int cx, int cz, boolean aboveGround) {
        if (INCOMPLETE_SUBCHUNKS.isEmpty()) return;
        for (int sy = 0; sy < 16; sy++) {
            long key = ChunkMesherPool.packKey(cx, sy, cz);
            if (INCOMPLETE_SUBCHUNKS.remove(key)) enqueueDirty(cx, sy, cz, true, !aboveGround || sy >= 3);
        }
    }

    private static void enqueueDirty(int cx, int sy, int cz, boolean isEdit, boolean surfacePriority) {
        long key = ChunkMesherPool.packKey(cx, sy, cz);
        if (isEdit) URGENT.add(key);
        if (!DIRTY_SET.add(key)) return;
        if (!surfacePriority) { DEEP_QUEUE.addLast(key); return; }
        if (isEdit) { NEAR_QUEUE.addFirst(key); return; }
        int dist = Math.max(Math.abs(cx - lastScanCamCx), Math.abs(cz - lastScanCamCz));
        if (dist <= 3) NEAR_QUEUE.addLast(key);
        else if (dist <= 6) MID_QUEUE.addLast(key);
        else FAR_QUEUE.addLast(key);
    }

    private static boolean hasDirty() {
        return !NEAR_QUEUE.isEmpty() || !MID_QUEUE.isEmpty() || !FAR_QUEUE.isEmpty() || !DEEP_QUEUE.isEmpty();
    }

    /** Chamar so com hasDirty(). */
    private static long pollNextDirty() {
        if (!NEAR_QUEUE.isEmpty()) return NEAR_QUEUE.pollFirst();
        if (!MID_QUEUE.isEmpty()) return MID_QUEUE.pollFirst();
        if (!FAR_QUEUE.isEmpty()) return FAR_QUEUE.pollFirst();
        return DEEP_QUEUE.pollFirst();
    }

    private static void processDirtySnapshots(World world, boolean smoothLighting) {
        long start = System.nanoTime();
        int surfacePending = NEAR_QUEUE.size() + MID_QUEUE.size() + FAR_QUEUE.size();
        long budget = surfacePending > 40 ? SNAPSHOT_BUDGET_BURST_NS : SNAPSHOT_BUDGET_NORMAL_NS;
        int count = 0;
        while (count < MAX_SNAPSHOTS_PER_FRAME && hasDirty()) {
            long key = pollNextDirty();
            DIRTY_SET.remove(key);
            long k = key;
            int cx = unpackCx(k), cz = unpackCz(k), sy = unpackSy(k);
            if (!world.blockExists(cx << 4, 64, cz << 4)) continue;
            MeshBuilder.SubchunkSnapshot snap = MeshBuilder.captureSnapshot(world, cx, sy, cz);
            if (snap != null) {
                if (BUILT_SUBCHUNKS.add(key)) builtVersion++;
                if (snap.incompleteNeighbors) INCOMPLETE_SUBCHUNKS.add(key);
                else INCOMPLETE_SUBCHUNKS.remove(key);
                ChunkMesherPool.submit(snap, smoothLighting);
                IN_FLIGHT.add(key);
                count++;
                workOpsThisFrame++;
            }
            if ((System.nanoTime() - start) > budget) break;
        }
        CpuTimers.count(CpuTimers.C_SNAPS, count);
    }

    private static void processCompletedUploads(int camCx, int camCz, int radiusChunks) {
        long start = System.nanoTime();
        MeshBuilder.BuiltMesh mesh;
        while ((mesh = ChunkMesherPool.pollCompleted()) != null) {
            if (!ChunkMesherPool.isLatest(mesh)) continue;
            int rx = mesh.chunkX >> 1, ry = mesh.sectionY >> 1, rz = mesh.chunkZ >> 1;
            Long rKey = Long.valueOf(ChunkMesherPool.packKey(rx, ry, rz));
            RegionBuffer reg = REGIONS.get(rKey);
            if (reg == null) { reg = new RegionBuffer(rx, ry, rz); REGIONS.put(rKey, reg); lastEvictDist = -1; }
            reg.applyMesh(mesh);
            meshVersion++;
            long sKey = ChunkMesherPool.packKey(mesh.chunkX, mesh.sectionY, mesh.chunkZ);
            IN_FLIGHT.remove(sKey);
            if (PENDING_UPLOAD_SET.add(reg)) { PENDING_UPLOADS.add(reg); reg.pendingSinceFrame = frameNo; }
            if (URGENT.contains(sKey)) {
                // Nova edicao ja na fila: o proximo snapshot desse subchunk tambem sobe sem esperar.
                if (!DIRTY_SET.contains(sKey)) URGENT.remove(sKey);
                reg.uploadUrgent = true;
            }
            workOpsThisFrame++;
            CpuTimers.count(CpuTimers.C_MESHES, 1);
            if ((System.nanoTime() - start) > UPLOAD_BUDGET_NS) break;
        }

        int camRx = camCx >> 1, camRz = camCz >> 1;
        int uploads = 0;
        while (!PENDING_UPLOADS.isEmpty() && uploads < MAX_REGION_UPLOADS_PER_FRAME) {
            if (uploads > 0 && (System.nanoTime() - start) > UPLOAD_BUDGET_NS) break;
            // Urgentes (edicoes) primeiro, depois a mais proxima; regiao com subchunk ainda em meshing espera ate
            // MAX_COALESCE_FRAMES para subir uma vez so em vez de uma vez por subchunk.
            int bestIdx = -1, bestDist = Integer.MAX_VALUE;
            boolean bestUrgent = false;
            for (int i = 0, n = PENDING_UPLOADS.size(); i < n; i++) {
                RegionBuffer r = PENDING_UPLOADS.get(i);
                if (!r.uploadUrgent && frameNo - r.pendingSinceFrame < MAX_COALESCE_FRAMES && regionInFlight(r)) continue;
                int d = Math.abs(r.regionX - camRx) + Math.abs(r.regionZ - camRz);
                if ((r.uploadUrgent && !bestUrgent) || (r.uploadUrgent == bestUrgent && d < bestDist)) {
                    bestDist = d; bestIdx = i; bestUrgent = r.uploadUrgent;
                }
            }
            if (bestIdx < 0) break;
            RegionBuffer reg = PENDING_UPLOADS.remove(bestIdx);
            PENDING_UPLOAD_SET.remove(reg);
            reg.uploadUrgent = false;
            reg.uploadIfDirty();
            uploads++;
            workOpsThisFrame++;
        }
        CpuTimers.count(CpuTimers.C_REG_UPLOADS, uploads);

        int maxRegDist = (radiusChunks >> 1) + 2;
        // Eviccao so depende da regiao da camera e do raio: so varre quando eles mudam ou surge regiao nova.
        if (camRx == lastEvictRx && camRz == lastEvictRz && maxRegDist == lastEvictDist) return;
        lastEvictRx = camRx; lastEvictRz = camRz; lastEvictDist = maxRegDist;
        Iterator<Map.Entry<Long, RegionBuffer>> it = REGIONS.entrySet().iterator();
        while (it.hasNext()) {
            RegionBuffer reg = it.next().getValue();
            if (Math.abs(reg.regionX - camRx) > maxRegDist || Math.abs(reg.regionZ - camRz) > maxRegDist) {
                PENDING_UPLOAD_SET.remove(reg); PENDING_UPLOADS.remove(reg);
                evictBuiltSubchunks(reg);
                reg.destroy();
                it.remove();
                meshVersion++;
            }
        }
    }

    private static boolean regionInFlight(RegionBuffer reg) {
        if (IN_FLIGHT.isEmpty()) return false;
        int bx = reg.regionX << 1, by = reg.regionY << 1, bz = reg.regionZ << 1;
        for (int i = 0; i < 8; i++) {
            if (IN_FLIGHT.contains(ChunkMesherPool.packKey(bx + (i & 1), by + (i >> 2), bz + ((i >> 1) & 1)))) return true;
        }
        return false;
    }

    private static void evictBuiltSubchunks(RegionBuffer reg) {
        int bx = reg.regionX << 1, by = reg.regionY << 1, bz = reg.regionZ << 1;
        for (int ly = 0; ly < 2; ly++) {
            for (int lz = 0; lz < 2; lz++) {
                for (int lx = 0; lx < 2; lx++) {
                    long k = ChunkMesherPool.packKey(bx + lx, by + ly, bz + lz);
                    if (BUILT_SUBCHUNKS.remove(k)) builtVersion++;
                    INCOMPLETE_SUBCHUNKS.remove(k);
                    LOADED_CHUNKS.remove(pack2(bx + lx, bz + lz));
                }
            }
        }
    }

    private static long pack2(int x, int z) { return (((long) x) << 32) | (z & 0xFFFFFFFFL); }
    static int unpackCx(long key) { return (int) (((key >> 38) & 0x3FFFFFFL) << 6) >> 6; }
    static int unpackCz(long key) { return (int) (((key >> 12) & 0x3FFFFFFL) << 6) >> 6; }
    private static int unpackSy(long key) { return (int) (key & 0xFFFL); }
}


