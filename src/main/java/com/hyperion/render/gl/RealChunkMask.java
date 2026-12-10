package com.hyperion.render.gl;

import java.nio.ByteBuffer;
import java.util.Arrays;
import com.hyperion.core.HyperionConfig;
import com.hyperion.util.LongHashSet;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;

/**
 * Distancia ate a borda do terreno real, por chunk (64x64 centrado na camera, filtro linear entre centros):
 * > 0 dentro (blocos ate o chunk coberto pelo LOD mais proximo), < 0 fora. O terreno real some com dither
 * na faixa [0, 16] e o LOD fica desenhado por baixo ate 28 blocos para dentro (overdraw do dh_terrain).
 * Chunk sem terreno real e sem malha LOD nao conta como borda: o real nao se dissolve no vazio.
 */
public final class RealChunkMask {

    public static final int SIZE = 64, HALF = 32;
    /** Chebyshev (chunks) a partir da qual o LOD e descartado no setor inteiro. */
    private static final int DEEP = 4;
    private static final int FAR = 99;

    /** Cobertura do LOD por chunk (setor com malha). */
    public interface Coverage {
        boolean covers(int cx, int cz);
    }

    private static final boolean[] EDGE = new boolean[SIZE * SIZE];
    private static final int[] DIST = new int[SIZE * SIZE];
    private static final boolean[] REAL = new boolean[SIZE * SIZE];
    private static final int[] INSIDE = new int[SIZE * SIZE];
    private static final ByteBuffer BUF = BufferUtils.createByteBuffer(SIZE * SIZE);
    private static int tex = 0;
    private static int centerCx, centerCz, radius = -1, version = -1, covVersion = -1;
    private static boolean active = false, lodDrawn = false;

    private RealChunkMask() {
    }

    /** A regiao (32 blocos) entra no desenho real se tem algum chunk dentro do raio (quadrado) da camera. */
    static boolean regionInRange(int rx, int rz, int camCx, int camCz, int radiusChunks) {
        int x0 = rx << 1, z0 = rz << 1;
        return x0 <= camCx + radiusChunks && x0 + 1 >= camCx - radiusChunks
                && z0 <= camCz + radiusChunks && z0 + 1 >= camCz - radiusChunks;
    }

    /** Refaz o campo se a camera trocou de chunk, os subchunks construidos ou a cobertura do LOD mudaram. */
    public static void update(int camCx, int camCz, int radiusChunks, Coverage cov, int coverageVersion) {
        active = HyperionConfig.enableGlRenderer && TerrainRenderer.isActive();
        if (!active) return;
        if (tex != 0 && camCx == centerCx && camCz == centerCz && radiusChunks == radius
                && version == TerrainWork.builtVersion && covVersion == coverageVersion) return;
        centerCx = camCx; centerCz = camCz; radius = radiusChunks;
        version = TerrainWork.builtVersion; covVersion = coverageVersion;

        boolean[] real = REAL;
        Arrays.fill(real, false);
        LongHashSet built = TerrainWork.builtSubchunks();
        for (int slot = built.nextSlot(0); slot >= 0; slot = built.nextSlot(slot + 1)) {
            long k = built.keyAt(slot);
            int cx = TerrainWork.unpackCx(k), cz = TerrainWork.unpackCz(k);
            int mx = cx - camCx + HALF, mz = cz - camCz + HALF;
            if (mx < 0 || mz < 0 || mx >= SIZE || mz >= SIZE) continue;
            if (!regionInRange(cx >> 1, cz >> 1, camCx, camCz, radiusChunks)) continue;
            real[mz * SIZE + mx] = true;
        }
        // Borda = chunk fora do real que o LOD cobre (dali para fora quem desenha e o LOD).
        for (int mz = 0; mz < SIZE; mz++) {
            for (int mx = 0; mx < SIZE; mx++) {
                int i = mz * SIZE + mx;
                EDGE[i] = !real[i] && cov.covers(camCx + mx - HALF, camCz + mz - HALF);
            }
        }
        chebyshev(true);
        int[] inside = INSIDE;
        System.arraycopy(DIST, 0, inside, 0, SIZE * SIZE);
        chebyshev(false);

        BUF.clear();
        for (int i = 0; i < SIZE * SIZE; i++) {
            float f = EDGE[i] ? -(16.0F * DIST[i] - 8.0F) : 16.0F * inside[i] - 8.0F;
            int b = Math.round((f + 64.0F) * 2.0F);
            BUF.put((byte) (b < 0 ? 0 : (b > 255 ? 255 : b)));
            DIST[i] = EDGE[i] ? 0 : inside[i];
        }
        BUF.flip();

        boolean fresh = tex == 0;
        if (fresh) {
            tex = GL11.glGenTextures();
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        } else {
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex);
        }
        GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 1);
        if (fresh) GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_R8, SIZE, SIZE, 0, GL11.GL_RED, GL11.GL_UNSIGNED_BYTE, BUF);
        else GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, SIZE, SIZE, GL11.GL_RED, GL11.GL_UNSIGNED_BYTE, BUF);
        GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 4);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
    }

    /**
     * DIST = distancia de Chebyshev (chunks) de cada celula ate a celula mais proxima do outro lado.
     * toEdge: celulas fora da borda medem ate a borda; senao, celulas da borda medem ate o lado de dentro.
     */
    private static void chebyshev(boolean toEdge) {
        for (int i = 0; i < SIZE * SIZE; i++) DIST[i] = EDGE[i] == toEdge ? 0 : FAR;
        for (int mz = 0; mz < SIZE; mz++) {
            for (int mx = 0; mx < SIZE; mx++) relaxFwd(mx, mz);
        }
        for (int mz = SIZE - 1; mz >= 0; mz--) {
            for (int mx = SIZE - 1; mx >= 0; mx--) relaxBack(mx, mz);
        }
    }

    /** Vizinhos ja visitados na varredura direta: (-1,-1) (0,-1) (1,-1) (-1,0). Sem varargs (sem alocacao). */
    private static void relaxFwd(int mx, int mz) {
        int i = mz * SIZE + mx;
        int best = DIST[i];
        if (best == 0) return;
        best = nb(mx - 1, mz - 1, best); best = nb(mx, mz - 1, best);
        best = nb(mx + 1, mz - 1, best); best = nb(mx - 1, mz, best);
        DIST[i] = best;
    }

    /** Vizinhos da varredura inversa: (1,1) (0,1) (-1,1) (1,0). */
    private static void relaxBack(int mx, int mz) {
        int i = mz * SIZE + mx;
        int best = DIST[i];
        if (best == 0) return;
        best = nb(mx + 1, mz + 1, best); best = nb(mx, mz + 1, best);
        best = nb(mx - 1, mz + 1, best); best = nb(mx + 1, mz, best);
        DIST[i] = best;
    }

    private static int nb(int nx, int nz, int best) {
        if (nx < 0 || nz < 0 || nx >= SIZE || nz >= SIZE) return best;
        int v = DIST[nz * SIZE + nx] + 1;
        return v < best ? v : best;
    }

    public static boolean isActive() {
        return active && tex != 0;
    }

    /** O LOD desenhou nesta frame: so entao o terreno real pode se dissolver na borda. */
    public static void setLodDrawn(boolean drawn) {
        lodDrawn = drawn;
    }

    /** O chunk esta tao para dentro do terreno real que o LOD e descartado nele inteiro. */
    public static boolean isDeep(int cx, int cz) {
        if (!isActive()) return false;
        int mx = cx - centerCx + HALF, mz = cz - centerCz + HALF;
        if (mx < 0 || mz < 0 || mx >= SIZE || mz >= SIZE) return false;
        return DIST[mz * SIZE + mx] >= DEEP;
    }

    /** LOD: liga o campo (u_RealMask, u_RealMaskOn, u_RealMaskShift) na unidade. */
    public static void apply(ShaderProgram sh, int unit, double camX, double camZ) {
        bind(sh, unit, camX, camZ, isActive());
    }

    /** Terreno real: o mesmo campo, mas so liga o fade se o LOD estiver por baixo nesta frame. */
    static void applyFade(ShaderProgram sh, int unit, double camX, double camZ) {
        bind(sh, unit, camX, camZ, isActive() && lodDrawn && HyperionConfig.enableLodRenderer);
    }

    private static void bind(ShaderProgram sh, int unit, double camX, double camZ, boolean on) {
        GL13.glActiveTexture(GL13.GL_TEXTURE0 + unit);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, on ? tex : 0);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        sh.setUniform1i("u_RealMask", unit);
        sh.setUniform1i("u_RealMaskOn", on ? 1 : 0);
        sh.setUniform2f("u_RealMaskShift", (float) (camX - centerCx * 16.0D), (float) (camZ - centerCz * 16.0D));
    }

    public static void unbind(int unit) {
        GL13.glActiveTexture(GL13.GL_TEXTURE0 + unit);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
    }
}
