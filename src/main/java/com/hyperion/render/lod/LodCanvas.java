package com.hyperion.render.lod;

import java.util.Arrays;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.world.biome.BiomeGenBase;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

/** Blocos de um setor (64 x 256 x 64) em memoria temporaria, reutilizado entre setores. Fora dele tudo e ar. */
final class LodCanvas implements LodColumnScanner.Source {

    /** Luz minima do ar coberto por copa ou encosta: a claridade entra pelos lados. */
    private static final int SIDE_LIGHT = 10;

    /** id << 4 | meta, indice x << 14 | z << 8 | y. */
    private final char[] cells = new char[64 * 64 * 256];
    /** Nenhum bloco acima deste Y na coluna (x << 6 | z). */
    private final short[] top = new short[64 * 64];
    private int baseX, baseZ, maxY;
    // Chunk e bioma vistos pela varredura do LOD.
    private int scanX, scanZ;
    private BiomeGenBase biome;

    void begin(int sx, int sz) {
        Arrays.fill(cells, (char) 0);
        Arrays.fill(top, (short) -1);
        baseX = sx << 6;
        baseZ = sz << 6;
        maxY = -1;
    }

    /** Vetor do gerador da 1.5.2 (x << 11 | z << 7 | y, 128 de altura). */
    void load(int cx, int cz, byte[] blocks) {
        int x0 = (cx << 4) - baseX, z0 = (cz << 4) - baseZ;
        for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++) {
            int from = (x << 11) | (z << 7);
            for (int y = 0; y < 128; y++) {
                int id = blocks[from | y] & 0xFF;
                if (id != 0) put(x0 + x, y, z0 + z, id << 4);
            }
        }
    }

    void load(Chunk chunk) {
        int x0 = (chunk.xPosition << 4) - baseX, z0 = (chunk.zPosition << 4) - baseZ;
        for (ExtendedBlockStorage s : chunk.getBlockStorageArray()) {
            if (s == null || s.isEmpty()) continue;
            for (int y = 0; y < 16; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                int id = s.getExtBlockID(x, y, z);
                if (id != 0) put(x0 + x, s.getYLocation() + y, z0 + z, (id << 4) | s.getExtBlockMetadata(x, y, z));
            }
        }
    }

    boolean contains(int x, int y, int z) {
        return ((x - baseX) & ~63) == 0 && ((z - baseZ) & ~63) == 0 && (y & ~255) == 0;
    }

    int get(int x, int y, int z) {
        return contains(x, y, z) ? cells[((x - baseX) << 14) | ((z - baseZ) << 8) | y] : 0;
    }

    boolean set(int x, int y, int z, int id, int meta) {
        if (!contains(x, y, z)) return false;
        put(x - baseX, y, z - baseZ, (id << 4) | (meta & 15));
        return true;
    }

    private void put(int lx, int y, int lz, int cell) {
        cells[(lx << 14) | (lz << 8) | y] = (char) cell;
        if (cell == 0) return;
        if (y > top[(lx << 6) | lz]) top[(lx << 6) | lz] = (short) y;
        if (y > maxY) maxY = y;
    }

    /** Como World.getHeightValue: primeiro Y acima do bloco mais alto que segura luz. */
    int heightValue(int x, int z) {
        if (!contains(x, 0, z)) return 0;
        int col = ((x - baseX) << 14) | ((z - baseZ) << 8);
        int y = top[((x - baseX) << 6) | (z - baseZ)];
        while (y >= 0 && Block.lightOpacity[cells[col | y] >> 4] == 0) y--;
        return y + 1;
    }

    /** Varre o chunk para o LOD, com gelo e neve nos biomas frios. */
    LodColumnData scan(int cx, int cz, BiomeGenBase[] biomes) {
        scanX = (cx << 4) - baseX;
        scanZ = (cz << 4) - baseZ;
        LodColumnData col = new LodColumnData(cx, cz);
        boolean any = false;
        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                biome = biomes[(lz << 4) | lx];
                if (biome.getFloatTemperature() <= LodSurfaceGen.SNOW_TEMPERATURE) freeze(scanX + lx, scanZ + lz);
                if (LodColumnScanner.scan(this, lx, lz, Math.min(255, maxY + 1), col)) any = true;
            }
        }
        col.source = LodColumnData.SRC_FEATURES;
        return any ? col : null;
    }

    private void freeze(int lx, int lz) {
        int base = (lx << 14) | (lz << 8), y = top[(lx << 6) | lz];
        for (; y >= 0; y--) {
            Block b = Block.blocksList[cells[base | y] >> 4];
            if (b != null && (b.blockMaterial.blocksMovement() || b.blockMaterial.isLiquid())) break;
        }
        if (y < 0 || y >= 255) return;
        int id = cells[base | y] >> 4;
        if (id == Block.waterStill.blockID) {
            put(lx, y, lz, Block.ice.blockID << 4);
        } else if (cells[base | (y + 1)] == 0 && id != Block.ice.blockID
                && (Block.opaqueCubeLookup[id] || Block.blocksList[id].blockMaterial == Material.leaves)) {
            put(lx, y + 1, lz, Block.snow.blockID << 4);
        }
    }

    private int column(int lx, int lz) { return ((scanX + lx) << 14) | ((scanZ + lz) << 8); }

    @Override public boolean sectionEmpty(int sy) { return (sy << 4) > maxY; }

    @Override public int id(int lx, int y, int lz) { return (y & ~255) != 0 ? 0 : cells[column(lx, lz) | y] >> 4; }

    @Override public int meta(int lx, int y, int lz) { return (y & ~255) != 0 ? 0 : cells[column(lx, lz) | y] & 15; }

    /** Luz que desce pela coluna, descontando folhas e agua; o ar coberto recebe a claridade lateral. */
    @Override public int sky(int lx, int y, int lz) {
        if ((y & ~255) != 0) return 15;
        int col = column(lx, lz), light = 15;
        for (int yy = top[((scanX + lx) << 6) | (scanZ + lz)]; yy >= y && light > 0; yy--) {
            int opacity = Block.lightOpacity[cells[col | yy] >> 4];
            light -= light < 15 && opacity == 0 ? 1 : opacity; // abaixo de 15 a luz perde 1 por bloco ate no ar
        }
        int here = cells[col | y] >> 4;
        return Block.lightOpacity[here] <= 1 ? Math.max(light, SIDE_LIGHT) : Math.max(light, 0);
    }

    @Override public int color(Block block, int id, int meta) {
        return LodExtractor.resolveBlockColor(block, id, meta, biome);
    }
}
