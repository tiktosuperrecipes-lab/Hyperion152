package com.hyperion.opt.cpu;

public final class FastMath {

    private static final int SIN_BITS = 12;
    private static final int SIN_SIZE = 1 << SIN_BITS; // 4096 floats = 16 KB (cabe na cache L1)
    private static final int SIN_MASK = SIN_SIZE - 1;
    private static final int COS_OFFSET = SIN_SIZE >> 2;
    private static final float RAD_TO_INDEX = (float) (SIN_SIZE / (Math.PI * 2.0D));

    private static final float[] SIN_TABLE = new float[SIN_SIZE];

    static {
        for (int i = 0; i < SIN_SIZE; i++) {
            SIN_TABLE[i] = (float) Math.sin((i + 0.5D) / SIN_SIZE * (Math.PI * 2.0D));
        }
        SIN_TABLE[0] = 0.0F;
        SIN_TABLE[COS_OFFSET] = 1.0F;
        SIN_TABLE[SIN_SIZE >> 1] = 0.0F;
        SIN_TABLE[(SIN_SIZE * 3) >> 2] = -1.0F;
    }

    private FastMath() {
    }

    public static float sin(float rad) {
        return SIN_TABLE[(int) (rad * RAD_TO_INDEX) & SIN_MASK];
    }

    public static float cos(float rad) {
        return SIN_TABLE[((int) (rad * RAD_TO_INDEX) + COS_OFFSET) & SIN_MASK];
    }

    public static int floorDouble(double v) {
        int i = (int) v;
        return v < (double) i ? i - 1 : i;
    }

    public static int floorFloat(float v) {
        int i = (int) v;
        return v < (float) i ? i - 1 : i;
    }
}