package com.hyperion.render.lod;

import net.minecraft.block.Block;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.world.World;
import net.minecraft.world.biome.BiomeGenBase;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.NibbleArray;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

/**
 * Blocos de um chunk fora do mundo: copia propria de um chunk carregado ou secoes lidas do .mca.
 * Nao guarda referencia a nada do jogo, entao pode ser varrida em outra thread mesmo depois de o chunk sumir.
 */
final class LodChunkSnapshot implements LodColumnScanner.Source {

    final int cx, cz;
    private final byte[][] blocks = new byte[16][], add = new byte[16][], data = new byte[16][], sky = new byte[16][];
    private final byte[] biomes;
    private BiomeGenBase biome;
    private int topSection = -1;

    private LodChunkSnapshot(int cx, int cz, byte[] biomes) {
        this.cx = cx;
        this.cz = cz;
        this.biomes = biomes;
    }

    /** Copia os arrays do chunk (~20 us); null se ele esta vazio. Chamar na thread dona do mundo. */
    static LodChunkSnapshot copyOf(World world, Chunk chunk) {
        byte[] biomes = chunk.getBiomeArray().clone();
        LodChunkSnapshot s = new LodChunkSnapshot(chunk.xPosition, chunk.zPosition, biomes);
        ExtendedBlockStorage[] st = chunk.getBlockStorageArray();
        for (int y = 0; y < 16; y++) {
            if (st[y] == null || st[y].isEmpty()) continue;
            s.blocks[y] = st[y].getBlockLSBArray().clone();
            s.add[y] = copy(st[y].getBlockMSBArray());
            s.data[y] = copy(st[y].getMetadataArray());
            s.sky[y] = copy(st[y].getSkylightArray());
            s.topSection = y;
        }
        if (s.topSection < 0) return null;
        for (int i = 0; i < biomes.length; i++) {
            if (BiomeGenBase.biomeList[biomes[i] & 0xFF] != null) continue;
            BiomeGenBase b = world.getBiomeGenForCoords((s.cx << 4) | (i & 15), (s.cz << 4) | (i >> 4));
            if (b != null) biomes[i] = (byte) b.biomeID;
        }
        return s;
    }

    /** Secoes salvas no .mca; null se nao ha nenhuma. */
    static LodChunkSnapshot fromNbt(int cx, int cz, NBTTagCompound level) {
        NBTTagList sections = level.getTagList("Sections");
        byte[] biomes = level.hasKey("Biomes") ? level.getByteArray("Biomes") : null;
        LodChunkSnapshot s = new LodChunkSnapshot(cx, cz, biomes != null && biomes.length == 256 ? biomes : null);
        for (int i = 0; i < sections.tagCount(); i++) {
            NBTTagCompound sec = (NBTTagCompound) sections.tagAt(i);
            int y = sec.getByte("Y");
            if (y < 0 || y >= 16) continue;
            byte[] ids = sec.getByteArray("Blocks");
            if (ids == null || ids.length < 4096) continue;
            s.blocks[y] = ids;
            if (sec.hasKey("Add")) s.add[y] = sec.getByteArray("Add");
            if (sec.hasKey("Data")) s.data[y] = sec.getByteArray("Data");
            if (sec.hasKey("SkyLight")) s.sky[y] = sec.getByteArray("SkyLight");
            if (y > s.topSection) s.topSection = y;
        }
        return s.topSection < 0 ? null : s;
    }

    /** Todas as colunas tem bioma conhecido (as cores saem iguais as de um chunk carregado). */
    boolean hasAllBiomes() {
        if (biomes == null) return false;
        for (int i = 0; i < biomes.length; i++) if (BiomeGenBase.biomeList[biomes[i] & 0xFF] == null) return false;
        return true;
    }

    LodColumnData scan() {
        LodColumnData col = new LodColumnData(cx, cz);
        int maxY = (topSection << 4) + 15;
        boolean any = false;
        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                biome = biomes != null ? BiomeGenBase.biomeList[biomes[(lz << 4) | lx] & 0xFF] : null;
                if (LodColumnScanner.scan(this, lx, lz, maxY, col)) any = true;
            }
        }
        return any ? col : null;
    }

    private static byte[] copy(NibbleArray a) {
        return a == null ? null : a.data.clone();
    }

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
        return LodExtractor.resolveBlockColor(block, id, meta, biome);
    }
}
