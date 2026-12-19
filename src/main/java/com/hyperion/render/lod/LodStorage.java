package com.hyperion.render.lod;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.BitSet;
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
import com.hyperion.core.HyperionConfig;
import com.hyperion.core.HyperionCorePlugin;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.server.MinecraftServer;

public final class LodStorage {

    private static final int MAGIC = 0x484C4F4F; // v8: gelo raso e tinta de blocos de mods; v9: camadas solo/rocha
    private static final int MAGIC_V5 = 0x484C4F4B; // v5: so dados reais; v6: origem e resolucao; v7: horario por coluna
    /** Origem de uma gravacao: gerado, lido do .mca ou copiado do chunk carregado. */
    private static final int GENERATED = 0, SAVED = 1, LIVE = 2;
    /** Limite da RAM ocupada pelas colunas (1/8 do heap, entre 128 e 384 MB). */
    private static final long MAX_BYTES =
            Math.max(128L << 20, Math.min(384L << 20, Runtime.getRuntime().maxMemory() / 8L));
    private static final Object LOCK = new Object();

    /** Regioes da dimensao ativa, da menos para a mais recentemente usada. */
    private static final Map<Long, RegionCache> REGIONS = new LinkedHashMap<Long, RegionCache>(64, 0.75F, true);
    /** Regioes com gravacao em andamento: voltam daqui em vez de serem relidas de um arquivo incompleto. */
    private static final Map<File, RegionCache> SAVING = new HashMap<File, RegionCache>();
    private static long totalBytes = 0L;

    private static File activeDimDir = null;
    private static File activeWorldMcaDir = null;
    private static int activeDim = Integer.MIN_VALUE;
    private static ExecutorService ioPool;
    /** Ha dados reais ainda nao gravados no .hlod. */
    private static volatile boolean unsavedReal = false;

    private LodStorage() {
    }

    public static void initForDimension(int dim) {
        File baseDir = resolveWorldLodDir(dim);
        File mcaDir = resolveWorldMcaDir(dim);
        synchronized (LOCK) {
            if (activeDimDir != null && activeDimDir.equals(baseDir) && activeDim == dim) return;
            flushAllLocked();
            REGIONS.clear();
            totalBytes = 0L;
            activeDimDir = baseDir;
            activeWorldMcaDir = mcaDir;
            activeDim = dim;
            if (!activeDimDir.exists()) activeDimDir.mkdirs();
        }
    }

    /** Guarda a coluna copiada de um chunk carregado: substitui qualquer outra. */
    static void putLive(File dir, LodColumnData col) {
        store(dir, col, LIVE, LodSectors.NO_SECTOR);
    }

    /**
     * Compara a coluna guardada com o chunk salvo no .mca e fica com a mais nova.
     * Devolve false se o chunk ainda nao esta salvo e decorado (vale tentar mais tarde).
     */
    static boolean recheck(File dir, int cx, int cz) {
        File mcaBaseDir;
        synchronized (LOCK) {
            if (!dir.equals(activeDimDir)) return true;
            mcaBaseDir = activeWorldMcaDir;
        }
        LodColumnData data = LodWorldReader.readFromMca(mcaBaseDir, cx, cz);
        if (data == null) return false;
        if (data.source == LodColumnData.SRC_REAL) {
            store(dir, data, SAVED, LodSectors.NO_SECTOR);
            return true;
        }
        // Guardado como real antes de o jogo decorar o chunk: volta a aceitar o terreno gerado.
        if (HyperionConfig.lodGenMode != 0 && store(dir, data, SAVED, LodSectors.NO_SECTOR)) LodGenerator.redo(cx, cz);
        return false;
    }

    /** Guarda uma coluna gerada, sem nunca substituir um dado real ou mais detalhado. Devolve true se guardou. */
    static boolean putGenerated(File dir, LodColumnData col) {
        return store(dir, col, GENERATED, LodSectors.NO_SECTOR);
    }

    static File activeDir() {
        synchronized (LOCK) { return activeDimDir; }
    }

    static long memoryBytes() {
        synchronized (LOCK) { return totalBytes; }
    }

    /** reader: setor cuja malha pediu a leitura (ja vai usar o dado novo). */
    private static boolean store(File dir, LodColumnData col, int origin, long reader) {
        int rx = col.chunkX >> 5, rz = col.chunkZ >> 5;
        for (int attempt = 0; attempt < 4; attempt++) {
            RegionCache reg = getOrLoadRegion(dir, rx, rz);
            if (reg == null) return false;
            synchronized (LOCK) {
                if (REGIONS.get(Long.valueOf(packRegion(rx, rz))) != reg) continue; // descartada nesse meio tempo
                LodColumnData old = reg.chunks.get(localKey(col.chunkX, col.chunkZ));
                if (origin == GENERATED) {
                    if (old != null && old.covers(col.source, col.res)) return false;
                } else if (old != null && old.source == LodColumnData.SRC_REAL) {
                    if (origin == SAVED && old.stamp >= col.stamp) return false;
                    if (col.source == LodColumnData.SRC_REAL && old.sameAs(col, col.exactColors, origin == LIVE)) {
                        old.stamp = col.stamp;
                        reg.dirty = true;
                        return false;
                    }
                }
                storeLocked(reg, col);
                if (origin != GENERATED) {
                    unsavedReal = true;
                    LodSectors.notifyChanged(col.chunkX, col.chunkZ, reader);
                }
                return true;
            }
        }
        return false;
    }

    private static void storeLocked(RegionCache reg, LodColumnData col) {
        LodColumnData old = reg.chunks.put(localKey(col.chunkX, col.chunkZ), col);
        int delta = col.memoryBytes() - (old != null ? old.memoryBytes() : 0);
        reg.bytes += delta;
        totalBytes += delta;
        reg.dirty = true;
        trimLocked();
    }

    private static void trimLocked() {
        while (totalBytes > MAX_BYTES && REGIONS.size() > 4) {
            Iterator<RegionCache> it = REGIONS.values().iterator();
            RegionCache eldest = it.next();
            it.remove();
            totalBytes -= eldest.bytes;
            if (eldest.dirty) saveRegionAsync(eldest);
        }
    }

    /** Coluna em resolucao cheia, pronta para a malha do setor {@code reader}. */
    static LodColumnData get(int chunkX, int chunkZ, long reader) {
        LodColumnData col = getRaw(activeDir(), chunkX, chunkZ, reader);
        return col == null ? null : col.resample(1);
    }

    /** Coluna como guardada (pode ser compacta). O chunk salvo no mundo tem preferencia sobre o gerado. */
    static LodColumnData getRaw(File dir, int chunkX, int chunkZ) {
        return getRaw(dir, chunkX, chunkZ, LodSectors.NO_SECTOR);
    }

    private static LodColumnData getRaw(File dir, int chunkX, int chunkZ, long reader) {
        RegionCache reg = getOrLoadRegion(dir, chunkX >> 5, chunkZ >> 5);
        if (reg == null) return null;
        LodColumnData col;
        File mcaBaseDir;
        synchronized (LOCK) {
            if (!dir.equals(activeDimDir)) return null;
            col = reg.chunks.get(localKey(chunkX, chunkZ));
            mcaBaseDir = activeWorldMcaDir;
        }
        if (col != null && col.source == LodColumnData.SRC_REAL) {
            if (isOutdated(reg, col, mcaBaseDir)) LodUpdates.recheckLater(dir, chunkX, chunkZ, 0);
            return col;
        }

        LodColumnData data = LodWorldReader.readFromMca(mcaBaseDir, chunkX, chunkZ);
        if (data != null && data.source != LodColumnData.SRC_REAL) {
            return col != null && HyperionConfig.lodGenMode != 0 ? col : data;
        }
        if (data != null) {
            if (store(dir, data, SAVED, reader)) return data;
            synchronized (LOCK) { // um dado real mais novo pode ter chegado durante a leitura
                LodColumnData cur = reg.chunks.get(localKey(chunkX, chunkZ));
                return cur != null && cur.source == LodColumnData.SRC_REAL ? cur : data;
            }
        }
        return HyperionConfig.lodGenMode != 0 ? col : null;
    }

    /** O mundo salvou o chunk depois de a coluna ser tirada dele (conferido uma vez por sessao). */
    private static boolean isOutdated(RegionCache reg, LodColumnData col, File mcaBaseDir) {
        if (mcaBaseDir == null) return false;
        int[] times = reg.savedTimes;
        if (times == null) reg.savedTimes = times = LodWorldReader.savedTimes(mcaBaseDir, reg.rx, reg.rz);
        int key = localKey(col.chunkX, col.chunkZ).intValue();
        if (times[key] <= col.stamp) return false;
        synchronized (LOCK) {
            if (reg.rechecked.get(key)) return false;
            reg.rechecked.set(key);
            return true;
        }
    }

    /** Volta a conferir os horarios do .mca (nova entrada no mundo ou LOD religado). */
    static void forgetSavedTimes() {
        synchronized (LOCK) {
            for (RegionCache reg : REGIONS.values()) { reg.savedTimes = null; reg.rechecked.clear(); }
            for (RegionCache reg : SAVING.values()) { reg.savedTimes = null; reg.rechecked.clear(); }
        }
    }

    /** Grava ja os dados reais pendentes, se houver. */
    static void flushReal() {
        if (!unsavedReal) return;
        unsavedReal = false;
        flushGradually();
    }

    /** Grava tudo e espera terminar (fechamento do jogo). */
    static void flushAndWait(long timeoutMs) {
        flushAll();
        try {
            getIoPool().submit(new Runnable() {
                @Override
                public void run() {}
            }).get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (Throwable ignored) {}
    }

    public static void flushAll() {
        synchronized (LOCK) {
            flushAllLocked();
        }
    }

    /** Grava as regioes alteradas uma a uma, sem segurar a trava por muito tempo. */
    static void flushGradually() {
        RegionCache[] regs;
        synchronized (LOCK) { regs = REGIONS.values().toArray(new RegionCache[0]); }
        for (int i = 0; i < regs.length; i++) {
            synchronized (LOCK) {
                if (regs[i].dirty && !regs[i].discarded) saveRegionAsync(regs[i]);
            }
        }
    }

    public static int clearActiveCache() {
        File dirToClear;
        ExecutorService pool;
        synchronized (LOCK) {
            for (RegionCache reg : REGIONS.values()) { reg.dirty = false; reg.discarded = true; }
            for (RegionCache reg : SAVING.values()) reg.discarded = true;
            REGIONS.clear();
            SAVING.clear();
            totalBytes = 0L;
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

    /** Regiao da dimensao {@code dir}; null se ela nao for mais a ativa. */
    private static RegionCache getOrLoadRegion(File dir, int rx, int rz) {
        if (dir == null) return null;
        Long rKey = Long.valueOf(packRegion(rx, rz));
        File file = new File(dir, "r." + rx + "." + rz + ".hlod");
        synchronized (LOCK) {
            RegionCache reg = cachedRegionLocked(dir, rKey, file);
            if (reg != null || !dir.equals(activeDimDir)) return reg;
        }
        RegionCache fresh = new RegionCache(rx, rz, file);
        if (file.exists()) loadFromDisk(fresh);
        synchronized (LOCK) {
            RegionCache reg = cachedRegionLocked(dir, rKey, file);
            if (reg != null || !dir.equals(activeDimDir)) return reg;
            insertLocked(rKey, fresh);
            return fresh;
        }
    }

    private static RegionCache cachedRegionLocked(File dir, Long rKey, File file) {
        if (!dir.equals(activeDimDir)) return null;
        RegionCache reg = REGIONS.get(rKey);
        if (reg == null) {
            reg = SAVING.get(file);
            if (reg != null) insertLocked(rKey, reg);
        }
        return reg;
    }

    private static void insertLocked(Long rKey, RegionCache reg) {
        REGIONS.put(rKey, reg);
        totalBytes += reg.bytes;
        trimLocked();
    }

    private static void loadFromDisk(RegionCache reg) {
        DataInputStream in = null;
        try {
            in = new DataInputStream(new BufferedInputStream(new InflaterInputStream(new FileInputStream(reg.file))));
            int magic = in.readInt();
            if (magic < MAGIC_V5 || magic > MAGIC) return;
            int version = 5 + magic - MAGIC_V5;
            int count = in.readInt();
            for (int i = 0; i < count; i++) {
                int localKey = in.readShort() & 0x3FF;
                int lx = localKey & 31, lz = (localKey >> 5) & 31;
                LodColumnData col = LodColumnData.readFrom((reg.rx << 5) | lx, (reg.rz << 5) | lz, in, version);
                if (version < 9) {
                    // Cores antigas: o gerado e refeito e o real e conferido de novo com o .mca.
                    if (col.source != LodColumnData.SRC_REAL) continue;
                    col.stamp = 0;
                }
                reg.chunks.put(Integer.valueOf(localKey), col);
                reg.bytes += col.memoryBytes();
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
            reg.pendingSaves++;
            SAVING.put(reg.file, reg);
        }
        getIoPool().submit(new Runnable() {
            @Override
            public void run() {
                DataOutputStream out = null;
                File tmp = new File(reg.file.getPath() + ".tmp");
                try {
                    if (reg.discarded) return;
                    File parent = reg.file.getParentFile();
                    if (parent != null && !parent.exists()) parent.mkdirs();
                    out = new DataOutputStream(new BufferedOutputStream(
                            new DeflaterOutputStream(new FileOutputStream(tmp))));
                    out.writeInt(MAGIC);
                    out.writeInt(snapshot.size());
                    for (Map.Entry<Integer, LodColumnData> e : snapshot.entrySet()) {
                        out.writeShort(e.getKey().intValue());
                        e.getValue().writeTo(out);
                    }
                    out.close();
                    out = null;
                    // So troca o arquivo depois de completo (no Windows e preciso apagar o antigo antes).
                    if (!reg.discarded && !tmp.renameTo(reg.file) && reg.file.delete()) tmp.renameTo(reg.file);
                } catch (Throwable ignored) {
                } finally {
                    if (out != null) { try { out.close(); } catch (IOException ignored) {} }
                    synchronized (LOCK) {
                        if (--reg.pendingSaves == 0 && SAVING.get(reg.file) == reg) SAVING.remove(reg.file);
                    }
                }
            }
        });
    }

    private static synchronized ExecutorService getIoPool() {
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
            // Dimensoes de mods podem usar pasta propria (ex.: "Carboniferous").
            String sub = mc.theWorld != null && mc.theWorld.provider != null && mc.theWorld.provider.dimensionId == dim
                    ? mc.theWorld.provider.getSaveFolder() : (dim == 0 ? null : "DIM" + dim);
            return sub == null ? saveDir : new File(saveDir, sub);
        }
        return null;
    }

    private static Integer localKey(int cx, int cz) { return Integer.valueOf(((cz & 31) << 5) | (cx & 31)); }

    private static long packRegion(int rx, int rz) { return (((long) rx) << 32) | (rz & 0xFFFFFFFFL); }

    private static final class RegionCache {
        final int rx, rz;
        final File file;
        final Map<Integer, LodColumnData> chunks = new HashMap<Integer, LodColumnData>();
        boolean dirty = false;
        volatile boolean discarded = false;
        int pendingSaves = 0;
        volatile int[] savedTimes = null;
        final BitSet rechecked = new BitSet(1024);
        long bytes = 0L;
        RegionCache(int rx, int rz, File file) { this.rx = rx; this.rz = rz; this.file = file; }
    }
}