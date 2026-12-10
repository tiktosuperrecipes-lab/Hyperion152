package com.hyperion.render.gl;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import com.hyperion.core.CpuTimers;
import net.minecraft.block.Block;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.NibbleArray;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;

/**
 * Cor da luz de bloco no estilo do floodfill do Photon: volume 64^3 ao redor da camera com a cor (sRGB,
 * componente maxima 1, pre-multiplicada pela confianca) e a confianca da mistura das fontes proximas. A intensidade continua vindo do
 * lightmap vanilla; o volume so tinge. Snapshot no thread principal, propagacao num thread de trabalho.
 */
public final class BlockLightVolume {

    static final int SIZE = 64;
    private static final int N = SIZE * SIZE * SIZE;
    private static final int PAD = 8;                       // fontes ate 8 blocos fora do volume tambem tingem
    private static final int G = SIZE + 2 * PAD, NG = G * G * G;
    private static final int MAX_EMITTERS = 4096;
    private static final long REBUILD_NS = 1000000000L;

    private static int texId = 0;
    private static boolean valid = false;
    private static int originX, originY, originZ;          // volume enviado a GPU
    private static long lastSubmitNs = 0L;
    private static long maxSnapshotNs = 0L;
    private static ExecutorService workerPool;
    private static int lastCenterX = Integer.MIN_VALUE, lastCenterY, lastCenterZ;

    // Trabalho em andamento (snapshot -> resultado).
    private static volatile boolean busy = false;
    private static volatile ByteBuffer ready = null;
    private static int jobX, jobY, jobZ, readyX, readyY, readyZ;
    private static final byte[] OPACITY = new byte[NG];
    private static final int[] EMIT_IDX = new int[MAX_EMITTERS];
    private static final int[] EMIT_ID = new int[MAX_EMITTERS];
    private static int emitCount = 0;

    private BlockLightVolume() {
    }

    public static void reset() {
        if (texId != 0) { GL11.glDeleteTextures(texId); texId = 0; }
        valid = false;
        lastCenterX = Integer.MIN_VALUE;
    }

    public static boolean isValid() { return valid; }

    /** Canto minimo do volume relativo a camera (blocos). */
    public static float originRelX(double camX) { return (float) (originX - camX); }
    public static float originRelY(double camY) { return (float) (originY - camY); }
    public static float originRelZ(double camZ) { return (float) (originZ - camZ); }

    public static void bind(int unit) {
        GL13.glActiveTexture(GL13.GL_TEXTURE0 + unit);
        GL11.glBindTexture(GL12.GL_TEXTURE_3D, texId);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
    }

    /** Thread principal (contexto GL): envia o resultado pronto e agenda nova propagacao quando preciso. */
    public static void update(World world, double camX, double camY, double camZ) {
        long t0 = System.nanoTime();
        updateImpl(world, camX, camY, camZ);
        CpuTimers.add(CpuTimers.LIGHT, System.nanoTime() - t0);
    }

    private static void updateImpl(World world, double camX, double camY, double camZ) {
        ByteBuffer res = ready;
        if (res != null) {
            ready = null;
            upload(res);
            originX = readyX; originY = readyY; originZ = readyZ;
            valid = true;
        }
        if (busy || world == null) return;
        int cx = ((int) Math.floor(camX)) & ~7, cy = ((int) Math.floor(camY)) & ~7, cz = ((int) Math.floor(camZ)) & ~7;
        long now = System.nanoTime();
        boolean moved = cx != lastCenterX || cy != lastCenterY || cz != lastCenterZ;
        if (!moved && now - lastSubmitNs < REBUILD_NS) return;
        lastCenterX = cx; lastCenterY = cy; lastCenterZ = cz; lastSubmitNs = now;

        jobX = cx - SIZE / 2 - PAD; jobY = cy - SIZE / 2 - PAD; jobZ = cz - SIZE / 2 - PAD;
        long snapStart = System.nanoTime();
        snapshot(world);
        maxSnapshotNs = Math.max(maxSnapshotNs, System.nanoTime() - snapStart);
        busy = true;
        worker().execute(PROPAGATE_JOB);
    }

    private static final Runnable PROPAGATE_JOB = new Runnable() {
        public void run() {
            try { propagate(); } finally { busy = false; }
        }
    };

    /** Um unico worker daemon reaproveitado (antes: uma Thread nova por job). */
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

    /** ms do ultimo snapshot (thread principal), para o PerfMax. */
    public static double consumeSnapshotMs() {
        double ms = maxSnapshotNs / 1000000.0D;
        maxSnapshotNs = 0L;
        return ms;
    }

    /** Emissores achados no snapshot: (ordem original x,z,y) << 12 | id, para ordenar e cortar como antes. */
    private static int[] emitFound = new int[MAX_EMITTERS * 2];

    // Mesmo resultado de Chunk.getBlockID, lendo os arrays da secao direto. Varre por coluna de chunk e y, z, x
    // (acesso sequencial aos arrays); os emissores voltam para a ordem antiga (x, z, y) antes do corte em MAX_EMITTERS.
    private static void snapshot(World world) {
        int found = 0;
        int ccx0 = jobX >> 4, ccx1 = (jobX + G - 1) >> 4, ccz0 = jobZ >> 4, ccz1 = (jobZ + G - 1) >> 4;
        for (int ccz = ccz0; ccz <= ccz1; ccz++) {
            int z0 = Math.max(jobZ, ccz << 4) - jobZ, z1 = Math.min(jobZ + G, (ccz + 1) << 4) - jobZ;
            for (int ccx = ccx0; ccx <= ccx1; ccx++) {
                int x0 = Math.max(jobX, ccx << 4) - jobX, x1 = Math.min(jobX + G, (ccx + 1) << 4) - jobX;
                Chunk ch = world.blockExists(ccx << 4, 64, ccz << 4) ? world.getChunkFromChunkCoords(ccx, ccz) : null;
                ExtendedBlockStorage[] storages = ch != null ? ch.getBlockStorageArray() : null;
                for (int y = 0; y < G; y++) {
                    int wy = jobY + y;
                    byte[] lsb = null, msb = null;
                    if (storages != null && wy >= 0 && wy < 256) {
                        int sec = wy >> 4;
                        ExtendedBlockStorage ebs = sec < storages.length ? storages[sec] : null;
                        lsb = ebs != null ? ebs.getBlockLSBArray() : null;
                        NibbleArray m = ebs != null ? ebs.getBlockMSBArray() : null;
                        msb = m != null ? m.data : null;
                    }
                    int lyBase = (wy & 15) << 8;
                    for (int z = z0; z < z1; z++) {
                        int row = (y * G + z) * G;
                        int liRow = lyBase | (((jobZ + z) & 15) << 4);
                        for (int x = x0; x < x1; x++) {
                            int idx = row + x;
                            int id = 0;
                            if (lsb != null) {
                                int li = liRow | ((jobX + x) & 15);
                                id = lsb[li] & 255;
                                if (msb != null) id |= ((msb[li >> 1] >> ((li & 1) << 2)) & 15) << 8;
                            }
                            if (id <= 0 || id >= Block.blocksList.length || Block.blocksList[id] == null) {
                                OPACITY[idx] = 1;
                                continue;
                            }
                            int op = Block.lightOpacity[id];
                            OPACITY[idx] = (byte) (op >= 15 ? 0 : Math.max(1, op));
                            if (Block.lightValue[id] > 0) {
                                if (found == emitFound.length) emitFound = Arrays.copyOf(emitFound, found << 1);
                                emitFound[found++] = (((x * G + z) * G + y) << 12) | (id & 4095);
                            }
                        }
                    }
                }
            }
        }
        if (found > 1) Arrays.sort(emitFound, 0, found);
        int n = Math.min(found, MAX_EMITTERS);
        for (int e = 0; e < n; e++) {
            int k = emitFound[e], ord = k >>> 12;
            int y = ord % G, z = (ord / G) % G, x = ord / (G * G);
            EMIT_IDX[e] = (y * G + z) * G + x;
            EMIT_ID[e] = k & 4095;
        }
        emitCount = n;
    }

    // ---- thread de trabalho ----
    private static ByteBuffer outBuf;
    private static final float[] ACC = new float[NG * 4];
    private static final int[] STAMP = new int[NG];
    private static final byte[] LEVEL = new byte[NG];
    private static final int[][] BUCKETS = new int[16][N / 8];
    private static final int[] BUCKET_LEN = new int[16];
    private static final int[] STEP = { 1, -1, G, -G, G * G, -G * G };

    private static void propagate() {
        java.util.Arrays.fill(ACC, 0.0F);
        java.util.Arrays.fill(STAMP, 0);
        int count = emitCount;
        for (int e = 0; e < count; e++) {
            int id = EMIT_ID[e];
            float[] col = LightColors.of(id);
            floodFrom(EMIT_IDX[e], Math.min(15, Block.lightValue[id]), col, e + 1);
        }
        // Um buffer so: o proximo job so comeca depois que a thread principal enviou este (glTexSubImage3D copia).
        if (outBuf == null) outBuf = BufferUtils.createByteBuffer(N * 4);
        ByteBuffer out = outBuf;
        out.clear();
        for (int o = 0; o < N; o++) {
            int ox = o % SIZE, oz = (o / SIZE) % SIZE, oy = o / (SIZE * SIZE);
            int i = ((oy + PAD) * G + oz + PAD) * G + ox + PAD;
            float r = ACC[i * 4], g = ACC[i * 4 + 1], b = ACC[i * 4 + 2], w = ACC[i * 4 + 3];
            float m = Math.max(r, Math.max(g, b));
            if (m <= 1e-6F) { out.putInt(0); continue; }
            float conf = 1.0F - (float) Math.exp(-4.0F * w);
            float s = conf / m * 255.0F; // cor pre-multiplicada pela confianca (filtragem trilinear correta)
            out.put((byte) (r * s + 0.5F)).put((byte) (g * s + 0.5F))
               .put((byte) (b * s + 0.5F)).put((byte) (conf * 255.0F + 0.5F));
        }
        out.flip();
        readyX = jobX + PAD; readyY = jobY + PAD; readyZ = jobZ + PAD;
        ready = out;
    }

    /** BFS por baldes de nivel (atenuacao = opacidade do vizinho), acumulando cor * (nivel/15)^2. */
    private static void floodFrom(int start, int level, float[] col, int stamp) {
        for (int i = 0; i < 16; i++) BUCKET_LEN[i] = 0;
        STAMP[start] = stamp;
        LEVEL[start] = (byte) level;
        BUCKETS[level][BUCKET_LEN[level]++] = start;
        for (int l = level; l > 0; l--) {
            int[] bucket = BUCKETS[l];
            for (int k = 0; k < BUCKET_LEN[l]; k++) {
                int v = bucket[k];
                if (LEVEL[v] != l) continue;
                float wgt = (l / 15.0F) * (l / 15.0F);
                ACC[v * 4] += col[0] * wgt; ACC[v * 4 + 1] += col[1] * wgt;
                ACC[v * 4 + 2] += col[2] * wgt; ACC[v * 4 + 3] += wgt;
                int x = v % G, y = v / (G * G), z = (v / G) % G;
                for (int d = 0; d < 6; d++) {
                    if ((d == 0 && x == G - 1) || (d == 1 && x == 0) || (d == 2 && z == G - 1)
                            || (d == 3 && z == 0) || (d == 4 && y == G - 1) || (d == 5 && y == 0)) continue;
                    int n = v + STEP[d];
                    int op = OPACITY[n];
                    if (op == 0) continue;
                    int nl = l - op;
                    if (nl <= 0) continue;
                    if (STAMP[n] == stamp && LEVEL[n] >= nl) continue;
                    STAMP[n] = stamp;
                    LEVEL[n] = (byte) nl;
                    if (BUCKET_LEN[nl] < BUCKETS[nl].length) BUCKETS[nl][BUCKET_LEN[nl]++] = n;
                }
            }
        }
    }

    private static void upload(ByteBuffer data) {
        if (texId == 0) {
            texId = GL11.glGenTextures();
            GL11.glBindTexture(GL12.GL_TEXTURE_3D, texId);
            GL11.glTexParameteri(GL12.GL_TEXTURE_3D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL12.GL_TEXTURE_3D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL12.GL_TEXTURE_3D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL12.GL_TEXTURE_3D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL12.GL_TEXTURE_3D, GL12.GL_TEXTURE_WRAP_R, GL12.GL_CLAMP_TO_EDGE);
            GL12.glTexImage3D(GL12.GL_TEXTURE_3D, 0, GL11.GL_RGBA8, SIZE, SIZE, SIZE, 0,
                    GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, data);
        } else {
            GL11.glBindTexture(GL12.GL_TEXTURE_3D, texId);
            GL12.glTexSubImage3D(GL12.GL_TEXTURE_3D, 0, 0, 0, 0, SIZE, SIZE, SIZE,
                    GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, data);
        }
        GL11.glBindTexture(GL12.GL_TEXTURE_3D, 0);
    }
}
