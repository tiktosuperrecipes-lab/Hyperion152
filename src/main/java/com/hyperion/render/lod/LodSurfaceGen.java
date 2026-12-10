package com.hyperion.render.lod;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Random;
import net.minecraft.block.Block;
import net.minecraft.world.WorldServer;
import net.minecraft.world.biome.BiomeGenBase;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.IChunkProvider;

/**
 * Gera a superficie de um chunk (relevo, biomas, agua, gelo e neve) com uma instancia propria do gerador do mundo.
 * Uma instancia por thread: o gerador guarda estado entre chamadas.
 */
final class LodSurfaceGen {

    /** Biomas ate esta temperatura congelam a agua e recebem neve (World.canSnowAtBody). */
    static final float SNOW_TEMPERATURE = 0.15F;

    final LodGenWorld world;
    private final IChunkProvider provider;
    /** Etapas separadas do gerador (terreno e superficie); null = so da para gerar o chunk inteiro. */
    private Method terrain, surface;
    private Field randField;
    private final BytesSource src = new BytesSource();
    private BiomeGenBase[] biomes;
    /** Amostragem grossa para longe; null se o gerador nao for o original do jogo. */
    final LodFarSampler far;
    final LodFeaturesGen features;

    /** Chamar na thread do servidor. */
    LodSurfaceGen(WorldServer real) {
        world = LodGenWorld.create(real);
        provider = world.provider.createChunkGenerator();
        findStages();
        far = LodFarSampler.create(world, provider);
        features = new LodFeaturesGen(this);
    }

    /**
     * Procura, na classe que implementa provideChunk, as etapas (int,int,byte[]) e (int,int,byte[],BiomeGenBase[])
     * do gerador original. Geradores de mods costumam ser copias dele; os diferentes usam o chunk inteiro.
     */
    private void findStages() {
        Class<?> c = provider.getClass();
        while (c != null && !declaresProvideChunk(c)) c = c.getSuperclass();
        if (c == null) return;
        Method t = null, s = null;
        int nt = 0, ns = 0;
        for (Method m : c.getDeclaredMethods()) {
            Class<?>[] p = m.getParameterTypes();
            if (m.getReturnType() != void.class || Modifier.isStatic(m.getModifiers()) || p.length < 3
                    || p[0] != int.class || p[1] != int.class || p[2] != byte[].class) continue;
            if (p.length == 3) { t = m; nt++; }
            else if (p.length == 4 && p[3] == BiomeGenBase[].class) { s = m; ns++; }
        }
        if (nt != 1 || ns != 1) return;
        t.setAccessible(true);
        s.setAccessible(true);
        for (Field f : c.getDeclaredFields()) {
            if (f.getType() == Random.class && !Modifier.isStatic(f.getModifiers())) {
                f.setAccessible(true);
                randField = f;
                break;
            }
        }
        terrain = t;
        surface = s;
    }

    private static boolean declaresProvideChunk(Class<?> c) {
        for (Method m : c.getDeclaredMethods()) {
            Class<?>[] p = m.getParameterTypes();
            if (m.getReturnType() == Chunk.class && p.length == 2 && p[0] == int.class && p[1] == int.class) return true;
        }
        return false;
    }

    /** Coluna em resolucao cheia, ou null se o chunk nao tem superficie. */
    LodColumnData generate(int cx, int cz) throws Exception {
        LodColumnData col;
        if (terrain == null) {
            col = LodExtractor.extractFromChunk(world, provider.provideChunk(cx, cz));
        } else {
            generateBlocks(cx, cz);
            col = scan(cx, cz);
        }
        if (col != null) col.source = LodColumnData.SRC_SURFACE;
        return col;
    }

    /** Poe no canvas o terreno do chunk (local 0..3 no setor) e devolve seus biomas. */
    BiomeGenBase[] generateInto(LodCanvas canvas, int cx, int cz) throws Exception {
        if (terrain != null) {
            generateBlocks(cx, cz);
            canvas.load(cx, cz, src.blocks);
            return biomes.clone();
        }
        Chunk chunk = provider.provideChunk(cx, cz);
        canvas.load(chunk);
        return world.getWorldChunkManager().getBiomeGenAt(null, cx << 4, cz << 4, 16, 16, false);
    }

    private void generateBlocks(int cx, int cz) throws Exception {
        if (randField != null) {
            ((Random) randField.get(provider)).setSeed((long) cx * 341873128712L + (long) cz * 132897987541L);
        }
        byte[] blocks = src.blocks;
        Arrays.fill(blocks, (byte) 0);
        Integer x = Integer.valueOf(cx), z = Integer.valueOf(cz);
        terrain.invoke(provider, x, z, blocks);
        biomes = world.getWorldChunkManager().getBiomeGenAt(biomes, cx << 4, cz << 4, 16, 16, false);
        surface.invoke(provider, x, z, blocks, biomes);
    }

    void cleanup() {
        world.getWorldChunkManager().cleanupCache();
    }

    private LodColumnData scan(int cx, int cz) {
        LodColumnData col = new LodColumnData(cx, cz);
        boolean any = false;
        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                src.biome = biomes[(lz << 4) | lx];
                if (src.biome.getFloatTemperature() <= SNOW_TEMPERATURE) freeze(lx, lz);
                if (LodColumnScanner.scan(src, lx, lz, 127, col)) any = true;
            }
        }
        return any ? col : null;
    }

    /** Gelo na agua exposta e neve sobre o resto, como no fim do populate do jogo. */
    private void freeze(int lx, int lz) {
        int base = (lx << 11) | (lz << 7), y = 127;
        while (y >= 0 && src.blocks[base | y] == 0) y--;
        if (y < 0) return;
        int id = src.blocks[base | y] & 0xFF;
        if (id == Block.waterStill.blockID) src.blocks[base | y] = (byte) Block.ice.blockID;
        else if (y < 127 && id != Block.ice.blockID) src.blocks[base | (y + 1)] = (byte) Block.snow.blockID;
    }

    /** Vetor de 128 de altura usado pelos geradores da 1.5.2 (x << 11 | z << 7 | y). */
    private static final class BytesSource implements LodColumnScanner.Source {
        final byte[] blocks = new byte[32768];
        BiomeGenBase biome;

        @Override public boolean sectionEmpty(int sy) { return sy > 7; }

        @Override public int id(int lx, int y, int lz) {
            return y < 0 || y > 127 ? 0 : blocks[(lx << 11) | (lz << 7) | y] & 0xFF;
        }

        @Override public int meta(int lx, int y, int lz) { return 0; }

        /** Sem cavernas, o ar ve o ceu; a agua escurece 3 niveis por bloco. */
        @Override public int sky(int lx, int y, int lz) {
            int depth = 0;
            while (depth < 5 && id(lx, y + depth, lz) == Block.waterStill.blockID) depth++;
            return 15 - 3 * depth;
        }

        @Override public int color(Block block, int id, int meta) {
            return LodExtractor.resolveBlockColor(block, id, meta, biome);
        }
    }
}
