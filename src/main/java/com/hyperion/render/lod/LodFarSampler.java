package com.hyperion.render.lod;

import java.lang.reflect.Field;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.util.MathHelper;
import net.minecraft.world.World;
import net.minecraft.world.biome.BiomeGenBase;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.gen.ChunkProviderGenerate;
import net.minecraft.world.gen.NoiseGeneratorOctaves;

/**
 * Relevo aproximado de um setor 64x64 para longe: a mesma densidade do ChunkProviderGenerate, calculada so a cada
 * 8 ou 16 blocos (o jogo usa 4), sem montar blocos.
 */
final class LodFarSampler {

    private static final int LEVELS = 17;
    private static final int SEA_TOP = 62;

    private final World world;
    private final NoiseGeneratorOctaves[] gens;
    private final float[] parabolic = new float[25];
    private double[] n1, n2, n3, n6;
    private BiomeGenBase[] biomes;
    private final double[] density = new double[LEVELS];

    private LodFarSampler(World world, NoiseGeneratorOctaves[] gens) {
        this.world = world;
        this.gens = gens;
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) {
            parabolic[x + 2 + (z + 2) * 5] = 10.0F / MathHelper.sqrt_float(x * x + z * z + 0.2F);
        }
    }

    /** Null quando o gerador nao e o original. Os geradores de ruido ja incluem trocas feitas por mods. */
    static LodFarSampler create(World world, IChunkProvider provider) {
        if (provider.getClass() != ChunkProviderGenerate.class) return null;
        NoiseGeneratorOctaves[] g = new NoiseGeneratorOctaves[6];
        int n = 0;
        try {
            for (Field f : ChunkProviderGenerate.class.getDeclaredFields()) {
                if (n == 6) break;
                if (f.getType() != NoiseGeneratorOctaves.class) continue;
                f.setAccessible(true);
                g[n++] = (NoiseGeneratorOctaves) f.get(provider);
            }
        } catch (IllegalAccessException e) {
            return null;
        }
        return n == 6 ? new LodFarSampler(world, g) : null;
    }

    /** Alturas (ultimo Y solido, -1 = nenhum) nos (64/spacing + 1)^2 cantos da malha, indice x * n + z. */
    int[] heights(int sx, int sz, int spacing) {
        int n = 64 / spacing + 1, st = spacing / 4;
        int x0 = sx * (64 / spacing), z0 = sz * (64 / spacing);
        double s = 684.412D;
        n6 = gens[5].generateNoiseOctaves(n6, x0, z0, n, n, 200.0D * st, 200.0D * st, 0.5D);
        n3 = gens[2].generateNoiseOctaves(n3, x0, 0, z0, n, LEVELS, n, s / 80.0D * st, s / 160.0D, s / 80.0D * st);
        n1 = gens[0].generateNoiseOctaves(n1, x0, 0, z0, n, LEVELS, n, s * st, s, s * st);
        n2 = gens[1].generateNoiseOctaves(n2, x0, 0, z0, n, LEVELS, n, s * st, s, s * st);
        // Biomas na escala 1:4 do gerador, com 2 de margem para a media ponderada.
        biomes = world.getWorldChunkManager().getBiomesForGeneration(biomes, sx * 16 - 2, sz * 16 - 2, 21, 21);

        int[] out = new int[n * n];
        int i3 = 0;
        for (int x = 0; x < n; x++) {
            for (int z = 0; z < n; z++) {
                densityColumn(x * st, z * st, n6[x * n + z], i3);
                i3 += LEVELS;
                out[x * n + z] = topOf(density);
            }
        }
        return out;
    }

    /** Uma coluna de ChunkProviderGenerate.initializeNoiseField. */
    private void densityColumn(int bx, int bz, double depthNoise, int i3) {
        BiomeGenBase center = biomes[bx + 2 + (bz + 2) * 21];
        float max = 0.0F, min = 0.0F, total = 0.0F;
        for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) {
            BiomeGenBase b = biomes[bx + dx + 2 + (bz + dz + 2) * 21];
            float w = parabolic[dx + 2 + (dz + 2) * 5] / (b.minHeight + 2.0F);
            if (b.minHeight > center.minHeight) w /= 2.0F;
            max += b.maxHeight * w;
            min += b.minHeight * w;
            total += w;
        }
        max = max / total * 0.9F + 0.1F;
        min = (min / total * 4.0F - 1.0F) / 8.0F;

        double d = depthNoise / 8000.0D;
        if (d < 0.0D) d = -d * 0.3D;
        d = d * 3.0D - 2.0D;
        if (d < 0.0D) d = Math.max(d / 2.0D, -1.0D) / 1.4D / 2.0D;
        else d = Math.min(d, 1.0D) / 8.0D;

        double base = ((double) min + d * 0.2D) * LEVELS / 16.0D;
        double mid = LEVELS / 2.0D + base * 4.0D;
        for (int k = 0; k < LEVELS; k++) {
            double fall = (k - mid) * 12.0D / max;
            if (fall < 0.0D) fall *= 4.0D;
            double a = n1[i3 + k] / 512.0D, b = n2[i3 + k] / 512.0D;
            double t = (n3[i3 + k] / 10.0D + 1.0D) / 2.0D;
            double v = (t < 0.0D ? a : (t > 1.0D ? b : a + (b - a) * t)) - fall;
            if (k > LEVELS - 4) {
                double f = (float) (k - (LEVELS - 4)) / 3.0F;
                v = v * (1.0D - f) - 10.0D * f;
            }
            density[k] = v;
        }
    }

    private static int topOf(double[] d) {
        for (int k = LEVELS - 2; k >= 0; k--) {
            if (d[k] <= 0.0D && d[k + 1] <= 0.0D) continue;
            for (int l = 7; l >= 0; l--) {
                if (d[k] + (d[k + 1] - d[k]) * 0.125D * l > 0.0D) return k * 8 + l;
            }
        }
        return -1;
    }

    /** Os 16 chunks do setor (indice z * 4 + x) na resolucao {@code res} (8 ou 16). */
    LodColumnData[] sector(int sx, int sz, int res) {
        int[] h = heights(sx, sz, res);
        int n = 64 / res + 1, per = 16 / res;
        LodColumnData[] out = new LodColumnData[16];
        for (int c = 0; c < 16; c++) {
            LodColumnData col = new LodColumnData((sx << 2) + (c & 3), (sz << 2) + (c >> 2), res);
            col.source = LodColumnData.SRC_SURFACE;
            for (int z = 0; z < per; z++) for (int x = 0; x < per; x++) {
                int gx = (c & 3) * per + x, gz = (c >> 2) * per + z;
                int i = gx * n + gz;
                int y = (h[i] + h[i + 1] + h[i + n] + h[i + n + 1] + 2) >> 2;
                int b = (gx * res + res / 2) >> 2, bz = (gz * res + res / 2) >> 2;
                fill(col, z * per + x, Math.max(0, y), biomes[b + 2 + (bz + 2) * 21]);
            }
            out[c] = col;
        }
        return out;
    }

    private static void fill(LodColumnData col, int i, int y, BiomeGenBase biome) {
        boolean cold = biome.getFloatTemperature() <= LodSurfaceGen.SNOW_TEMPERATURE;
        int top = biome.topBlock & 0xFF;
        col.skyLight[i] = 15;
        col.groundSky[i] = 15;
        if (y < SEA_TOP) {
            Block surface = cold ? Block.ice : Block.waterStill;
            col.topType[i] = cold ? LodColumnData.TYPE_SOLID : LodColumnData.TYPE_WATER;
            col.topY[i] = SEA_TOP;
            col.canopyBottomY[i] = SEA_TOP;
            col.topColor[i] = LodExtractor.resolveBlockColor(surface, surface.blockID, 0, biome);
            col.sideColor[i] = col.topColor[i];
            col.groundY[i] = (short) (cold ? SEA_TOP : y);
            col.groundColor[i] = cold ? col.topColor[i] : blockColor(biome.fillerBlock & 0xFF, biome);
            if (!cold) col.groundSky[i] = (byte) Math.max(0, 15 - 3 * (SEA_TOP - y));
            return;
        }
        col.topType[i] = LodColumnData.TYPE_SOLID;
        col.topY[i] = (short) y;
        col.canopyBottomY[i] = (short) y;
        col.groundY[i] = (short) y;
        int filler = biome.fillerBlock & 0xFF;
        Block topBlock = Block.blocksList[top];
        boolean rockTop = topBlock == null || topBlock.blockMaterial == Material.rock;
        col.topColor[i] = cold ? blockColor(Block.snow.blockID, biome) : blockColor(top, biome);
        col.sideColor[i] = rockTop ? blockColor(top, biome) : blockColor(filler, biome);
        // Sob areia o vanilla gera arenito; nos demais, pedra (cores reais do atlas).
        int rock = rockTop ? col.sideColor[i]
                : blockColor(filler == Block.sand.blockID ? Block.sandStone.blockID : Block.stone.blockID, biome);
        col.deepColor[i] = LodColumnData.packDeep(rock, rockTop ? 0 : FAR_SOIL);
        col.groundColor[i] = col.topColor[i];
    }

    /** Espessura do solo (topo + filler) no terreno gerado ao longe. */
    private static final int FAR_SOIL = 4;

    private static int blockColor(int id, BiomeGenBase biome) {
        Block b = Block.blocksList[id] != null ? Block.blocksList[id] : Block.stone;
        return LodExtractor.resolveBlockColor(b, b.blockID, 0, biome);
    }
}
