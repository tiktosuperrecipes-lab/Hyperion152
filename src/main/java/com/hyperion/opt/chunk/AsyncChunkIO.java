package com.hyperion.opt.chunk;

import java.io.DataInputStream;
import java.io.File;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;
import com.hyperion.core.HyperionConfig;
import com.hyperion.core.HyperionStats;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.chunk.storage.RegionFile;
import net.minecraft.world.chunk.storage.RegionFileCache;

public final class AsyncChunkIO {

    private static final int MAX_CACHE_ENTRIES = 256;
    private static final Object CACHE_LOCK = new Object();

    private static final Map<ChunkKey, NBTTagCompound> nbtCache =
            new LinkedHashMap<ChunkKey, NBTTagCompound>(MAX_CACHE_ENTRIES, 0.75F, true) {
                private static final long serialVersionUID = 1L;

                @Override
                protected boolean removeEldestEntry(Map.Entry<ChunkKey, NBTTagCompound> eldest) {
                    return size() > MAX_CACHE_ENTRIES;
                }
            };

    private static final Set<ChunkKey> inFlight = new HashSet<ChunkKey>();
    private static volatile ExecutorService ioPool;

    private AsyncChunkIO() {
    }

    private static ExecutorService getPool() {
        ExecutorService pool = ioPool;
        if (pool == null) {
            synchronized (AsyncChunkIO.class) {
                pool = ioPool;
                if (pool == null) {
                    final AtomicInteger idx = new AtomicInteger(1);
                    pool = Executors.newFixedThreadPool(HyperionConfig.ioThreads, new ThreadFactory() {
                        @Override
                        public Thread newThread(Runnable r) {
                            Thread t = new Thread(r, "Hyperion-ChunkIO-" + idx.getAndIncrement());
                            t.setDaemon(true);
                            t.setPriority(Thread.NORM_PRIORITY - 1);
                            return t;
                        }
                    });
                    ioPool = pool;
                }
            }
        }
        return pool;
    }

    public static void prefetch(final File worldDir, final int dim, final int chunkX, final int chunkZ) {
        if (!HyperionConfig.enableAsyncChunkIO || worldDir == null) {
            return;
        }
        File mcaFile = new File(new File(worldDir, "region"), "r." + (chunkX >> 5) + "." + (chunkZ >> 5) + ".mca");
        if (!mcaFile.exists()) {
            return;
        }
        final ChunkKey key = new ChunkKey(dim, chunkX, chunkZ);
        synchronized (CACHE_LOCK) {
            if (nbtCache.containsKey(key) || inFlight.contains(key)) {
                return;
            }
            inFlight.add(key);
        }

        getPool().submit(new Runnable() {
            @Override
            public void run() {
                DataInputStream in = null;
                try {
                    synchronized (RegionFileCache.class) {
                        RegionFile region = RegionFileCache.createOrLoadRegionFile(worldDir, chunkX, chunkZ);
                        if (region != null) {
                            in = region.getChunkDataInputStream(chunkX & 31, chunkZ & 31);
                        }
                    }
                    if (in != null) {
                        NBTTagCompound tag = CompressedStreamTools.read(in);
                        if (tag != null) {
                            synchronized (CACHE_LOCK) {
                                nbtCache.put(key, tag);
                            }
                            HyperionStats.asyncChunksLoaded.incrementAndGet();
                        }
                    }
                } catch (Throwable ignored) {
                } finally {
                    if (in != null) {
                        try { in.close(); } catch (Throwable ignored) {}
                    }
                    synchronized (CACHE_LOCK) {
                        inFlight.remove(key);
                    }
                }
            }
        });
    }

    public static NBTTagCompound pollCachedNbt(int dim, int chunkX, int chunkZ) {
        if (!HyperionConfig.enableAsyncChunkIO) {
            return null;
        }
        ChunkKey key = new ChunkKey(dim, chunkX, chunkZ);
        synchronized (CACHE_LOCK) {
            return nbtCache.remove(key);
        }
    }

    public static void invalidate(int dim, int chunkX, int chunkZ) {
        ChunkKey key = new ChunkKey(dim, chunkX, chunkZ);
        synchronized (CACHE_LOCK) {
            nbtCache.remove(key);
        }
    }

    public static void clearAll() {
        synchronized (CACHE_LOCK) {
            nbtCache.clear();
            inFlight.clear();
        }
    }

    private static final class ChunkKey {
        final int dim, x, z;

        ChunkKey(int dim, int x, int z) {
            this.dim = dim; this.x = x; this.z = z;
        }

        @Override
        public int hashCode() {
            return (x * 31 + z) * 31 + dim;
        }

        @Override
        public boolean equals(Object obj) {
            if (this == obj) return true;
            if (!(obj instanceof ChunkKey)) return false;
            ChunkKey o = (ChunkKey) obj;
            return dim == o.dim && x == o.x && z == o.z;
        }
    }
}