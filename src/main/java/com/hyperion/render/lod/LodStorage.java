package com.hyperion.render.lod;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;
import com.hyperion.core.HyperionCorePlugin;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.server.MinecraftServer;

public final class LodStorage {

    private static final int MAGIC = 0x484C4F49; // v3: camadas solidas suspensas e blocos vazados ignorados
    private static final int MAX_REGIONS_IN_MEM = 64;
    private static final Object LOCK = new Object();

    private static final Map<Long, RegionCache> REGIONS =
            new LinkedHashMap<Long, RegionCache>(MAX_REGIONS_IN_MEM, 0.75F, true) {
                private static final long serialVersionUID = 1L;
                @Override
                protected boolean removeEldestEntry(Map.Entry<Long, RegionCache> eldest) {
                    if (size() > MAX_REGIONS_IN_MEM) {
                        RegionCache evicted = eldest.getValue();
                        if (evicted.dirty) saveRegionAsync(evicted);
                        return true;
                    }
                    return false;
                }
            };

    private static File activeDimDir = null;
    private static File activeWorldMcaDir = null;
    private static int activeDim = Integer.MIN_VALUE;
    private static ExecutorService ioPool;

    private LodStorage() {
    }

    public static void initForDimension(int dim) {
        File baseDir = resolveWorldLodDir(dim);
        File mcaDir = resolveWorldMcaDir(dim);
        synchronized (LOCK) {
            if (activeDimDir != null && activeDimDir.equals(baseDir) && activeDim == dim) return;
            flushAllLocked();
            REGIONS.clear();
            activeDimDir = baseDir;
            activeWorldMcaDir = mcaDir;
            activeDim = dim;
            if (!activeDimDir.exists()) activeDimDir.mkdirs();
        }
    }

    public static void put(final LodColumnData col) {
        if (col == null) return;
        final int rx = col.chunkX >> 5, rz = col.chunkZ >> 5;
        final long rKey = packRegion(rx, rz);
        final int key = ((col.chunkZ & 31) << 5) | (col.chunkX & 31);

        synchronized (LOCK) {
            if (activeDimDir == null) return;
            RegionCache reg = REGIONS.get(Long.valueOf(rKey));
            if (reg != null) {
                reg.chunks.put(Integer.valueOf(key), col);
                reg.dirty = true;
                return;
            }
        }

        getIoPool().submit(new Runnable() {
            @Override
            public void run() {
                RegionCache reg = getOrLoadRegion(rx, rz, true);
                if (reg == null) return;
                synchronized (LOCK) {
                    reg.chunks.put(Integer.valueOf(key), col);
                    reg.dirty = true;
                }
            }
        });
    }

    public static LodColumnData get(int chunkX, int chunkZ) {
        RegionCache reg = getOrLoadRegion(chunkX >> 5, chunkZ >> 5, true);
        if (reg == null) return null;
        int key = ((chunkZ & 31) << 5) | (chunkX & 31);
        LodColumnData col;
        synchronized (LOCK) {
            col = reg.chunks.get(Integer.valueOf(key));
        }
        if (col != null) return col;

        File mcaBaseDir;
        synchronized (LOCK) { mcaBaseDir = activeWorldMcaDir; }
        LodColumnData data = LodWorldReader.readFromMca(mcaBaseDir, chunkX, chunkZ);
        if (data == null) return null;
        synchronized (LOCK) {
            if (!reg.chunks.containsKey(Integer.valueOf(key))) {
                reg.chunks.put(Integer.valueOf(key), data);
                reg.dirty = true;
            }
            return reg.chunks.get(Integer.valueOf(key));
        }
    }

    public static void flushAll() {
        synchronized (LOCK) {
            flushAllLocked();
        }
    }

    public static int clearActiveCache() {
        File dirToClear;
        ExecutorService pool;
        synchronized (LOCK) {
            for (RegionCache reg : REGIONS.values()) reg.dirty = false;
            REGIONS.clear();
            dirToClear = activeDimDir;
            pool = ioPool;
        }
        if (dirToClear == null) {
            Minecraft mc = Minecraft.getMinecraft();
            if (mc != null && mc.theWorld != null && mc.theWorld.provider != null) {
                dirToClear = resolveWorldLodDir(mc.theWorld.provider.dimensionId);
            }
        }
        if (pool != null) {
            try {
                pool.submit(new Runnable() {
                    @Override
                    public void run() {}
                }).get(500L, TimeUnit.MILLISECONDS);
            } catch (Throwable ignored) {}
        }
        int deleted = 0;
        if (dirToClear != null && dirToClear.exists()) {
            File[] files = dirToClear.listFiles();
            if (files != null) {
                for (int i = 0; i < files.length; i++) {
                    if (files[i].isFile() && files[i].delete()) deleted++;
                }
            }
        }
        return deleted;
    }

    private static void flushAllLocked() {
        Iterator<RegionCache> it = REGIONS.values().iterator();
        while (it.hasNext()) {
            RegionCache reg = it.next();
            if (reg.dirty) saveRegionAsync(reg);
        }
    }

    private static RegionCache getOrLoadRegion(int rx, int rz, boolean loadDisk) {
        long rKey = packRegion(rx, rz);
        File file;
        synchronized (LOCK) {
            if (activeDimDir == null) return null;
            RegionCache reg = REGIONS.get(Long.valueOf(rKey));
            if (reg != null) return reg;
            file = new File(activeDimDir, "r." + rx + "." + rz + ".hlod");
        }
        RegionCache fresh = new RegionCache(rx, rz, file);
        if (loadDisk && file.exists()) loadFromDisk(fresh);
        synchronized (LOCK) {
            RegionCache existing = REGIONS.get(Long.valueOf(rKey));
            if (existing != null) return existing;
            REGIONS.put(Long.valueOf(rKey), fresh);
            return fresh;
        }
    }

    private static void loadFromDisk(RegionCache reg) {
        DataInputStream in = null;
        try {
            in = new DataInputStream(new BufferedInputStream(new InflaterInputStream(new FileInputStream(reg.file))));
            if (in.readInt() != MAGIC) return;
            int count = in.readInt();
            for (int i = 0; i < count; i++) {
                int localKey = in.readShort() & 0x3FF;
                int lx = localKey & 31, lz = (localKey >> 5) & 31;
                reg.chunks.put(Integer.valueOf(localKey),
                        LodColumnData.readFrom((reg.rx << 5) | lx, (reg.rz << 5) | lz, in));
            }
        } catch (Throwable ignored) {
        } finally {
            if (in != null) { try { in.close(); } catch (IOException ignored) {} }
        }
    }

    private static void saveRegionAsync(final RegionCache reg) {
        reg.dirty = false;
        final Map<Integer, LodColumnData> snapshot;
        synchronized (LOCK) {
            snapshot = new HashMap<Integer, LodColumnData>(reg.chunks);
        }
        getIoPool().submit(new Runnable() {
            @Override
            public void run() {
                DataOutputStream out = null;
                try {
                    File parent = reg.file.getParentFile();
                    if (parent != null && !parent.exists()) parent.mkdirs();
                    out = new DataOutputStream(new BufferedOutputStream(
                            new DeflaterOutputStream(new FileOutputStream(reg.file))));
                    out.writeInt(MAGIC);
                    out.writeInt(snapshot.size());
                    for (Map.Entry<Integer, LodColumnData> e : snapshot.entrySet()) {
                        out.writeShort(e.getKey().intValue());
                        e.getValue().writeTo(out);
                    }
                    out.flush();
                } catch (Throwable ignored) {
                } finally {
                    if (out != null) { try { out.close(); } catch (IOException ignored) {} }
                }
            }
        });
    }

    private static ExecutorService getIoPool() {
        if (ioPool == null) {
            ioPool = Executors.newSingleThreadExecutor(new ThreadFactory() {
                @Override
                public Thread newThread(Runnable r) {
                    Thread t = new Thread(r, "Hyperion-LodIO");
                    t.setDaemon(true);
                    t.setPriority(Thread.MIN_PRIORITY + 1);
                    return t;
                }
            });
        }
        return ioPool;
    }

    private static File resolveWorldLodDir(int dim) {
        Minecraft mc = Minecraft.getMinecraft();
        MinecraftServer srv = MinecraftServer.getServer();
        if (srv != null && mc != null && mc.isSingleplayer()) {
            return new File(HyperionCorePlugin.mcLocation, "saves/" + srv.getFolderName() + "/hyperion_lod/dim_" + dim);
        }
        String srvKey = "remote";
        if (mc != null) {
            ServerData sd = mc.getServerData();
            if (sd != null && sd.serverIP != null) srvKey = sd.serverIP.replaceAll("[^a-zA-Z0-9._-]", "_");
        }
        return new File(HyperionCorePlugin.mcLocation, "hyperion_lod_mp/" + srvKey + "/dim_" + dim);
    }

    private static File resolveWorldMcaDir(int dim) {
        Minecraft mc = Minecraft.getMinecraft();
        MinecraftServer srv = MinecraftServer.getServer();
        if (srv != null && mc != null && mc.isSingleplayer()) {
            File saveDir = new File(HyperionCorePlugin.mcLocation, "saves/" + srv.getFolderName());
            return dim == 0 ? saveDir : new File(saveDir, "DIM" + dim);
        }
        return null;
    }

    private static long packRegion(int rx, int rz) { return (((long) rx) << 32) | (rz & 0xFFFFFFFFL); }

    private static final class RegionCache {
        final int rx, rz;
        final File file;
        final Map<Integer, LodColumnData> chunks = new HashMap<Integer, LodColumnData>();
        boolean dirty = false;
        RegionCache(int rx, int rz, File file) { this.rx = rx; this.rz = rz; this.file = file; }
    }
}