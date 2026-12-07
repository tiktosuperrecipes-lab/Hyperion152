package com.hyperion.render.lod;

import java.util.Arrays;

public final class LodMesher {

    public static final int INTS_PER_VERTEX = 4;

    private LodMesher() {
    }

    public static int[] buildSector(int sectorX, int sectorZ, LodColumnData[] chunks4x4, int step) {
        if (chunks4x4 == null) {
            return null;
        }
        if (step < 1) step = 1;
        if (step > 16) step = 16;

        int gridSize = 64 / step;
        int[] heights = new int[gridSize * gridSize];
        int[] colors = new int[gridSize * gridSize];
        byte[] types = new byte[gridSize * gridSize];
        byte[] lights = new byte[gridSize * gridSize];
        int[] sample = new int[4];

        boolean any = false;
        for (int gz = 0; gz < gridSize; gz++) {
            int bz = gz * step;
            int czLocal = bz >> 4;
            int lz = bz & 15;
            for (int gx = 0; gx < gridSize; gx++) {
                int bx = gx * step;
                int cxLocal = bx >> 4;
                int lx = bx & 15;

                LodColumnData col = chunks4x4[(czLocal << 2) | cxLocal];
                int gIdx = gz * gridSize + gx;
                if (col == null) {
                    heights[gIdx] = -1;
                    types[gIdx] = LodColumnData.TYPE_EMPTY;
                    continue;
                }
                col.sampleDownsampled(lx, lz, step, sample);
                heights[gIdx] = sample[0];
                colors[gIdx] = sample[1];
                types[gIdx] = (byte) sample[2];
                lights[gIdx] = (byte) sample[3];
                if (sample[2] != LodColumnData.TYPE_EMPTY && sample[0] >= 0) {
                    any = true;
                }
            }
        }

        if (!any) {
            return null;
        }

        IntList out = new IntList(2048);
        for (int gz = 0; gz < gridSize; gz++) {
            float z0 = gz * step;
            float z1 = z0 + step;
            for (int gx = 0; gx < gridSize; gx++) {
                int gIdx = gz * gridSize + gx;
                if (types[gIdx] == LodColumnData.TYPE_EMPTY || heights[gIdx] < 0) {
                    continue;
                }
                float x0 = gx * step;
                float x1 = x0 + step;
                float topY = heights[gIdx] + (types[gIdx] == LodColumnData.TYPE_WATER ? 0.85F : 1.0F);
                int alpha = 255;

                float lightScale = 0.72F + 0.28F * ((lights[gIdx] & 15) / 15.0F);
                int baseRgb = colors[gIdx];

                emitQuad(out,
                        x0, topY, z0,
                        x0, topY, z1,
                        x1, topY, z1,
                        x1, topY, z0,
                        shadeRgb(baseRgb, lightScale), alpha);

                emitSkirtIfNeeded(out, gx, gz, gridSize, heights, types, x0, x1, z0, z1, topY, baseRgb, lightScale, alpha);
            }
        }

        return out.size > 0 ? out.toArray() : null;
    }

    private static void emitSkirtIfNeeded(IntList out, int gx, int gz, int gridSize,
            int[] heights, byte[] types,
            float x0, float x1, float z0, float z1, float topY,
            int baseRgb, float lightScale, int alpha) {

        int gIdx = gz * gridSize + gx;
        int h = heights[gIdx];

        // -Z (CCW olhando de -Z)
        int nH = (gz > 0 && types[(gz - 1) * gridSize + gx] != LodColumnData.TYPE_EMPTY)
                ? heights[(gz - 1) * gridSize + gx] : Math.max(0, h - 12);
        if (nH < h) {
            float bot = nH + 0.8F;
            emitQuad(out, x1, bot, z0, x0, bot, z0, x0, topY, z0, x1, topY, z0,
                    shadeRgb(baseRgb, lightScale * 0.86F), alpha);
        }

        // +Z (CCW olhando de +Z)
        nH = (gz + 1 < gridSize && types[(gz + 1) * gridSize + gx] != LodColumnData.TYPE_EMPTY)
                ? heights[(gz + 1) * gridSize + gx] : Math.max(0, h - 12);
        if (nH < h) {
            float bot = nH + 0.8F;
            emitQuad(out, x0, bot, z1, x1, bot, z1, x1, topY, z1, x0, topY, z1,
                    shadeRgb(baseRgb, lightScale * 0.86F), alpha);
        }

        // -X (CCW olhando de -X)
        nH = (gx > 0 && types[gz * gridSize + (gx - 1)] != LodColumnData.TYPE_EMPTY)
                ? heights[gz * gridSize + (gx - 1)] : Math.max(0, h - 12);
        if (nH < h) {
            float bot = nH + 0.8F;
            emitQuad(out, x0, bot, z0, x0, bot, z1, x0, topY, z1, x0, topY, z0,
                    shadeRgb(baseRgb, lightScale * 0.74F), alpha);
        }

        // +X (CCW olhando de +X)
        nH = (gx + 1 < gridSize && types[gz * gridSize + (gx + 1)] != LodColumnData.TYPE_EMPTY)
                ? heights[gz * gridSize + (gx + 1)] : Math.max(0, h - 12);
        if (nH < h) {
            float bot = nH + 0.8F;
            emitQuad(out, x1, bot, z1, x1, bot, z0, x1, topY, z0, x1, topY, z1,
                    shadeRgb(baseRgb, lightScale * 0.74F), alpha);
        }
    }

    private static void emitQuad(IntList out,
            float x0, float y0, float z0,
            float x1, float y1, float z1,
            float x2, float y2, float z2,
            float x3, float y3, float z3,
            int rgb, int alpha) {
        int col = ((rgb >> 16) & 0xFF)
                | (((rgb >> 8) & 0xFF) << 8)
                | ((rgb & 0xFF) << 16)
                | ((alpha & 0xFF) << 24);
        int base = out.alloc(6 * INTS_PER_VERTEX);
        int[] d = out.data;
        putV(d, base,      x0, y0, z0, col);
        putV(d, base + 4,  x1, y1, z1, col);
        putV(d, base + 8,  x2, y2, z2, col);
        putV(d, base + 12, x0, y0, z0, col);
        putV(d, base + 16, x2, y2, z2, col);
        putV(d, base + 20, x3, y3, z3, col);
    }

    private static void putV(int[] d, int idx, float x, float y, float z, int abgr) {
        d[idx]     = Float.floatToRawIntBits(x);
        d[idx + 1] = Float.floatToRawIntBits(y);
        d[idx + 2] = Float.floatToRawIntBits(z);
        d[idx + 3] = abgr;
    }

    private static int shadeRgb(int rgb, float f) {
        int r = clampByte(((rgb >> 16) & 0xFF) * f);
        int g = clampByte(((rgb >> 8) & 0xFF) * f);
        int b = clampByte((rgb & 0xFF) * f);
        return (r << 16) | (g << 8) | b;
    }

    private static int clampByte(float v) {
        int i = (int) (v + 0.5F);
        if (i < 0) return 0;
        if (i > 255) return 255;
        return i;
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

        int[] toArray() {
            return Arrays.copyOf(data, size);
        }
    }
}