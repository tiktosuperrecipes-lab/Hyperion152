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

    private LodColumnScanner() {
    }

    /** Preenche a coluna (lx,lz) de {@code out}; devolve false se nao ha superficie. */
    static boolean scan(Source src, int lx, int lz, int maxY, LodColumnData out) {
        int idx = (lz << 4) | lx;
        int y = next(src, lx, maxY, lz);
        if (y < 0) return false;

        int id = src.id(lx, y, lz);
        int sky = src.sky(lx, y + 1, lz);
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
            scanWater(src, lx, lz, y, color, out, idx);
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
                    if (trunkColor < 0) trunkColor = src.color(b, gid, (src.meta(lx, g, lz) & 3) | 4);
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
            setGround(src, lx, lz, g, groundCover, out, idx);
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

        // Camada suspensa: desce pelos solidos (e pelo ar escuro de salas/cavernas) ate um vao iluminado.
        int bottom = y;
        int limit = Math.max(0, y - MAX_LAYER_DEPTH);
        for (int yy = y - 1; yy >= limit; yy--) {
            int bid = src.id(lx, yy, lz);
            if (isWater(bid)) return true;
            if (blockAt(src, lx, yy, lz) != null || src.sky(lx, yy, lz) < OPEN_SKY) {
                bottom = yy;
                continue;
            }
            int g = next(src, lx, yy - 1, lz);
            if (g < 0) return true;
            int gid = src.id(lx, g, lz);
            if (isWater(gid)) {
                // Ponte/passarela sobre agua: o LOD fica com a agua (a camada fina some de longe).
                int wc = src.color(Block.blocksList[gid], gid, src.meta(lx, g, lz));
                out.topY[idx] = (short) g;
                out.skyLight[idx] = (byte) src.sky(lx, g + 1, lz);
                out.sideColor[idx] = wc;
                scanWater(src, lx, lz, g, wc, out, idx);
                return true;
            }
            out.canopyBottomY[idx] = (short) bottom;
            out.flags[idx] = LodColumnData.FLAG_FLOAT;
            setGround(src, lx, lz, g, -1, out, idx);
            return true;
        }
        return true;
    }

    private static void scanWater(Source src, int lx, int lz, int y, int color, LodColumnData out, int idx) {
        out.topType[idx] = LodColumnData.TYPE_WATER;
        out.topColor[idx] = color;
        out.canopyBottomY[idx] = (short) y;
        out.flags[idx] = 0;
        int g = y - 1;
        while ((g = next(src, lx, g, lz)) >= 0 && isWater(src.id(lx, g, lz))) g--;
        setGround(src, lx, lz, g, -1, out, idx);
    }

    private static void setGround(Source src, int lx, int lz, int g, int cover, LodColumnData out, int idx) {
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
        out.groundSky[idx] = (byte) src.sky(lx, g + 1, lz);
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
        return Block.blocksList[id];
    }

    private static boolean isWater(int id) {
        return id == Block.waterStill.blockID || id == Block.waterMoving.blockID;
    }
}
