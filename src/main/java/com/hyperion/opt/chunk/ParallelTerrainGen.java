package com.hyperion.opt.chunk;

public final class ParallelTerrainGen {

    private static final ThreadLocal<double[]> SCRATCH_NOISE_3D = new ThreadLocal<double[]>();
    private static final ThreadLocal<double[]> SCRATCH_NOISE_2D = new ThreadLocal<double[]>();

    private ParallelTerrainGen() {
    }

    /**
     * Fornece buffer reutilizavel por thread para calculos de ruido 3D/2D
     * sem concorrencia nem realocacoes constantes durante o worldgen ou pre-amostragem LOD.
     */
    public static double[] getNoiseBuffer3D(int minSize) {
        double[] buf = SCRATCH_NOISE_3D.get();
        if (buf == null || buf.length < minSize) {
            buf = new double[minSize];
            SCRATCH_NOISE_3D.set(buf);
        }
        return buf;
    }

    public static double[] getNoiseBuffer2D(int minSize) {
        double[] buf = SCRATCH_NOISE_2D.get();
        if (buf == null || buf.length < minSize) {
            buf = new double[minSize];
            SCRATCH_NOISE_2D.set(buf);
        }
        return buf;
    }

    public static void clearThreadLocals() {
        SCRATCH_NOISE_3D.remove();
        SCRATCH_NOISE_2D.remove();
    }
}