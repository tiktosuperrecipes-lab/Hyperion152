package com.hyperion.render.lod;

import java.io.DataInputStream;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.chunk.storage.RegionFile;
import net.minecraft.world.chunk.storage.RegionFileCache;

/**
 * Leitura sob demanda de colunas LOD a partir dos arquivos .mca do mundo, usada
 * pelo {@link LodStorage} quando a coluna ainda nao esta em cache ou ficou mais velha que o mundo salvo.
 */
final class LodWorldReader {

    static final int[] NO_TIMES = new int[1024];

    private LodWorldReader() {
    }

    private static File regionFile(File mcaBaseDir, int rx, int rz) {
        return new File(new File(mcaBaseDir, "region"), "r." + rx + "." + rz + ".mca");
    }

    /** Horario (s) em que cada chunk da regiao foi salvo; zeros se ela nao existe. */
    static int[] savedTimes(File mcaBaseDir, int rx, int rz) {
        if (mcaBaseDir == null) return NO_TIMES;
        File file = regionFile(mcaBaseDir, rx, rz);
        if (!file.exists()) return NO_TIMES;
        RandomAccessFile in = null;
        try {
            in = new RandomAccessFile(file, "r");
            byte[] b = new byte[4096];
            in.seek(4096L);
            in.readFully(b);
            int[] times = new int[1024];
            for (int i = 0; i < 1024; i++) {
                int o = i << 2;
                times[i] = ((b[o] & 0xFF) << 24) | ((b[o + 1] & 0xFF) << 16) | ((b[o + 2] & 0xFF) << 8) | (b[o + 3] & 0xFF);
            }
            return times;
        } catch (IOException e) {
            return NO_TIMES;
        } finally {
            if (in != null) { try { in.close(); } catch (IOException ignored) {} }
        }
    }

    /**
     * Coluna do chunk salvo, com o horario do salvamento; null se ele nao existe.
     * Chunk que o jogo ainda nao decorou (sem arvores) volta como SRC_SURFACE, nao como dado real.
     */
    static LodColumnData readFromMca(File mcaBaseDir, int cx, int cz) {
        if (mcaBaseDir == null || !regionFile(mcaBaseDir, cx >> 5, cz >> 5).exists()) {
            return null;
        }

        int stamp = 0;
        DataInputStream in = null;
        try {
            synchronized (RegionFileCache.class) {
                RegionFile rf = RegionFileCache.createOrLoadRegionFile(mcaBaseDir, cx, cz);
                if (rf != null && rf.isChunkSaved(cx & 31, cz & 31)) {
                    // Horario antes dos dados: se o jogo salvar no meio, o dado parece mais velho e e conferido de novo.
                    stamp = savedTimes(mcaBaseDir, cx >> 5, cz >> 5)[((cz & 31) << 5) | (cx & 31)];
                    in = rf.getChunkDataInputStream(cx & 31, cz & 31);
                }
            }
            if (in == null) return null;

            NBTTagCompound nbt = CompressedStreamTools.read(in);
            if (nbt == null || !nbt.hasKey("Level")) return null;
            NBTTagCompound level = nbt.getCompoundTag("Level");
            LodChunkSnapshot snap = LodChunkSnapshot.fromNbt(cx, cz, level);
            LodColumnData col = snap == null ? null : snap.scan();
            if (col == null) return null;
            col.stamp = stamp;
            col.exactColors = snap.hasAllBiomes();
            if (level.hasKey("TerrainPopulated") && !level.getBoolean("TerrainPopulated")) {
                col.source = LodColumnData.SRC_SURFACE;
            }
            return col;
        } catch (Throwable ignored) {
        } finally {
            if (in != null) {
                try { in.close(); } catch (IOException ignored) {}
            }
        }
        return null;
    }
}
