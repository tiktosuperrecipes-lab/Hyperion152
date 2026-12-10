package com.hyperion.render.gl;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import com.hyperion.core.CpuTimers;
import com.hyperion.core.HyperionConfig;
import net.minecraft.world.World;

/**
 * Cor da luz de bloco no estilo do floodfill do Photon, em cascata: volume fino (1 bloco por celula) ate 32 blocos
 * da camera e, alem disso, volume grosso (2 blocos por celula) ate o alcance configurado. A intensidade continua
 * vindo do lightmap vanilla; os volumes so tingem.
 */
public final class BlockLightVolume {

    static final int FAR_UNIT = 13;
    private static final int FINE_MAX_RANGE = 32;
    private static final long SNAPSHOT_BUDGET_NS = 1000000L; // por volume, por frame

    private static final LightVolume FINE = new LightVolume(0);
    private static final LightVolume FAR = new LightVolume(1);
    private static ExecutorService workerPool;
    private static long maxSnapshotNs = 0L;
    private static float fineX, fineY, fineZ, farX, farY, farZ;

    private BlockLightVolume() {
    }

    public static void reset() {
        FINE.reset();
        FAR.reset();
    }

    public static boolean isValid() { return FINE.isValid(); }

    /** Liga o volume fino em unit e o grosso em FAR_UNIT. */
    public static void bind(int unit) {
        FINE.bind(unit);
        FAR.bind(FAR_UNIT);
    }

    /** Thread principal (contexto GL): leitura fatiada dos blocos e envio dos resultados prontos. */
    public static void update(World world, double camX, double camY, double camZ) {
        long t0 = System.nanoTime();
        int range = Math.max(8, Math.min(64, HyperionConfig.coloredLightRange));
        int fineRange = Math.min(range, FINE_MAX_RANGE);
        FINE.update(world, camX, camY, camZ, 2 * fineRange, SNAPSHOT_BUDGET_NS, worker());
        // Grosso: cobre 2 * range blocos com celulas de 2 blocos.
        FAR.update(world, camX, camY, camZ, range > FINE_MAX_RANGE ? range : 0, SNAPSHOT_BUDGET_NS, worker());
        long dt = System.nanoTime() - t0;
        maxSnapshotNs = Math.max(maxSnapshotNs, dt);
        CpuTimers.add(CpuTimers.LIGHT, dt);
    }

    /** Guarda a origem dos volumes relativa a camera deste frame. */
    public static void captureOrigin(double camX, double camY, double camZ) {
        fineX = FINE.originRelX(camX); fineY = FINE.originRelY(camY); fineZ = FINE.originRelZ(camZ);
        farX = FAR.originRelX(camX); farY = FAR.originRelY(camY); farZ = FAR.originRelZ(camZ);
    }

    public static void applyUniforms(ShaderProgram sh, int unit) {
        boolean on = HyperionConfig.enableColoredLight;
        sh.setUniform1i("u_LightVolume", unit);
        sh.setUniform1i("u_LightVolumeValid", on && FINE.isValid() ? 1 : 0);
        sh.setUniform3f("u_LightVolumeOrigin", fineX, fineY, fineZ);
        sh.setUniform1f("u_LightVolumeSize", FINE.sizeBlocks());
        sh.setUniform1i("u_LightVolumeFar", FAR_UNIT);
        sh.setUniform1i("u_LightVolumeFarValid", on && FAR.isValid() ? 1 : 0);
        sh.setUniform3f("u_LightVolumeFarOrigin", farX, farY, farZ);
        sh.setUniform1f("u_LightVolumeFarSize", FAR.sizeBlocks());
    }

    /** Um unico worker daemon reaproveitado pelos dois volumes. */
    private static ExecutorService worker() {
        if (workerPool == null) {
            workerPool = Executors.newSingleThreadExecutor(new ThreadFactory() {
                public Thread newThread(Runnable r) {
                    Thread t = new Thread(r, "Hyperion-BlockLight");
                    t.setDaemon(true);
                    t.setPriority(Thread.MIN_PRIORITY);
                    return t;
                }
            });
        }
        return workerPool;
    }

    /** ms do maior update (thread principal) desde a ultima leitura, para o PerfMax. */
    public static double consumeSnapshotMs() {
        double ms = maxSnapshotNs / 1000000.0D;
        maxSnapshotNs = 0L;
        return ms;
    }
}
