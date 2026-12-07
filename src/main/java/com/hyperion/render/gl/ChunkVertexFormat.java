package com.hyperion.render.gl;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;

public final class ChunkVertexFormat {

    public static final int INTS_PER_VERTEX = 6;
    public static final int STRIDE_BYTES = INTS_PER_VERTEX * 4;

    private ChunkVertexFormat() {
    }

    public static void setupVertexAttributes() {
        GL20.glEnableVertexAttribArray(0);
        GL20.glVertexAttribPointer(0, 3, GL11.GL_FLOAT, false, STRIDE_BYTES, 0L);

        GL20.glEnableVertexAttribArray(1);
        GL20.glVertexAttribPointer(1, 2, GL11.GL_UNSIGNED_SHORT, true, STRIDE_BYTES, 12L);

        GL20.glEnableVertexAttribArray(2);
        GL20.glVertexAttribPointer(2, 4, GL11.GL_UNSIGNED_BYTE, true, STRIDE_BYTES, 16L);

        GL20.glEnableVertexAttribArray(3);
        GL20.glVertexAttribPointer(3, 4, GL11.GL_UNSIGNED_BYTE, true, STRIDE_BYTES, 20L);
    }

    public static void writeVertex(int[] out, int idx,
            float x, float y, float z,
            float u, float v,
            int r, int g, int b, int a,
            int bCoord, int sCoord) {
        writeVertex(out, idx, x, y, z, u, v, r, g, b, a, bCoord, sCoord, 0);
    }

    public static void writeVertex(int[] out, int idx,
            float x, float y, float z,
            float u, float v,
            int r, int g, int b, int a,
            int bCoord, int sCoord, int matFlag) {
        int uShort = clampUShort(u * 65535.0F);
        int vShort = clampUShort(v * 65535.0F);

        out[idx]     = Float.floatToRawIntBits(x);
        out[idx + 1] = Float.floatToRawIntBits(y);
        out[idx + 2] = Float.floatToRawIntBits(z);
        out[idx + 3] = (uShort & 0xFFFF) | ((vShort & 0xFFFF) << 16);
        out[idx + 4] = (r & 0xFF) | ((g & 0xFF) << 8) | ((b & 0xFF) << 16) | ((a & 0xFF) << 24);
        out[idx + 5] = (bCoord & 0xFF) | ((sCoord & 0xFF) << 8) | ((matFlag & 0xFF) << 16);
    }

    public static int lightToCoord(float light0to15) {
        int c = Math.round(((light0to15 + 0.5F) / 16.0F) * 255.0F);
        if (c < 8) return 8;
        if (c > 247) return 247;
        return c;
    }

    private static int clampUShort(float val) {
        int iv = (int) (val + 0.5F);
        if (iv < 0) return 0;
        if (iv > 65535) return 65535;
        return iv;
    }
}