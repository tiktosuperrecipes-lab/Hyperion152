package com.hyperion.render.lod;

import java.util.Arrays;

/**
 * Malha de um setor LOD. Cada celula ({@link LodCells}) tem um intervalo de chao e, em florestas, uma copa
 * flutuante; as laterais sao o que sobra de cada intervalo depois de subtrair os intervalos do vizinho.
 */
public final class LodMesher {

    public static final int INTS_PER_VERTEX = 4;

    /** Classes de material no nibble alto do alpha (decodificadas em lod_sh.frag / lod.frag). */
    static final int MAT_GENERIC = 0, MAT_LEAVES = 1, MAT_WATER = 2;

    /** O topo do chao vizinho entra um pouco na lateral para nao abrir fresta (agua fica a 0.85). */
    private static final float SKIRT_OVERLAP = 0.2F;
    /** Lateral sem vizinho conhecido desce no maximo isso. */
    private static final float OPEN_SKIRT = 12.0F;
    private static final float NO_FLOOR = -1.0e9F;
    /** AO de contato (base de parede encostada no chao vizinho): faixa de 1 bloco, so nos passos proximos. */
    private static final float AO_HEIGHT = 1.0F, AO_DARK = 0.55F, CANOPY_SHADE = 0.7F;
    private static final int AO_MAX_STEP = 2;
    /** Lateral em camadas: franja do topo no 1o bloco (mistura topo/solo), solo, e rocha escurecendo para baixo. */
    private static final float FRINGE_MIX = 0.6F, ROCK_SHADE_PER_BLOCK = 0.012F, ROCK_SHADE_MIN = 0.78F;

    private static final int[] DIR_X = { 0, 0, -1, 1 };
    private static final int[] DIR_Z = { -1, 1, 0, 0 };

    private LodMesher() {
    }

    /** Alpha do vertice = (material << 4) | luz do ceu (empacotado so depois do downsample). */
    static int pack(int mat, int sky) {
        if (sky < 0) sky = 0;
        if (sky > 15) sky = 15;
        return (mat << 4) | sky;
    }

    /** Vertices do setor: opacos em [0, waterStart) e superficies de agua em [waterStart, fim). */
    static final class Mesh {
        final int[] verts;
        final int waterStart;

        Mesh(int[] verts, int waterStart) {
            this.verts = verts;
            this.waterStart = waterStart;
        }
    }

    // Memoria de trabalho reaproveitada entre setores (menos GC): so a thread Hyperion-LodMesher usa.
    private static final LodCells[] CELLS = new LodCells[17];
    private static final IntList OUT = new IntList(65536), WATER = new IntList(16384);

    /** chunks6x6: o setor 4x4 em [1..4] e o anel de chunks vizinhos (podem ser null). */
    static Mesh buildSector(int sectorX, int sectorZ, LodColumnData[] chunks6x6, int step) {
        if (chunks6x6 == null) return null;
        if (step < 1) step = 1;
        if (step > 16) step = 16;

        LodCells cells = CELLS[step];
        if (cells == null) CELLS[step] = cells = new LodCells(step);
        int n = cells.n;
        boolean any = false;
        for (int gz = -1; gz <= n; gz++) {
            for (int gx = -1; gx <= n; gx++) {
                boolean bx = gx < 0 || gx >= n, bz = gz < 0 || gz >= n;
                if (bx && bz) continue; // cantos nao sao vizinhos de ninguem
                cells.sample(chunks6x6, gx, gz, bx || bz);
                if (!bx && !bz && cells.type[cells.index(gx, gz)] != LodColumnData.TYPE_EMPTY) any = true;
            }
        }
        if (!any) return null;

        IntList out = OUT, water = WATER;
        out.size = 0;
        water.size = 0;
        float[] pieces = new float[6];
        boolean ao = step <= AO_MAX_STEP;
        boolean[] contact = new boolean[1];
        for (int gz = 0; gz < n; gz++) {
            float z0 = gz * step, z1 = z0 + step;
            for (int gx = 0; gx < n; gx++) {
                int ci = cells.index(gx, gz);
                if (cells.type[ci] == LodColumnData.TYPE_EMPTY) continue;
                float x0 = gx * step, x1 = x0 + step;

                if (cells.has0[ci] && cells.top0Face[ci]) {
                    // Chao sob copa/camada: sombra que o shadow map nao da ao LOD.
                    int gc = cells.has1[ci] && cells.bottom1Face[ci] ? shade(cells.top0Col[ci], CANOPY_SHADE)
                            : cells.top0Col[ci];
                    emitTop(out, x0, x1, z0, z1, cells.hi0[ci], gc, cells.a0[ci]);
                }
                float wTop = cells.wTop[ci];
                if (wTop > 0.0F) emitTop(water, x0, x1, z0, z1, wTop, cells.wCol[ci], cells.wA[ci]);
                if (cells.has1[ci]) {
                    emitTop(out, x0, x1, z0, z1, cells.hi1[ci], cells.top1Col[ci], cells.a1[ci]);
                    if (cells.bottom1Face[ci]) {
                        emitBottom(out, x0, x1, z0, z1, cells.lo1[ci], cells.side1Col[ci], cells.a1[ci]);
                    }
                    if (cells.hasTrunk[ci] && cells.bottom1Face[ci] && cells.has0[ci] && step <= 8) {
                        // Tronco de 1 bloco na posicao real (a celula reduzida perderia a coluna do tronco).
                        float tx = x0 + (cells.trunkOff[ci] & 0xFF), tz = z0 + (cells.trunkOff[ci] >> 8);
                        for (int d = 0; d < 4; d++) {
                            emitSide(out, d, tx, tx + 1.0F, tz, tz + 1.0F, cells.hi0[ci], cells.lo1[ci],
                                    cells.trunkCol[ci], cells.a0[ci]);
                        }
                    }
                }

                for (int d = 0; d < 4; d++) {
                    int ni = cells.index(gx + DIR_X[d], gz + DIR_Z[d]);
                    if (wTop > 0.0F) {
                        // Lateral do volume de agua (cascata/borda): opaca, so onde o vizinho nao cobre.
                        int c = subtract(cells.has0[ci] ? cells.hi0[ci] : NO_FLOOR, wTop, cells, ni, pieces, true, contact);
                        for (int k = 0; k < c; k += 2) {
                            emitSide(out, d, x0, x1, z0, z1, pieces[k], pieces[k + 1], cells.wCol[ci], cells.wA[ci]);
                        }
                    }
                    if (cells.has0[ci]) {
                        int c = subtract(NO_FLOOR, cells.hi0[ci], cells, ni, pieces, false, contact);
                        for (int k = 0; k < c; k += 2) {
                            boolean pieceAo = ao && k == 0 && contact[0];
                            if (cells.soil0[ci] >= 0.0F) {
                                emitLayered(out, d, x0, x1, z0, z1, pieces[k], pieces[k + 1], cells.hi0[ci],
                                        cells.soil0[ci], cells.top0Col[ci], cells.side0Col[ci], cells.deep0Col[ci],
                                        cells.a0[ci], pieceAo);
                            } else {
                                emitSideAo(out, d, x0, x1, z0, z1, pieces[k], pieces[k + 1],
                                        cells.side0Col[ci], cells.a0[ci], pieceAo);
                            }
                        }
                    }
                    if (cells.has1[ci]) {
                        int c = subtract(cells.lo1[ci], cells.hi1[ci], cells, ni, pieces, false, contact);
                        for (int k = 0; k < c; k += 2) {
                            emitSideAo(out, d, x0, x1, z0, z1, pieces[k], pieces[k + 1],
                                    cells.side1Col[ci], cells.a1[ci], ao && k == 0 && contact[0]);
                        }
                    }
                }
            }
        }
        if (out.size + water.size == 0) return null;
        int[] verts = Arrays.copyOf(out.data, out.size + water.size);
        System.arraycopy(water.data, 0, verts, out.size, water.size);
        return new Mesh(verts, out.size / INTS_PER_VERTEX);
    }

    /**
     * [a,b] menos os intervalos do vizinho ni; grava pares (baixo, cima) em pieces e devolve o total de floats.
     * withWater: a agua do vizinho tambem cobre (so para laterais de agua; terreno ao lado da agua desce ate o fundo).
     */
    private static int subtract(float a, float b, LodCells cells, int ni, float[] pieces, boolean withWater,
            boolean[] contact) {
        float cur = a;
        int c = 0;
        boolean known = cells.type[ni] != LodColumnData.TYPE_EMPTY;
        if (known) {
            float nTop = cells.has0[ni] ? cells.hi0[ni] : NO_FLOOR;
            if (withWater && cells.wTop[ni] > nTop) nTop = cells.wTop[ni];
            if (nTop > NO_FLOOR) cur = Math.max(cur, nTop >= b ? nTop : nTop - SKIRT_OVERLAP);
        }
        contact[0] = cur > a; // a primeira peca comeca no chao do vizinho
        if (cur < b && known && cells.has1[ni]) {
            float lo = cells.lo1[ni], hi = cells.hi1[ni];
            if (hi > cur && lo < b) {
                if (lo > cur) {
                    pieces[c++] = cur;
                    pieces[c++] = Math.min(lo, b);
                }
                cur = Math.max(cur, hi);
            }
        }
        if (cur < b) {
            pieces[c++] = cur;
            pieces[c++] = b;
        }
        for (int k = 0; k < c; k += 2) {
            if (pieces[k] <= NO_FLOOR) pieces[k] = Math.max(0.0F, pieces[k + 1] - OPEN_SKIRT);
        }
        return c;
    }

    private static int shade(int rgb, float f) {
        return ((int) (((rgb >> 16) & 0xFF) * f) << 16) | ((int) (((rgb >> 8) & 0xFF) * f) << 8)
                | (int) ((rgb & 0xFF) * f);
    }

    /**
     * Lateral [bot,top] do chao com topo em hi: franja [hi-1,hi] (so com solo), solo ate hi-soil e rocha abaixo.
     * O AO de contato vai so no trecho mais baixo.
     */
    private static void emitLayered(IntList out, int d, float x0, float x1, float z0, float z1, float bot, float top,
            float hi, float soil, int topRgb, int sideRgb, int rockRgb, int alpha, boolean ao) {
        float rockTop = hi - soil, fringeBot = hi - Math.min(1.0F, soil);
        if (bot < rockTop) {
            float t = Math.min(top, rockTop);
            emitWall(out, d, x0, x1, z0, z1, bot, t, rockShade(rockRgb, rockTop - bot), rockShade(rockRgb, rockTop - t),
                    alpha, ao);
        }
        float sb = Math.max(bot, rockTop), st = Math.min(top, fringeBot);
        if (st > sb) emitWall(out, d, x0, x1, z0, z1, sb, st, sideRgb, sideRgb, alpha, ao && sb == bot);
        float fb = Math.max(bot, fringeBot), ft = Math.min(top, hi);
        if (ft > fb && hi > fringeBot) {
            int mix = lerp(sideRgb, topRgb, FRINGE_MIX);
            float span = hi - fringeBot;
            emitWall(out, d, x0, x1, z0, z1, fb, ft, lerp(sideRgb, mix, (fb - fringeBot) / span),
                    lerp(sideRgb, mix, (ft - fringeBot) / span), alpha, ao && fb == bot);
        }
    }

    private static int rockShade(int rgb, float below) {
        return shade(rgb, Math.max(ROCK_SHADE_MIN, 1.0F - below * ROCK_SHADE_PER_BLOCK));
    }

    private static int lerp(int a, int b, float t) {
        int r = (int) (((a >> 16) & 0xFF) + (((b >> 16) & 0xFF) - ((a >> 16) & 0xFF)) * t);
        int g = (int) (((a >> 8) & 0xFF) + (((b >> 8) & 0xFF) - ((a >> 8) & 0xFF)) * t);
        int bl = (int) ((a & 0xFF) + ((b & 0xFF) - (a & 0xFF)) * t);
        return (r << 16) | (g << 8) | bl;
    }

    /** Lateral com cores botRgb/topRgb nas pontas e, com ao, faixa escura no primeiro bloco. */
    private static void emitWall(IntList out, int d, float x0, float x1, float z0, float z1,
            float bot, float top, int botRgb, int topRgb, int alpha, boolean ao) {
        if (top - bot < 0.01F) return;
        if (!ao) {
            emitSide(out, d, x0, x1, z0, z1, bot, top, botRgb, topRgb, alpha);
            return;
        }
        float mid = Math.min(top, bot + AO_HEIGHT);
        int midRgb = lerp(botRgb, topRgb, (mid - bot) / (top - bot));
        float t = (mid - bot) / AO_HEIGHT;
        emitSide(out, d, x0, x1, z0, z1, bot, mid, shade(botRgb, AO_DARK), shade(midRgb, AO_DARK + (1.0F - AO_DARK) * t), alpha);
        if (top > mid) emitSide(out, d, x0, x1, z0, z1, mid, top, midRgb, topRgb, alpha);
    }

    /** Lateral com faixa de AO (gradiente escuro -> normal) no primeiro bloco acima do contato. */
    private static void emitSideAo(IntList out, int d, float x0, float x1, float z0, float z1,
            float bot, float top, int rgb, int alpha, boolean ao) {
        if (!ao || top - bot < 0.01F) {
            emitSide(out, d, x0, x1, z0, z1, bot, top, rgb, alpha);
            return;
        }
        float mid = Math.min(top, bot + AO_HEIGHT);
        float t = (mid - bot) / AO_HEIGHT;
        int midRgb = shade(rgb, AO_DARK + (1.0F - AO_DARK) * t);
        emitSide(out, d, x0, x1, z0, z1, bot, mid, shade(rgb, AO_DARK), midRgb, alpha);
        if (top > mid) emitSide(out, d, x0, x1, z0, z1, mid, top, rgb, alpha);
    }

    private static void emitTop(IntList out, float x0, float x1, float z0, float z1, float y, int rgb, int alpha) {
        emitQuad(out, x0, y, z0, x0, y, z1, x1, y, z1, x1, y, z0, rgb, alpha);
    }

    private static void emitBottom(IntList out, float x0, float x1, float z0, float z1, float y, int rgb, int alpha) {
        emitQuad(out, x0, y, z0, x1, y, z0, x1, y, z1, x0, y, z1, rgb, alpha);
    }

    /** d: 0 = -Z, 1 = +Z, 2 = -X, 3 = +X (CCW visto de fora). */
    private static void emitSide(IntList out, int d, float x0, float x1, float z0, float z1,
            float bot, float top, int rgb, int alpha) {
        emitSide(out, d, x0, x1, z0, z1, bot, top, rgb, rgb, alpha);
    }

    /** botRgb nos 2 vertices de baixo, rgb nos de cima. */
    private static void emitSide(IntList out, int d, float x0, float x1, float z0, float z1,
            float bot, float top, int botRgb, int rgb, int alpha) {
        if (top - bot < 0.01F) return;
        switch (d) {
            case 0: emitQuad(out, x1, bot, z0, x0, bot, z0, x0, top, z0, x1, top, z0, botRgb, rgb, alpha); break;
            case 1: emitQuad(out, x0, bot, z1, x1, bot, z1, x1, top, z1, x0, top, z1, botRgb, rgb, alpha); break;
            case 2: emitQuad(out, x0, bot, z0, x0, bot, z1, x0, top, z1, x0, top, z0, botRgb, rgb, alpha); break;
            default: emitQuad(out, x1, bot, z1, x1, bot, z0, x1, top, z0, x1, top, z1, botRgb, rgb, alpha); break;
        }
    }

    private static void emitQuad(IntList out,
            float x0, float y0, float z0,
            float x1, float y1, float z1,
            float x2, float y2, float z2,
            float x3, float y3, float z3,
            int rgb, int alpha) {
        emitQuad(out, x0, y0, z0, x1, y1, z1, x2, y2, z2, x3, y3, z3, rgb, rgb, alpha);
    }

    /** rgb01 nos vertices 0 e 1, rgb23 nos vertices 2 e 3. */
    private static void emitQuad(IntList out,
            float x0, float y0, float z0,
            float x1, float y1, float z1,
            float x2, float y2, float z2,
            float x3, float y3, float z3,
            int rgb01, int rgb23, int alpha) {
        int a = (alpha & 0xFF) << 24;
        int c01 = abgr(rgb01) | a, c23 = abgr(rgb23) | a;
        int base = out.alloc(6 * INTS_PER_VERTEX);
        int[] d = out.data;
        putV(d, base,      x0, y0, z0, c01);
        putV(d, base + 4,  x1, y1, z1, c01);
        putV(d, base + 8,  x2, y2, z2, c23);
        putV(d, base + 12, x0, y0, z0, c01);
        putV(d, base + 16, x2, y2, z2, c23);
        putV(d, base + 20, x3, y3, z3, c23);
    }

    private static int abgr(int rgb) {
        return ((rgb >> 16) & 0xFF) | (((rgb >> 8) & 0xFF) << 8) | ((rgb & 0xFF) << 16);
    }

    private static void putV(int[] d, int idx, float x, float y, float z, int abgr) {
        d[idx]     = Float.floatToRawIntBits(x);
        d[idx + 1] = Float.floatToRawIntBits(y);
        d[idx + 2] = Float.floatToRawIntBits(z);
        d[idx + 3] = abgr;
    }

    private static final class IntList {
        int[] data;
        int size = 0;

        IntList(int cap) {
            this.data = new int[cap];
        }

        int alloc(int count) {
            int start = size;
            int need = start + count;
            if (need > data.length) {
                data = Arrays.copyOf(data, Math.max(data.length << 1, need));
            }
            size = need;
            return start;
        }

    }
}
