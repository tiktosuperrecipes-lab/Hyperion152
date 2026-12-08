package com.hyperion.render.lod;

import java.io.DataInputStream;
import java.io.File;
import java.io.IOException;
import net.minecraft.block.Block;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.world.chunk.storage.RegionFile;
import net.minecraft.world.chunk.storage.RegionFileCache;

/**
 * Leitura sob demanda de colunas LOD a partir dos arquivos .mca do mundo, usada
 * pelo {@link LodStorage} quando a coluna ainda nao esta em cache.
 */
final class LodWorldReader {

    private LodWorldReader() {
    }

    static LodColumnData readFromMca(File mcaBaseDir, int cx, int cz) {
        if (mcaBaseDir == null || !mcaBaseDir.exists()) {
            return null;
        }
        File mcaFile = new File(new File(mcaBaseDir, "region"), "r." + (cx >> 5) + "." + (cz >> 5) + ".mca");
        if (!mcaFile.exists()) {
            return null;
        }

        DataInputStream in = null;
        try {
            synchronized (RegionFileCache.class) {
                RegionFile rf = RegionFileCache.createOrLoadRegionFile(mcaBaseDir, cx, cz);
                if (rf != null) {
                    in = rf.getChunkDataInputStream(cx & 31, cz & 31);
                }
            }
            if (in == null) return null;

            NBTTagCompound nbt = CompressedStreamTools.read(in);
            if (nbt == null || !nbt.hasKey("Level")) return null;
            NBTTagCompound level = nbt.getCompoundTag("Level");
            NBTTagList sections = level.getTagList("Sections");
            if (sections == null || sections.tagCount() == 0) return null;

            return parseNbtSectionsToLod(cx, cz, sections);
        } catch (Throwable ignored) {
        } finally {
            if (in != null) {
                try { in.close(); } catch (IOException ignored) {}
            }
        }
        return null;
    }

    private static LodColumnData parseNbtSectionsToLod(int cx, int cz, NBTTagList sections) {
        NbtSource src = new NbtSource();
        int topSection = -1;
        for (int i = 0; i < sections.tagCount(); i++) {
            NBTTagCompound sec = (NBTTagCompound) sections.tagAt(i);
            int y = sec.getByte("Y");
            if (y < 0 || y >= 16) continue;
            byte[] blocks = sec.getByteArray("Blocks");
            if (blocks == null || blocks.length < 4096) continue;
            src.blocks[y] = blocks;
            if (sec.hasKey("Add")) src.add[y] = sec.getByteArray("Add");
            if (sec.hasKey("Data")) src.data[y] = sec.getByteArray("Data");
            if (sec.hasKey("SkyLight")) src.sky[y] = sec.getByteArray("SkyLight");
            if (y > topSection) topSection = y;
        }
        if (topSection < 0) return null;

        LodColumnData col = new LodColumnData(cx, cz);
        int maxY = (topSection << 4) + 15;
        boolean any = false;
        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                if (LodColumnScanner.scan(src, lx, lz, maxY, col)) any = true;
            }
        }
        return any ? col : null;
    }

    /** Blocos de um chunk lido do .mca (sem bioma: cor base do bloco). */
    private static final class NbtSource implements LodColumnScanner.Source {
        final byte[][] blocks = new byte[16][];
        final byte[][] add = new byte[16][];
        final byte[][] data = new byte[16][];
        final byte[][] sky = new byte[16][];

        private static int nibble(byte[] arr, int bIdx) {
            if (arr == null || (bIdx >> 1) >= arr.length) return -1;
            int d = arr[bIdx >> 1] & 0xFF;
            return (bIdx & 1) == 0 ? (d & 0x0F) : ((d >> 4) & 0x0F);
        }

        @Override public boolean sectionEmpty(int sy) { return blocks[sy] == null; }

        @Override public int id(int lx, int y, int lz) {
            if (y < 0 || y > 255 || blocks[y >> 4] == null) return 0;
            int sy = y >> 4, bIdx = ((y & 15) << 8) | (lz << 4) | lx;
            int id = blocks[sy][bIdx] & 0xFF;
            int a = nibble(add[sy], bIdx);
            return a > 0 ? id | (a << 8) : id;
        }

        @Override public int meta(int lx, int y, int lz) {
            if (y < 0 || y > 255) return 0;
            int m = nibble(data[y >> 4], ((y & 15) << 8) | (lz << 4) | lx);
            return m < 0 ? 0 : m;
        }

        @Override public int sky(int lx, int y, int lz) {
            if (y < 0 || y > 255) return 15;
            int v = nibble(sky[y >> 4], ((y & 15) << 8) | (lz << 4) | lx);
            return v < 0 ? 15 : v;
        }

        @Override public int color(Block block, int id, int meta) {
            return LodExtractor.getColorForIdMeta(id, meta);
        }
    }
}