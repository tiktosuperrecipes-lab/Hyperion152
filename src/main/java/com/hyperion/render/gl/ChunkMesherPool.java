package com.hyperion.render.gl;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;
import java.util.logging.Logger;
import com.hyperion.core.HyperionConfig;

public final class ChunkMesherPool {

    private static final Logger LOG = Logger.getLogger("HyperionGL");
    private static final int MAX_POOLED_SNAPSHOTS = 64;

    private static final AtomicLong VERSION_SEQ = new AtomicLong(1L);
    private static final ConcurrentHashMap<Long, Long> LATEST_VERSIONS = new ConcurrentHashMap<Long, Long>();
    private static final ConcurrentLinkedQueue<MeshBuilder.BuiltMesh> COMPLETED =
            new ConcurrentLinkedQueue<MeshBuilder.BuiltMesh>();
    private static final ConcurrentLinkedQueue<MeshBuilder.SubchunkSnapshot> SNAP_POOL =
            new ConcurrentLinkedQueue<MeshBuilder.SubchunkSnapshot>();
    private static final AtomicInteger SNAP_POOL_SIZE = new AtomicInteger(0);

    private static volatile ExecutorService pool;

    private ChunkMesherPool() {
    }

    private static ExecutorService getPool() {
        ExecutorService p = pool;
        if (p == null) {
            synchronized (ChunkMesherPool.class) {
                p = pool;
                if (p == null) {
                    final AtomicInteger idx = new AtomicInteger(1);
                    p = Executors.newFixedThreadPool(HyperionConfig.effectiveMeshingThreads(), new ThreadFactory() {
                        @Override
                        public Thread newThread(Runnable r) {
                            Thread t = new Thread(r, "Hyperion-Mesher-" + idx.getAndIncrement());
                            t.setDaemon(true);
                            t.setPriority(Thread.NORM_PRIORITY - 1);
                            return t;
                        }
                    });
                    pool = p;
                    LOG.info("[HyperionGL] Meshing threads: " + HyperionConfig.effectiveMeshingThreads());
                }
            }
        }
        return p;
    }

    public static MeshBuilder.SubchunkSnapshot acquireSnapshot() {
        MeshBuilder.SubchunkSnapshot snap = SNAP_POOL.poll();
        if (snap != null) {
            SNAP_POOL_SIZE.decrementAndGet();
            return snap;
        }
        return new MeshBuilder.SubchunkSnapshot(false);
    }

    public static void recycleSnapshot(MeshBuilder.SubchunkSnapshot snap) {
        if (snap == null || !snap.poolable) {
            return;
        }
        if (SNAP_POOL_SIZE.get() >= MAX_POOLED_SNAPSHOTS) {
            return;
        }
        SNAP_POOL.offer(snap);
        SNAP_POOL_SIZE.incrementAndGet();
    }

    public static void submit(final MeshBuilder.SubchunkSnapshot snapshot, final boolean smoothLighting) {
        if (snapshot == null) {
            return;
        }
        final long key = packKey(snapshot.chunkX, snapshot.sectionY, snapshot.chunkZ);
        final long ver = VERSION_SEQ.getAndIncrement();
        LATEST_VERSIONS.put(Long.valueOf(key), Long.valueOf(ver));

        getPool().submit(new Runnable() {
            @Override
            public void run() {
                try {
                    Long latest = LATEST_VERSIONS.get(Long.valueOf(key));
                    if (latest != null && latest.longValue() != ver) {
                        return;
                    }
                    MeshBuilder.BuiltMesh built = MeshBuilder.build(snapshot, ver, smoothLighting);
                    latest = LATEST_VERSIONS.get(Long.valueOf(key));
                    if (latest == null || latest.longValue() == ver) {
                        COMPLETED.offer(built);
                    }
                } catch (Throwable t) {
                    LOG.log(Level.WARNING, "[HyperionGL] Erro no meshing do subchunk ("
                            + snapshot.chunkX + ", " + snapshot.sectionY + ", " + snapshot.chunkZ + ")", t);
                    COMPLETED.offer(MeshBuilder.buildFallbackOnly(snapshot, ver));
                } finally {
                    recycleSnapshot(snapshot);
                }
            }
        });
    }

    public static MeshBuilder.BuiltMesh pollCompleted() {
        return COMPLETED.poll();
    }

    public static boolean isLatest(MeshBuilder.BuiltMesh mesh) {
        Long key = Long.valueOf(packKey(mesh.chunkX, mesh.sectionY, mesh.chunkZ));
        Long latest = LATEST_VERSIONS.get(key);
        return latest == null || latest.longValue() == mesh.version;
    }

    public static void clearAll() {
        LATEST_VERSIONS.clear();
        COMPLETED.clear();
    }

    public static long packKey(int cx, int sy, int cz) {
        return (((long) cx & 0x3FFFFFFL) << 38)
                | (((long) cz & 0x3FFFFFFL) << 12)
                | ((long) sy & 0xFFFL);
    }
}