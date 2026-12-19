package com.hyperion.render.lod;

import net.minecraft.block.Block;
import net.minecraft.block.BlockLog;
import net.minecraft.block.material.Material;

/**
 * Varredura vertical de uma coluna para o LOD, comum ao extrator (chunks carregados) e ao leitor de .mca.
 * Alem do topo, separa copa de folhas, chao sob a copa (com tronco) e fundo da agua.
 */
final class LodColumnScanner {

    /** Acesso aos blocos de um chunk (coordenadas locais). */
    interface Source {
        /** Secao de 16 blocos sem dados (pula direto). */
        boolean sectionEmpty(int sy);
        /** Id do bloco; 0 fora do mundo ou em secao vazia. */
        int id(int lx, int y, int lz);
        int meta(int lx, int y, int lz);
        /** Luz do ceu 0..15 (15 quando desconhecida ou acima do mundo). */
        int sky(int lx, int y, int lz);
        int color(Block block, int id, int meta);
    }

    /** Vaos de ar tolerados dentro de uma copa (pinheiros tem camadas espacadas). */
    private static final int MAX_CANOPY_GAP = 3;
    /** Ar com essa luz do ceu e vao aberto (sob pas, passarelas, sacadas); mais escuro = caverna/sala fechada. */
    private static final int OPEN_SKY = 2;
    /** Profundidade maxima procurada para o fundo de uma camada suspensa. */
    private static final int MAX_LAYER_DEPTH = 64;
    /** Sem luz do ceu valida: espessura maxima de uma camada de construcao sobre um vao. */
    private static final int MAX_UNLIT_LAYER = 32;
    /** Casca do tronco sob a copa. */
    private static final float TRUNK_SHADE = 0.6F;
    /** Profundidade procurada abaixo do topo ate achar a rocha sob o solo. */
    private static final int SOIL_SCAN = 8;

    private LodColumnScanner() {
    }

    /** Preenche a coluna (lx,lz) de {@code out}; devolve false se nao ha superficie. */
    static boolean scan(Source src, int lx, int lz, int maxY, LodColumnData out) {
        int idx = (lz << 4) | lx;
        int y = next(src, lx, maxY, lz);
        if (y < 0) return false;

        int id = src.id(lx, y, lz);
        // Acima do topo a luz do ceu e sempre alta; se nao for, o chunk (mapa editado/.mca) nao tem luz calculada.
        int rawSky = src.sky(lx, y + 1, lz);
        boolean lit = rawSky >= 8;
        int sky = lit ? rawSky : 15;
        int cover = -1;
        if (id == Block.snow.blockID) {
            // Neve fina: so cobre o bloco de baixo (cor do topo), sem subir 1 bloco inteiro.
            cover = src.color(Block.snow, id, src.meta(lx, y, lz));
            int below = next(src, lx, y - 1, lz);
            if (below >= 0) {
                y = below;
                id = src.id(lx, y, lz);
            }
        }
        Block block = Block.blocksList[id];
        int color = src.color(block, id, src.meta(lx, y, lz));

        out.topY[idx] = (short) y;
        out.skyLight[idx] = (byte) sky;
        out.sideColor[idx] = color;
        out.flags[idx] = 0;

        if (isWater(id)) {
            scanWater(src, lx, lz, y, color, out, idx, lit);
            return true;
        }

        if (block.blockMaterial == Material.leaves) {
            out.topType[idx] = LodColumnData.TYPE_LEAVES;
            out.topColor[idx] = cover >= 0 ? cover : color;

            int lastLeaf = y, gap = 0;
            for (int yy = y - 1; yy >= 0; yy--) {
                Block b = blockAt(src, lx, yy, lz);
                if (b == null) {
                    if (++gap > MAX_CANOPY_GAP) break;
                    continue;
                }
                if (b.blockMaterial != Material.leaves) break;
                lastLeaf = yy;
                gap = 0;
            }
            out.canopyBottomY[idx] = (short) lastLeaf;

            int trunkColor = -1, groundCover = -1;
            int g = lastLeaf - 1;
            while ((g = next(src, lx, g, lz)) >= 0) {
                int gid = src.id(lx, g, lz);
                Block b = Block.blocksList[gid];
                if (b.blockMaterial == Material.leaves) { g--; continue; }
                if (b instanceof BlockLog) {
                    // Casca: com a orientacao leste-oeste o topo do icone e a lateral do tronco (nao os aneis).
                    // Escurecida: no chunk real o tronco fica na sombra/AO da copa.
                    if (trunkColor < 0) trunkColor = scale(src.color(b, gid, (src.meta(lx, g, lz) & 3) | 4), TRUNK_SHADE);
                    g--;
                    continue;
                }
                if (gid == Block.snow.blockID) {
                    groundCover = src.color(b, gid, src.meta(lx, g, lz));
                    g--;
                    continue;
                }
                break;
            }
            setGround(src, lx, lz, g, groundCover, out, idx, lit);
            if (trunkColor >= 0 && g >= 0) {
                out.flags[idx] = LodColumnData.FLAG_TRUNK;
                out.groundColor[idx] = trunkColor;
            }
            return true;
        }

        out.topType[idx] = LodColumnData.TYPE_SOLID;
        out.topColor[idx] = cover >= 0 ? cover : color;
        out.canopyBottomY[idx] = (short) y;
        out.groundY[idx] = (short) y;
        out.groundColor[idx] = out.topColor[idx];
        out.groundSky[idx] = (byte) sky;

        boolean natural = isNatural(block, id);
        if (natural) layers(src, lx, lz, y, block, color, out, idx);
        else {
            // Construcao: a lateral mostra a parede sob o telhado/beiral, nao a cor do topo.
            int wall = wallColor(src, lx, lz, y, id);
            if (wall >= 0) out.sideColor[idx] = wall;
        }

        // Camada suspensa: entre os vaos abertos da coluna (ar iluminado), o maior separa a camada do chao;
        // andares empilhados (estacao, predio) ficam dentro da camada. Ar escuro de salas/cavernas conta como solido.
        // Sem luz valida: terreno natural nao tem vao (cavernas); construcao so ate MAX_UNLIT_LAYER de espessura.
        if (!lit && natural) return true;
        int runBottom = y, bestGap = 0, bottom = -1, g = -1;
        int limit = Math.max(0, y - MAX_LAYER_DEPTH);
        int yy = y - 1;
        while (yy >= limit) {
            if (isWater(src.id(lx, yy, lz))) break;
            if (blockAt(src, lx, yy, lz) != null || (lit && src.sky(lx, yy, lz) < OPEN_SKY)) {
                runBottom = yy--;
                continue;
            }
            if (!lit && y - runBottom > MAX_UNLIT_LAYER) break;
            int ng = next(src, lx, yy - 1, lz);
            if (ng < 0) break;
            if (yy - ng >= bestGap) { // empate: o vao mais baixo (camada mais completa)
                bestGap = yy - ng;
                bottom = runBottom;
                g = ng;
            }
            if (isWater(src.id(lx, ng, lz))) break;
            runBottom = ng;
            yy = ng - 1;
        }
        if (g >= 0) {
            int gid = src.id(lx, g, lz);
            if (isWater(gid)) {
                // Ponte/passarela sobre agua: o LOD fica com a agua (a camada fina some de longe).
                int wc = src.color(Block.blocksList[gid], gid, src.meta(lx, g, lz));
                out.topY[idx] = (short) g;
                out.skyLight[idx] = (byte) (lit ? src.sky(lx, g + 1, lz) : 15);
                out.sideColor[idx] = wc;
                scanWater(src, lx, lz, g, wc, out, idx, lit);
                return true;
            }
            out.canopyBottomY[idx] = (short) bottom;
            out.flags[idx] = LodColumnData.FLAG_FLOAT;
            setGround(src, lx, lz, g, -1, out, idx, lit);
            return true;
        }
        return true;
    }

    private static void scanWater(Source src, int lx, int lz, int y, int color, LodColumnData out, int idx,
            boolean lit) {
        out.topType[idx] = LodColumnData.TYPE_WATER;
        out.topColor[idx] = color;
        out.canopyBottomY[idx] = (short) y;
        out.flags[idx] = 0;
        int g = y - 1;
        while ((g = next(src, lx, g, lz)) >= 0 && isWater(src.id(lx, g, lz))) g--;
        setGround(src, lx, lz, g, -1, out, idx, lit);
    }

    /**
     * Camadas da lateral do terreno natural: sideColor = solo logo abaixo do topo (terra, areia, ...) e deepColor =
     * primeira rocha abaixo dele, com a espessura do solo. Topo de rocha exposta: espessura 0 (lateral toda rocha).
     */
    private static void layers(Source src, int lx, int lz, int y, Block top, int topColor, LodColumnData out, int idx) {
        if (!isSoil(top)) {
            out.deepColor[idx] = LodColumnData.packDeep(topColor, 0);
            return;
        }
        int soil = -1, depth = SOIL_SCAN + 1, rock = -1;
        for (int yy = y - 1; yy >= Math.max(0, y - SOIL_SCAN); yy--) {
            Block b = blockAt(src, lx, yy, lz);
            int bid = src.id(lx, yy, lz);
            if (b == null || isWater(bid)) break; // caverna/agua: o solo segue ate onde se ve
            int c = src.color(b, bid, src.meta(lx, yy, lz));
            if (isSoil(b)) {
                if (soil < 0) soil = c;
                continue;
            }
            rock = c;
            depth = y - yy;
            break;
        }
        // Grama direto sobre rocha: a lateral do bloco de grama e terra.
        if (soil < 0) soil = top.blockMaterial == Material.grass ? src.color(Block.dirt, Block.dirt.blockID, 0) : topColor;
        out.sideColor[idx] = soil;
        out.deepColor[idx] = LodColumnData.packDeep(rock >= 0 ? rock : soil, depth);
    }

    private static boolean isSoil(Block b) {
        Material m = b.blockMaterial;
        return m == Material.grass || m == Material.ground || m == Material.sand || m == Material.clay
                || m == Material.craftedSnow || m == Material.snow;
    }

    /** Terreno natural: o topo representa a lateral e o subsolo e macico. */
    private static boolean isNatural(Block b, int id) {
        Material m = b.blockMaterial;
        return id == Block.stone.blockID || m == Material.grass || m == Material.ground || m == Material.sand
                || m == Material.clay || m == Material.craftedSnow || m == Material.snow;
    }

    /** Cor do primeiro bloco diferente do topo logo abaixo dele (parede sob telhado); -1 se nao ha. */
    private static int wallColor(Source src, int lx, int lz, int y, int topId) {
        for (int yy = y - 1; yy >= Math.max(0, y - 4); yy--) {
            Block b = blockAt(src, lx, yy, lz);
            if (b == null) break;
            int bid = src.id(lx, yy, lz);
            if (bid == topId || isWater(bid)) continue;
            return src.color(b, bid, src.meta(lx, yy, lz));
        }
        return -1;
    }

    private static int scale(int rgb, float f) {
        return ((int) (((rgb >> 16) & 0xFF) * f) << 16) | ((int) (((rgb >> 8) & 0xFF) * f) << 8)
                | (int) ((rgb & 0xFF) * f);
    }

    private static void setGround(Source src, int lx, int lz, int g, int cover, LodColumnData out, int idx,
            boolean lit) {
        if (g < 0) {
            out.groundY[idx] = -1;
            out.groundColor[idx] = out.sideColor[idx];
            out.groundSky[idx] = out.skyLight[idx];
            return;
        }
        int gid = src.id(lx, g, lz);
        out.groundY[idx] = (short) g;
        out.groundColor[idx] = cover >= 0 ? cover
                : src.color(Block.blocksList[gid], gid, src.meta(lx, g, lz));
        out.groundSky[idx] = (byte) (lit ? src.sky(lx, g + 1, lz) : 15);
    }

    /** Primeiro Y <= y com bloco relevante (nao ar, nao planta/decoracao); -1 se nenhum. */
    private static int next(Source src, int lx, int y, int lz) {
        while (y >= 0) {
            if (src.sectionEmpty(y >> 4)) {
                y = (y & ~15) - 1;
                continue;
            }
            if (blockAt(src, lx, y, lz) != null) return y;
            y--;
        }
        return -1;
    }

    private static Block blockAt(Source src, int lx, int y, int lz) {
        int id = src.id(lx, y, lz);
        if (id <= 0 || id >= Block.blocksList.length || LodExtractor.isIgnoredSurfaceBlock(id)) return null;
        if (id == Block.ice.blockID) {
            // Gelo so e solido como lago congelado (sobre agua, gelo ou o leito na margem rasa); em construcao e vidro.
            int below = src.id(lx, y - 1, lz);
            Block bed = below > 0 && below < Block.blocksList.length ? Block.blocksList[below] : null;
            if (below != id && !isWater(below) && (bed == null || !isNatural(bed, below))) return null;
        }
        return Block.blocksList[id];
    }

    private static boolean isWater(int id) {
        return id == Block.waterStill.blockID || id == Block.waterMoving.blockID;
    }
}
