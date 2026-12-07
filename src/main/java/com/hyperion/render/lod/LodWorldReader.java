package com.hyperion.render.lod;

import java.io.DataInputStream;
import java.io.File;
import java.io.IOException;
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
        byte[][] blockIds = new byte[16][];
        byte[][] addIds = new byte[16][];
        byte[][] blockData = new byte[16][];
        for (int i = 0; i < sections.tagCount(); i++) {
            NBTTagCompound sec = (NBTTagCompound) sections.tagAt(i);
            int y = sec.getByte("Y");
            if (y >= 0 && y < 16) {
                blockIds[y] = sec.getByteArray("Blocks");
                if (sec.hasKey("Add")) {
                    addIds[y] = sec.getByteArray("Add");
                }
                if (sec.hasKey("Data")) {
                    blockData[y] = sec.getByteArray("Data");
                }
            }
        }

        LodColumnData col = new LodColumnData(cx, cz);
        boolean any = false;
        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                int idx = (lz << 4) | lx;
                int foundY = -1;
                byte foundType = LodColumnData.TYPE_EMPTY;
                int foundColor = 0x7A7A7A;

                for (int y = 255; y >= 0; y--) {
                    int sy = y >> 4;
                    byte[] blocks = blockIds[sy];
                    if (blocks == null || blocks.length < 4096) {
                        y = (y & ~15);
                        continue;
                    }
                    int ly = y & 15;
                    int bIdx = (ly << 8) | (lz << 4) | lx;
                    int id = blocks[bIdx] & 0xFF;
                    if (addIds[sy] != null && (bIdx >> 1) < addIds[sy].length) {
                        int add = addIds[sy][bIdx >> 1] & 0xFF;
                        id |= ((bIdx & 1) == 0 ? (add & 0x0F) : ((add >> 4) & 0x0F)) << 8;
                    }
                    if (id <= 0 || LodExtractor.isIgnoredSurfaceBlock(id)) {
                        continue;
                    }

                    int meta = 0;
                    if (blockData[sy] != null && (bIdx >> 1) < blockData[sy].length) {
                        int d = blockData[sy][bIdx >> 1] & 0xFF;
                        meta = (bIdx & 1) == 0 ? (d & 0x0F) : ((d >> 4) & 0x0F);
                    }

                    foundY = y;
                    if (id == 8 || id == 9) {
                        foundType = LodColumnData.TYPE_WATER;
                    } else {
                        foundType = LodColumnData.TYPE_SOLID;
                    }
                    foundColor = LodExtractor.getColorForIdMeta(id, meta);
                    any = true;
                    break;
                }

                col.topY[idx] = (short) foundY;
                col.topColor[idx] = foundColor;
                col.topType[idx] = foundType;
                col.skyLight[idx] = 15;
            }
        }
        return any ? col : null;
    }
}