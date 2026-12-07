package com.hyperion.render.lod;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;

public class LodColumnData {

    public static final byte TYPE_EMPTY = 0;
    public static final byte TYPE_SOLID = 1;
    public static final byte TYPE_WATER = 2;

    public final int chunkX;
    public final int chunkZ;

    public final short[] topY = new short[256];
    public final int[] topColor = new int[256];
    public final byte[] topType = new byte[256];
    public final byte[] skyLight = new byte[256];

    public LodColumnData(int chunkX, int chunkZ) {
        this.chunkX = chunkX;
        this.chunkZ = chunkZ;
        for (int i = 0; i < 256; i++) {
            topY[i] = -1;
        }
    }

    public int getIndex(int lx, int lz) {
        return (lz << 4) | (lx & 15);
    }

    public void sampleDownsampled(int lx, int lz, int step, int[] out) {
        if (step <= 1) {
            int idx = getIndex(lx, lz);
            out[0] = topY[idx];
            out[1] = topColor[idx];
            out[2] = topType[idx];
            out[3] = skyLight[idx];
            return;
        }

        int maxH = -1;
        int sumR = 0, sumG = 0, sumB = 0, count = 0;
        int sumLight = 0;
        int waterCount = 0;

        for (int dz = 0; dz < step; dz++) {
            int pz = lz + dz;
            if (pz >= 16) break;
            for (int dx = 0; dx < step; dx++) {
                int px = lx + dx;
                if (px >= 16) break;
                int idx = (pz << 4) | px;
                byte t = topType[idx];
                if (t == TYPE_EMPTY) continue;

                int y = topY[idx];
                if (y > maxH) maxH = y;
                int col = topColor[idx];
                sumR += (col >> 16) & 0xFF;
                sumG += (col >> 8) & 0xFF;
                sumB += col & 0xFF;
                sumLight += skyLight[idx] & 15;
                if (t == TYPE_WATER) waterCount++;
                count++;
            }
        }

        if (count == 0) {
            out[0] = -1;
            out[1] = 0;
            out[2] = TYPE_EMPTY;
            out[3] = 15;
            return;
        }

        int avgCol = ((sumR / count) << 16) | ((sumG / count) << 8) | (sumB / count);
        out[0] = maxH;
        out[1] = avgCol;
        out[2] = (waterCount * 2 >= count) ? TYPE_WATER : TYPE_SOLID;
        out[3] = sumLight / count;
    }

    public void writeTo(DataOutputStream out) throws IOException {
        for (int i = 0; i < 256; i++) {
            out.writeShort(topY[i]);
            out.writeInt(topColor[i]);
            out.writeByte(topType[i]);
            out.writeByte(skyLight[i]);
        }
    }

    public static LodColumnData readFrom(int cx, int cz, DataInputStream in) throws IOException {
        LodColumnData data = new LodColumnData(cx, cz);
        for (int i = 0; i < 256; i++) {
            data.topY[i] = in.readShort();
            data.topColor[i] = in.readInt();
            data.topType[i] = in.readByte();
            data.skyLight[i] = in.readByte();
        }
        return data;
    }
}