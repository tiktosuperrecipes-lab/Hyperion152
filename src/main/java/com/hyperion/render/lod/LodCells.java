package com.hyperion.render.lod;

import java.util.Arrays;

/**
 * Grade de celulas de um setor (64x64 blocos / passo) com 1 celula de borda vinda dos setores vizinhos.
 * Cada celula tem ate 2 intervalos solidos: 0 = chao (ou fundo da agua) e 1 = copa de folhas flutuante;
 * celulas de agua tem ainda a superficie em wTop (desenhada a parte, no G-buffer da agua).
 */
final class LodCells {

    static final float WATER_TOP = 8.0F / 9.0F; // altura da agua parada do vanilla
    /** avgColor: colunas com camada suspensa (copa de folhas ou solido flutuante). */
    private static final byte WANT_LAYER = 9;

    final int n, pad, step;
    final byte[] type;
    final boolean[] has0, top0Face, has1, bottom1Face;
    final float[] hi0, lo1, hi1, wTop;
    final int[] top0Col, side0Col, a0, top1Col, side1Col, a1, wCol, wA;
    /** Passo > 1: tronco de 1 bloco sob a copa (offset dx | dz << 8 dentro da celula, cor da casca). */
    final boolean[] hasTrunk;
    final int[] trunkOff, trunkCol;
    /** Chao solido natural: cor media da rocha e espessura media do solo sob o topo (-1 = lateral de cor unica). */
    final int[] deep0Col;
    final float[] soil0;

    private final float[] hs;
    private final int[] sums = new int[4];

    LodCells(int step) {
        this.step = step;
        this.n = 64 / step;
        this.pad = n + 2;
        int size = pad * pad;
        type = new byte[size];
        has0 = new boolean[size]; top0Face = new boolean[size];
        has1 = new boolean[size]; bottom1Face = new boolean[size];
        hi0 = new float[size]; lo1 = new float[size]; hi1 = new float[size]; wTop = new float[size];
        wCol = new int[size]; wA = new int[size];
        top0Col = new int[size]; side0Col = new int[size]; a0 = new int[size];
        top1Col = new int[size]; side1Col = new int[size]; a1 = new int[size];
        hasTrunk = new boolean[size]; trunkOff = new int[size]; trunkCol = new int[size];
        deep0Col = new int[size]; soil0 = new float[size];
        hs = new float[step * step];
    }

    int index(int gx, int gz) {
        return (gz + 1) * pad + (gx + 1);
    }

    /** Amostra a celula (gx,gz) a partir dos chunks 6x6 (setor no centro). Borda = so altura minima do chao. */
    void sample(LodColumnData[] chunks6x6, int gx, int gz, boolean border) {
        int ci = index(gx, gz);
        int bx = gx * step, bz = gz * step;
        LodColumnData col = chunks6x6[((bz >> 4) + 1) * 6 + ((bx >> 4) + 1)];
        type[ci] = LodColumnData.TYPE_EMPTY;
        has0[ci] = false; has1[ci] = false; top0Face[ci] = false; bottom1Face[ci] = false; hasTrunk[ci] = false;
        wTop[ci] = 0.0F;
        soil0[ci] = -1.0F;
        if (col == null) return;
        int lx0 = bx & 15, lz0 = bz & 15;

        int nWater = 0, nLeaves = 0, nFloat = 0, count = 0, nh = 0;
        float waterTop = 0.0F;
        for (int dz = 0; dz < step; dz++) {
            for (int dx = 0; dx < step; dx++) {
                int i = ((lz0 + dz) << 4) | (lx0 + dx);
                byte t = col.topType[i];
                if (t == LodColumnData.TYPE_EMPTY) continue;
                count++;
                if (t == LodColumnData.TYPE_WATER) {
                    nWater++;
                    waterTop = Math.max(waterTop, col.topY[i] + WATER_TOP);
                }
                else if (t == LodColumnData.TYPE_LEAVES) nLeaves++;
                else if (isFloating(col, i)) nFloat++;
                float g = groundTop(col, i, !border && step == 1, border);
                if (g > -1.0F) hs[nh++] = g;
            }
        }
        if (count == 0) return;

        if (border) {
            // Vizinho de outro setor: so o que oclui (chao/fundo minimo e nivel da agua).
            type[ci] = LodColumnData.TYPE_SOLID;
            wTop[ci] = waterTop;
            if (nh == 0) return;
            float min = hs[0];
            for (int k = 1; k < nh; k++) if (hs[k] < min) min = hs[k];
            has0[ci] = true;
            hi0[ci] = min;
            return;
        }

        byte major = nWater * 2 >= count ? LodColumnData.TYPE_WATER
                : ((nLeaves + nFloat) * 2 >= count ? LodColumnData.TYPE_LEAVES : LodColumnData.TYPE_SOLID);
        type[ci] = major;

        if (major == LodColumnData.TYPE_WATER) {
            wTop[ci] = waterTop;
            wCol[ci] = avgColor(col, lx0, lz0, LodColumnData.TYPE_WATER, 0);
            wA[ci] = LodMesher.pack(LodMesher.MAT_WATER, sums[3]);
            // Fundo: media dos fundos das colunas de agua (opaco, visto atraves da agua).
            int sumBed = 0, nBed = 0;
            for (int dz = 0; dz < step; dz++) for (int dx = 0; dx < step; dx++) {
                int i = ((lz0 + dz) << 4) | (lx0 + dx);
                if (col.topType[i] == LodColumnData.TYPE_WATER && col.groundY[i] >= 0) {
                    sumBed += col.groundY[i] + 1;
                    nBed++;
                }
            }
            if (nBed > 0) {
                has0[ci] = true; top0Face[ci] = true;
                hi0[ci] = Math.min(Math.round((float) sumBed / nBed), waterTop - WATER_TOP);
                top0Col[ci] = avgColor(col, lx0, lz0, LodColumnData.TYPE_WATER, 3);
                side0Col[ci] = top0Col[ci];
                a0[ci] = LodMesher.pack(LodMesher.MAT_GENERIC, sums[3]);
            }
            return;
        }

        if (nh > 0) {
            Arrays.sort(hs, 0, nh);
            has0[ci] = true;
            top0Face[ci] = true;
            hi0[ci] = hs[Math.min(nh - 1, (nh * 3) / 4)];
        }

        if (major == LodColumnData.TYPE_SOLID) {
            top0Col[ci] = avgColor(col, lx0, lz0, LodColumnData.TYPE_SOLID, 0);
            int sky = sums[3];
            side0Col[ci] = avgColor(col, lx0, lz0, LodColumnData.TYPE_SOLID, 1);
            a0[ci] = LodMesher.pack(LodMesher.MAT_GENERIC, sky);
            avgDeep(col, lx0, lz0, ci);
            return;
        }

        // Camada suspensa (copa ou solido flutuante): topo = maior, base = media das bases; chao por baixo.
        float top = -1.0F;
        int sumBottom = 0, nLayer = 0;
        for (int dz = 0; dz < step; dz++) for (int dx = 0; dx < step; dx++) {
            int i = ((lz0 + dz) << 4) | (lx0 + dx);
            if (!isLayer(col, i)) continue;
            top = Math.max(top, col.topY[i] + 1.0F);
            sumBottom += col.canopyBottomY[i];
            nLayer++;
            if (step > 1 && !hasTrunk[ci] && (col.flags[i] & LodColumnData.FLAG_TRUNK) != 0) {
                hasTrunk[ci] = true;
                trunkOff[ci] = dx | (dz << 8);
                trunkCol[ci] = col.groundColor[i];
            }
        }
        has1[ci] = true;
        hi1[ci] = top;
        lo1[ci] = Math.round((float) sumBottom / nLayer);
        if (has0[ci]) {
            boolean bush = nLeaves >= nFloat && step > 1
                    && (step > 8 || (!hasTrunk[ci] && !trunkNear(col, lx0, lz0)));
            settleGround(ci, nh, bush);
        }
        top1Col[ci] = avgColor(col, lx0, lz0, WANT_LAYER, 0);
        a1[ci] = LodMesher.pack(nLeaves >= nFloat ? LodMesher.MAT_LEAVES : LodMesher.MAT_GENERIC, sums[3]);
        side1Col[ci] = avgColor(col, lx0, lz0, WANT_LAYER, 1);

        top0Col[ci] = avgColor(col, lx0, lz0, LodColumnData.TYPE_EMPTY, 2);
        side0Col[ci] = top0Col[ci];
        a0[ci] = LodMesher.pack(LodMesher.MAT_GENERIC, sums[3]);

        bottom1Face[ci] = true;
        if (has0[ci] && lo1[ci] <= hi0[ci]) {
            // Copa apoiada no chao (arbusto/tronco): sem face de baixo da copa nem topo do chao.
            lo1[ci] = hi0[ci];
            bottom1Face[ci] = false;
            top0Face[ci] = false;
        }
        if (hi1[ci] <= lo1[ci]) {
            has1[ci] = false;
            top0Face[ci] = has0[ci];
        }
    }

    /**
     * Chao sob a camada (hs ja ordenado): so o que fica abaixo dela conta para hi0. A camada so se apoia no chao
     * se >= 25% das colunas sobem ate ela (paredes, tronco no passo 1); bush = copa sem tronco vira arbusto.
     */
    private void settleGround(int ci, int nh, boolean bush) {
        float lo = lo1[ci];
        int under = 0;
        while (under < nh && hs[under] < lo) under++;
        if (under > 0) hi0[ci] = hs[Math.min(under - 1, (under * 3) / 4)];
        if (bush) lo1[ci] = hi0[ci];
        else if ((nh - under) * 4 >= nh) hi0[ci] = lo;
    }

    /** Rocha e espessura do solo medias das colunas solidas com camadas (maioria); senao soil0 fica -1. */
    private void avgDeep(LodColumnData col, int lx0, int lz0, int ci) {
        int r = 0, g = 0, b = 0, depth = 0, c = 0, total = 0;
        for (int dz = 0; dz < step; dz++) for (int dx = 0; dx < step; dx++) {
            int i = ((lz0 + dz) << 4) | (lx0 + dx);
            if (col.topType[i] != LodColumnData.TYPE_SOLID || isFloating(col, i)) continue;
            total++;
            int v = col.deepColor[i], d = LodColumnData.soilDepth(v);
            if (d < 0) continue;
            r += (v >> 16) & 0xFF; g += (v >> 8) & 0xFF; b += v & 0xFF;
            depth += d;
            c++;
        }
        if (c == 0 || c * 2 < total) return;
        deep0Col[ci] = ((r / c) << 16) | ((g / c) << 8) | (b / c);
        soil0[ci] = (float) depth / c;
    }

    /** Tronco nesta celula ou a ate um passo de distancia (mesmo chunk): a copa vizinha nao esta solta. */
    private boolean trunkNear(LodColumnData col, int lx0, int lz0) {
        int x0 = Math.max(0, lx0 - step), x1 = Math.min(16, lx0 + 2 * step);
        int z0 = Math.max(0, lz0 - step), z1 = Math.min(16, lz0 + 2 * step);
        for (int z = z0; z < z1; z++) for (int x = x0; x < x1; x++) {
            if ((col.flags[(z << 4) | x] & LodColumnData.FLAG_TRUNK) != 0) return true;
        }
        return false;
    }

    private static boolean isFloating(LodColumnData col, int i) {
        return col.topType[i] == LodColumnData.TYPE_SOLID && (col.flags[i] & LodColumnData.FLAG_FLOAT) != 0;
    }

    private static boolean isLayer(LodColumnData col, int i) {
        return col.topType[i] == LodColumnData.TYPE_LEAVES || isFloating(col, i);
    }

    /** Topo do intervalo de chao da coluna (coordenada de mundo), ou -2 se nao ha chao. seabed: agua conta pelo fundo. */
    private static float groundTop(LodColumnData col, int i, boolean trunkAsGround, boolean seabed) {
        byte t = col.topType[i];
        if (t == LodColumnData.TYPE_SOLID && !isFloating(col, i)) return col.topY[i] + 1.0F;
        if (t == LodColumnData.TYPE_WATER) {
            if (!seabed) return col.topY[i] + WATER_TOP;
            return col.groundY[i] >= 0 ? col.groundY[i] + 1.0F : -2.0F;
        }
        if (col.groundY[i] < 0) return -2.0F;
        if (trunkAsGround && (col.flags[i] & LodColumnData.FLAG_TRUNK) != 0) {
            return col.canopyBottomY[i]; // passo 1: o tronco preenche ate a base da copa
        }
        return col.groundY[i] + 1.0F;
    }

    /**
     * Media de cor das colunas do tipo pedido. which: 0 = cor do topo, 1 = cor lateral, 2 = cor do chao
     * (todas as colunas com chao; troncos so contam no passo 1), 3 = cor/luz do fundo das colunas do tipo pedido.
     * Deixa a luz do ceu media em sums[3].
     */
    private int avgColor(LodColumnData col, int lx0, int lz0, byte want, int which) {
        int r = 0, g = 0, b = 0, sky = 0, c = 0;
        for (int dz = 0; dz < step; dz++) for (int dx = 0; dx < step; dx++) {
            int i = ((lz0 + dz) << 4) | (lx0 + dx);
            byte t = col.topType[i];
            int rgb, s;
            if (which == 2) {
                if (t == LodColumnData.TYPE_EMPTY || t == LodColumnData.TYPE_WATER || col.groundY[i] < 0) continue;
                if (step > 1 && (col.flags[i] & LodColumnData.FLAG_TRUNK) != 0) continue;
                rgb = col.groundColor[i];
                s = col.groundSky[i];
            } else if (which == 3) {
                if (t != want || col.groundY[i] < 0) continue;
                rgb = col.groundColor[i];
                s = col.groundSky[i];
            } else {
                if (want == WANT_LAYER ? !isLayer(col, i)
                        : (t != want || (want == LodColumnData.TYPE_SOLID && isFloating(col, i)))) continue;
                rgb = which == 0 ? col.topColor[i] : col.sideColor[i];
                s = col.skyLight[i];
            }
            r += (rgb >> 16) & 0xFF; g += (rgb >> 8) & 0xFF; b += rgb & 0xFF;
            sky += s & 15;
            c++;
        }
        if (c == 0) {
            sums[3] = 15;
            return which == 2 ? avgColor(col, lx0, lz0, WANT_LAYER, 1) : 0x7A7A7A;
        }
        sums[3] = sky / c;
        return ((r / c) << 16) | ((g / c) << 8) | (b / c);
    }
}
