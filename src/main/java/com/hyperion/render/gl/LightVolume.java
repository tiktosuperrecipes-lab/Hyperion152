package com.hyperion.render.gl;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.concurrent.Executor;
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
 * Um volume de cor de luz de bloco (floodfill estilo Photon) com celulas de 1 << shift blocos. A leitura dos blocos
 * (snapshot) e dividida entre frames por coluna de chunk; a propagacao roda no worker.
 */
final class LightVolume {

    private static final int MAX_EMITTERS = 4096;
    private static final long REBUILD_NS = 1000000000L;

    private final int shift, pad;                           // celula = 1 << shift blocos; pad em celulas (8 blocos)
    private int size = 0, n, g, ng;                         // aresta do volume / da grade com borda, em celulas

    private int texId = 0;
    private boolean valid = false;
    private int originX, originY, originZ;                  // volume na GPU (blocos)
    private long lastSubmitNs = 0L;
    private int lastCenterX = Integer.MIN_VALUE, lastCenterY, lastCenterZ;

    private volatile boolean busy = false;
    private volatile ByteBuffer ready = null;
    private int jobX, jobY, jobZ, readyX, readyY, readyZ;   // canto minimo da grade com borda (blocos)

    // Snapshot em andamento: proxima coluna de chunk a ler.
    private boolean snapping = false;
    private int snapCol, snapCols, snapCcx0, snapCcz0, snapColsX, found;
    private long[] emitFound = new long[MAX_EMITTERS * 2];

    private byte[] opacity, blocked;
    private final int[] emitIdx = new int[MAX_EMITTERS], emitId = new int[MAX_EMITTERS];
    private int emitCount = 0;

    private float[] acc;
    private int[] stamp;
    private byte[] level;
    private int[][] buckets;
    private final int[] bucketLen = new int[16];
    private int[] step;
    private ByteBuffer outBuf;

    private final Runnable propagateJob = new Runnable() {
        public void run() {
            try { propagate(); } finally { busy = false; }
        }
    };

    LightVolume(int shift) {
        this.shift = shift;
        this.pad = 8 >> shift;
    }

    boolean isValid() { return valid && size > 0; }
    /** Aresta coberta em blocos. */
    float sizeBlocks() { return size << shift; }
    float originRelX(double camX) { return (float) (originX - camX); }
    float originRelY(double camY) { return (float) (originY - camY); }
    float originRelZ(double camZ) { return (float) (originZ - camZ); }

    void bind(int unit) {
        GL13.glActiveTexture(GL13.GL_TEXTURE0 + unit);
        GL11.glBindTexture(GL12.GL_TEXTURE_3D, texId);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
    }

    void reset() {
        if (texId != 0) { GL11.glDeleteTextures(texId); texId = 0; }
        valid = false;
        snapping = false;
        lastCenterX = Integer.MIN_VALUE;
    }

    /** Thread principal. cells = aresta desejada em celulas (0 = desligado). budgetNs = tempo de leitura neste frame. */
    void update(World world, double camX, double camY, double camZ, int cells, long budgetNs, Executor worker) {
        if (cells != size) {
            if (busy) return;
            resize(cells);
        }
        if (size == 0) return;
        ByteBuffer res = ready;
        if (res != null) {
            ready = null;
            upload(res);
            originX = readyX; originY = readyY; originZ = readyZ;
            valid = true;
        }
        if (busy || world == null) return;
        if (!snapping) {
            int cx = ((int) Math.floor(camX)) & ~7, cy = ((int) Math.floor(camY)) & ~7, cz = ((int) Math.floor(camZ)) & ~7;
            long now = System.nanoTime();
            boolean moved = cx != lastCenterX || cy != lastCenterY || cz != lastCenterZ;
            if (!moved && now - lastSubmitNs < REBUILD_NS) return;
            lastCenterX = cx; lastCenterY = cy; lastCenterZ = cz; lastSubmitNs = now;
            int half = ((size << shift) >> 1) + 8;
            jobX = cx - half; jobY = cy - half; jobZ = cz - half;
            beginSnapshot();
        }
        long deadline = System.nanoTime() + budgetNs;
        do { snapshotColumn(world); } while (snapCol < snapCols && System.nanoTime() < deadline);
        if (snapCol < snapCols) return;
        finishSnapshot();
        busy = true;
        worker.execute(propagateJob);
    }

    private void resize(int cells) {
        reset();
        size = cells;
        outBuf = null;
        ready = null;
        if (cells == 0) { opacity = blocked = level = null; acc = null; stamp = null; buckets = null; return; }
        n = cells * cells * cells; g = cells + 2 * pad; ng = g * g * g;
        opacity = new byte[ng]; blocked = shift > 0 ? new byte[ng] : null;
        acc = new float[ng * 4]; stamp = new int[ng]; level = new byte[ng];
        buckets = new int[16][n / 8];
        step = new int[] { 1, -1, g, -g, g * g, -g * g };
    }

    private void beginSnapshot() {
        int span = g << shift;
        snapCcx0 = jobX >> 4; snapCcz0 = jobZ >> 4;
        snapColsX = ((jobX + span - 1) >> 4) - snapCcx0 + 1;
        snapCols = snapColsX * (((jobZ + span - 1) >> 4) - snapCcz0 + 1);
        snapCol = 0; found = 0;
        if (blocked != null) Arrays.fill(blocked, (byte) 0);
        snapping = true;
    }

    // Mesmo resultado de Chunk.getBlockID, lendo os arrays da secao direto (acesso sequencial y, z, x).
    private void snapshotColumn(World world) {
        int ccx = snapCcx0 + snapCol % snapColsX, ccz = snapCcz0 + snapCol / snapColsX;
        snapCol++;
        int span = g << shift;
        int z0 = Math.max(jobZ, ccz << 4) - jobZ, z1 = Math.min(jobZ + span, (ccz + 1) << 4) - jobZ;
        int x0 = Math.max(jobX, ccx << 4) - jobX, x1 = Math.min(jobX + span, (ccx + 1) << 4) - jobX;
        Chunk ch = world.blockExists(ccx << 4, 64, ccz << 4) ? world.getChunkFromChunkCoords(ccx, ccz) : null;
        ExtendedBlockStorage[] storages = ch != null ? ch.getBlockStorageArray() : null;
        for (int y = 0; y < span; y++) {
            int wy = jobY + y;
            byte[] lsb = null, msb = null;
            if (storages != null && wy >= 0 && wy < 256) {
                int sec = wy >> 4;
                ExtendedBlockStorage ebs = sec < storages.length ? storages[sec] : null;
                lsb = ebs != null ? ebs.getBlockLSBArray() : null;
                NibbleArray m = ebs != null ? ebs.getBlockMSBArray() : null;
                msb = m != null ? m.data : null;
            }
            int lyBase = (wy & 15) << 8, cyy = y >> shift;
            for (int z = z0; z < z1; z++) {
                int row = (cyy * g + (z >> shift)) * g;
                int liRow = lyBase | (((jobZ + z) & 15) << 4);
                for (int x = x0; x < x1; x++) {
                    int idx = row + (x >> shift);
                    int id = 0;
                    if (lsb != null) {
                        int li = liRow | ((jobX + x) & 15);
                        id = lsb[li] & 255;
                        if (msb != null) id |= ((msb[li >> 1] >> ((li & 1) << 2)) & 15) << 8;
                    }
                    if (id <= 0 || id >= Block.blocksList.length || Block.blocksList[id] == null) {
                        if (shift == 0) opacity[idx] = 1;
                        continue;
                    }
                    int op = Block.lightOpacity[id];
                    if (shift == 0) opacity[idx] = (byte) (op >= 15 ? 0 : Math.max(1, op));
                    else if (op >= 15) blocked[idx]++;
                    if (Block.lightValue[id] > 0) {
                        if (found == emitFound.length) emitFound = Arrays.copyOf(emitFound, found << 1);
                        int cx = x >> shift, cz = z >> shift;
                        emitFound[found++] = (((long) (cx * g + cz) * g + cyy) << 12) | (id & 4095);
                    }
                }
            }
        }
    }

    private void finishSnapshot() {
        snapping = false;
        if (shift > 0) {
            // Celula grossa: bloqueia se metade ou mais dos blocos e opaca; senao atenua 1 nivel por bloco atravessado.
            int half = (1 << (3 * shift)) >> 1;
            byte att = (byte) Math.min(15, 1 << shift);
            for (int i = 0; i < ng; i++) opacity[i] = blocked[i] >= half ? 0 : att;
        }
        if (found > 1) Arrays.sort(emitFound, 0, found);
        int cnt = Math.min(found, MAX_EMITTERS);
        for (int e = 0; e < cnt; e++) {
            long k = emitFound[e];
            int ord = (int) (k >>> 12);
            int y = ord % g, z = (ord / g) % g, x = ord / (g * g);
            emitIdx[e] = (y * g + z) * g + x;
            emitId[e] = (int) (k & 4095);
        }
        emitCount = cnt;
    }

    // ---- worker ----

    private void propagate() {
        Arrays.fill(acc, 0.0F);
        Arrays.fill(stamp, 0);
        for (int e = 0; e < emitCount; e++) {
            int id = emitId[e];
            floodFrom(emitIdx[e], Math.min(15, Block.lightValue[id]), LightColors.of(id), e + 1);
        }
        // Um buffer so: o proximo job so comeca depois que a thread principal enviou este (glTexSubImage3D copia).
        if (outBuf == null) outBuf = BufferUtils.createByteBuffer(n * 4);
        ByteBuffer out = outBuf;
        out.clear();
        for (int o = 0; o < n; o++) {
            int ox = o % size, oz = (o / size) % size, oy = o / (size * size);
            int i = ((oy + pad) * g + oz + pad) * g + ox + pad;
            float r = acc[i * 4], gr = acc[i * 4 + 1], b = acc[i * 4 + 2], w = acc[i * 4 + 3];
            float m = Math.max(r, Math.max(gr, b));
            if (m <= 1e-6F) { out.putInt(0); continue; }
            float conf = 1.0F - (float) Math.exp(-4.0F * w);
            float s = conf / m * 255.0F; // cor pre-multiplicada pela confianca (filtragem trilinear correta)
            out.put((byte) (r * s + 0.5F)).put((byte) (gr * s + 0.5F))
               .put((byte) (b * s + 0.5F)).put((byte) (conf * 255.0F + 0.5F));
        }
        out.flip();
        int padB = pad << shift;
        readyX = jobX + padB; readyY = jobY + padB; readyZ = jobZ + padB;
        ready = out;
    }

    /** BFS por baldes de nivel (atenuacao = opacidade do vizinho), acumulando cor * (nivel/15)^2. */
    private void floodFrom(int start, int lvl, float[] col, int st) {
        for (int i = 0; i < 16; i++) bucketLen[i] = 0;
        stamp[start] = st;
        level[start] = (byte) lvl;
        buckets[lvl][bucketLen[lvl]++] = start;
        for (int l = lvl; l > 0; l--) {
            int[] bucket = buckets[l];
            for (int k = 0; k < bucketLen[l]; k++) {
                int v = bucket[k];
                if (level[v] != l || stamp[v] != st) continue;
                float wgt = (l / 15.0F) * (l / 15.0F);
                acc[v * 4] += col[0] * wgt; acc[v * 4 + 1] += col[1] * wgt;
                acc[v * 4 + 2] += col[2] * wgt; acc[v * 4 + 3] += wgt;
                int x = v % g, y = v / (g * g), z = (v / g) % g;
                for (int d = 0; d < 6; d++) {
                    if ((d == 0 && x == g - 1) || (d == 1 && x == 0) || (d == 2 && z == g - 1)
                            || (d == 3 && z == 0) || (d == 4 && y == g - 1) || (d == 5 && y == 0)) continue;
                    int nb = v + step[d];
                    int op = opacity[nb];
                    if (op == 0) continue;
                    int nl = l - op;
                    if (nl <= 0) continue;
                    if (stamp[nb] == st && level[nb] >= nl) continue;
                    stamp[nb] = st;
                    level[nb] = (byte) nl;
                    if (bucketLen[nl] < buckets[nl].length) buckets[nl][bucketLen[nl]++] = nb;
                }
            }
        }
    }

    private void upload(ByteBuffer data) {
        if (texId == 0) {
            texId = GL11.glGenTextures();
            GL11.glBindTexture(GL12.GL_TEXTURE_3D, texId);
            GL11.glTexParameteri(GL12.GL_TEXTURE_3D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL12.GL_TEXTURE_3D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL12.GL_TEXTURE_3D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL12.GL_TEXTURE_3D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL12.GL_TEXTURE_3D, GL12.GL_TEXTURE_WRAP_R, GL12.GL_CLAMP_TO_EDGE);
            GL12.glTexImage3D(GL12.GL_TEXTURE_3D, 0, GL11.GL_RGBA8, size, size, size, 0,
                    GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, data);
        } else {
            GL11.glBindTexture(GL12.GL_TEXTURE_3D, texId);
            GL12.glTexSubImage3D(GL12.GL_TEXTURE_3D, 0, 0, 0, 0, size, size, size,
                    GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, data);
        }
        GL11.glBindTexture(GL12.GL_TEXTURE_3D, 0);
    }
}
