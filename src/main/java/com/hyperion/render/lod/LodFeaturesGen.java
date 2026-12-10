package com.hyperion.render.lod;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import cpw.mods.fml.common.FMLLog;
import net.minecraft.world.biome.BiomeGenBase;
import net.minecraft.world.gen.feature.WorldGenBigMushroom;
import net.minecraft.world.gen.feature.WorldGenBigTree;
import net.minecraft.world.gen.feature.WorldGenCactus;
import net.minecraft.world.gen.feature.WorldGenForest;
import net.minecraft.world.gen.feature.WorldGenShrub;
import net.minecraft.world.gen.feature.WorldGenTrees;
import net.minecraft.world.gen.feature.WorldGenerator;

/**
 * Superficie de um setor com as arvores, cogumelos gigantes e cactos do bioma, plantados so no {@link LodCanvas}.
 * Quantidade e especie seguem o bioma; a posicao e aproximada. Nunca chama BiomeGenBase.decorate: o decorador e
 * compartilhado com o servidor.
 */
final class LodFeaturesGen {

    /** Biomas cujo gerador de arvores falhou: ficam sem arvores, o resto continua. */
    private static final Set<Integer> BROKEN_BIOMES =
            Collections.newSetFromMap(new ConcurrentHashMap<Integer, Boolean>());

    private final LodSurfaceGen surface;
    private LodCanvas canvas;
    private int sx, sz;
    private final BiomeGenBase[][] biomes = new BiomeGenBase[16][];
    // WorldGenBigTree guarda estado: a instancia do bioma e do servidor.
    private final WorldGenerator bigTree = new WorldGenBigTree(false);

    LodFeaturesGen(LodSurfaceGen surface) {
        this.surface = surface;
    }

    void begin(int sx, int sz) {
        if (canvas == null) canvas = new LodCanvas();
        surface.world.canvas = null; // um setor cancelado pode ter deixado o anterior
        canvas.begin(sx, sz);
        this.sx = sx;
        this.sz = sz;
        for (int c = 0; c < 16; c++) biomes[c] = null;
    }

    void addTerrain(int c) throws Exception {
        biomes[c] = surface.generateInto(canvas, (sx << 2) + (c & 3), (sz << 2) + (c >> 2));
    }

    /** Planta o que e seguro nesta thread; devolve os chunks que precisam da thread do servidor (biomas de mods). */
    List<Planter> plant() {
        surface.world.canvas = canvas;
        List<Planter> deferred = new ArrayList<Planter>();
        for (int c = 0; c < 16; c++) {
            if (biomes[c] == null) continue;
            Planter p = new Planter(c, biomes[c][(8 << 4) | 8]);
            while (p.step(false)) { }
            if (!p.finished()) deferred.add(p);
        }
        return deferred;
    }

    LodColumnData finish(int c) {
        surface.world.canvas = null;
        return canvas.scan((sx << 2) + (c & 3), (sz << 2) + (c >> 2), biomes[c]);
    }

    private static boolean isVanilla(Object o, String pkg) {
        return o.getClass().getName().startsWith(pkg);
    }

    /** Blocos que a copa pode avancar a partir do tronco: as arvores ficam inteiras dentro do setor. */
    private static int reach(WorldGenerator g) {
        Class<?> c = g.getClass();
        if (c == WorldGenTrees.class || c == WorldGenForest.class || c == WorldGenShrub.class) return 2;
        return g instanceof WorldGenBigTree || !isVanilla(g, "net.minecraft.world.gen.feature.") ? 6 : 3;
    }

    /** Vegetacao de um chunk, uma planta por passo. */
    final class Planter {
        private final BiomeGenBase biome;
        private final int x0, z0;
        private final Random rand;
        private int trees, mushrooms, cacti;
        private WorldGenerator next;

        Planter(int c, BiomeGenBase biome) {
            this.biome = biome;
            x0 = (c & 3) << 4;
            z0 = (c >> 2) << 4;
            long cx = (sx << 2) + (c & 3), cz = (sz << 2) + (c >> 2);
            rand = new Random(surface.world.getSeed() ^ (cx * 341873128712L + cz * 132897987541L));
            if (biome.theBiomeDecorator == null || BROKEN_BIOMES.contains(Integer.valueOf(biome.biomeID))) return;
            trees = Math.max(0, biome.theBiomeDecorator.treesPerChunk + (rand.nextInt(10) == 0 ? 1 : 0));
            mushrooms = Math.max(0, biome.theBiomeDecorator.bigMushroomsPerChunk);
            cacti = Math.max(0, biome.theBiomeDecorator.cactiPerChunk);
        }

        boolean finished() { return trees + mushrooms + cacti <= 0; }

        /** Uma planta. False se acabou ou, fora do servidor, se a proxima e de um mod. */
        boolean step(boolean onServer) {
            if (finished()) return false;
            try {
                if (trees > 0) {
                    if (!onServer && !isVanilla(biome, "net.minecraft.world.biome.")) return false;
                    if (next == null) next = biome.getRandomWorldGenForTrees(rand);
                    if (next != null && next.getClass() == WorldGenBigTree.class) next = bigTree;
                    if (next != null) {
                        if (!onServer && !isVanilla(next, "net.minecraft.world.gen.feature.")) return false;
                        next.setScale(1.0D, 1.0D, 1.0D);
                        place(next, reach(next), false);
                        next = null;
                    }
                    trees--;
                } else if (mushrooms > 0) {
                    mushrooms--;
                    place(new WorldGenBigMushroom(), 3, false);
                } else {
                    cacti--;
                    place(new WorldGenCactus(), 0, true);
                }
            } catch (Throwable t) {
                trees = mushrooms = cacti = 0;
                if (BROKEN_BIOMES.add(Integer.valueOf(biome.biomeID))) {
                    FMLLog.log(Level.WARNING, t, "[Hyperion152] Arvores distantes desativadas no bioma %s", biome.biomeName);
                }
            }
            return true;
        }

        private void place(WorldGenerator g, int margin, boolean randomY) {
            for (int attempt = 0; attempt < 4; attempt++) {
                int x = x0 + rand.nextInt(16), z = z0 + rand.nextInt(16);
                if (x < margin || z < margin || x > 63 - margin || z > 63 - margin) continue;
                x += sx << 6;
                z += sz << 6;
                g.generate(surface.world, rand, x, randomY ? rand.nextInt(128) : surface.world.getHeightValue(x, z), z);
                return;
            }
        }
    }
}
