package com.hyperion.render.lod;

import java.nio.IntBuffer;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import com.hyperion.render.gl.ShaderProgram;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;

/**
 * Grupos de 4x4 setores num unico buffer da GPU: um desenho por grupo em vez de um por setor, e a unidade do teste de
 * oclusao. Os vertices chegam relativos a origem do grupo.
 */
final class LodGroups {

    /** Blocos por lado do grupo. */
    static final float SIZE = 256.0F;
    static final int ALL = 0, OPAQUE = 1, WATER = 2;
    private static final int BYTES_PER_VERTEX = LodMesher.INTS_PER_VERTEX * 4;

    private static final Map<Long, Group> GROUPS = new HashMap<Long, Group>();
    private static Group[] sorted = new Group[0];
    private static boolean sortNeeded = true;
    private static int sortGx, sortGz;

    private static IntBuffer uploadBuf = BufferUtils.createIntBuffer(32768);
    /** Os dados entram por aqui e sao copiados na GPU: nao espera o desenho que ainda usa o buffer do grupo. */
    private static int stagingVbo = 0;
    private static final IntBuffer FIRSTS = BufferUtils.createIntBuffer(16), COUNTS = BufferUtils.createIntBuffer(16);

    private LodGroups() {
    }

    static final class Group {
        final int gx, gz;
        final LodSectors.SectorGpu[] sectors = new LodSectors.SectorGpu[16];
        float minY, maxY;
        // Oclusao (ver LodOcclusion).
        int query = 0, zeros = 0;
        boolean pending = false, discard = false, hidden = false;
        private int vao = 0, vbo = 0;
        /** Em vertices: tamanho do buffer e fim da parte ja ocupada. */
        private int capacity = 0, tail = 0;

        Group(int gx, int gz) { this.gx = gx; this.gz = gz; }

        private void place(LodSectors.SectorGpu sec, int n) {
            if (n <= sec.slotSize && sec.slotSize <= n * 2) return; // cabe no lugar antigo
            if (tail + n > capacity) compact(sec, n);
            sec.first = tail;
            sec.slotSize = n;
            tail += n;
        }

        /** Buffer novo com folga; os outros setores sao copiados para ele sem buracos. */
        private void compact(LodSectors.SectorGpu except, int n) {
            int live = n;
            for (LodSectors.SectorGpu s : sectors) if (s != null && s != except) live += s.vertexCount;
            int newCap = live + (live < 65536 ? live / 2 : live / 5) + 256;
            int fresh = GL15.glGenBuffers();
            GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, fresh);
            GL15.glBufferData(GL31.GL_COPY_WRITE_BUFFER, (long) newCap * BYTES_PER_VERTEX, GL15.GL_STATIC_DRAW);
            tail = 0;
            if (vbo != 0) GL15.glBindBuffer(GL31.GL_COPY_READ_BUFFER, vbo);
            for (LodSectors.SectorGpu s : sectors) {
                if (s == null || s == except || s.vertexCount <= 0) continue;
                copy(s.first, tail, s.vertexCount);
                s.first = tail;
                s.slotSize = s.vertexCount;
                tail += s.vertexCount;
            }
            GL15.glBindBuffer(GL31.GL_COPY_READ_BUFFER, 0);
            GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, 0);
            if (vbo != 0) GL15.glDeleteBuffers(vbo);
            vbo = fresh;
            capacity = newCap;

            if (vao == 0) vao = GL30.glGenVertexArrays();
            GL30.glBindVertexArray(vao);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
            GL20.glEnableVertexAttribArray(0);
            GL20.glVertexAttribPointer(0, 3, GL11.GL_FLOAT, false, BYTES_PER_VERTEX, 0L);
            GL20.glEnableVertexAttribArray(1);
            GL20.glVertexAttribPointer(1, 4, GL11.GL_UNSIGNED_BYTE, true, BYTES_PER_VERTEX, 12L);
            GL30.glBindVertexArray(0);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
        }

        /** False se o grupo ficou vazio. */
        private boolean updateHeight() {
            minY = Float.MAX_VALUE;
            maxY = -Float.MAX_VALUE;
            for (LodSectors.SectorGpu s : sectors) {
                if (s == null) continue;
                minY = Math.min(minY, s.minY);
                maxY = Math.max(maxY, s.maxY);
            }
            return maxY >= minY;
        }

        private void destroy() {
            if (vbo != 0) GL15.glDeleteBuffers(vbo);
            if (vao != 0) GL30.glDeleteVertexArrays(vao);
            if (query != 0) GL15.glDeleteQueries(query);
            vbo = vao = query = 0;
        }
    }

    private static void copy(int from, int to, int count) {
        GL31.glCopyBufferSubData(GL31.GL_COPY_READ_BUFFER, GL31.GL_COPY_WRITE_BUFFER, (long) from * BYTES_PER_VERTEX,
                (long) to * BYTES_PER_VERTEX, (long) count * BYTES_PER_VERTEX);
    }

    private static int slot(LodSectors.SectorGpu sec) { return ((sec.sectorZ & 3) << 2) | (sec.sectorX & 3); }

    /** Troca a malha do setor; minY/maxY dele ja atualizados. */
    static void upload(LodSectors.SectorGpu sec, int[] verts) {
        Long key = Long.valueOf(LodSectors.pack2(sec.sectorX >> 2, sec.sectorZ >> 2));
        Group g = GROUPS.get(key);
        if (g == null) {
            g = new Group(sec.sectorX >> 2, sec.sectorZ >> 2);
            GROUPS.put(key, g);
            sortNeeded = true;
        }
        int n = verts.length / LodMesher.INTS_PER_VERTEX;
        g.sectors[slot(sec)] = sec;
        sec.group = g;
        g.place(sec, n);
        sec.vertexCount = n;
        g.updateHeight();

        if (uploadBuf.capacity() < verts.length) {
            uploadBuf = BufferUtils.createIntBuffer(Math.max(uploadBuf.capacity() << 1, verts.length));
        }
        uploadBuf.clear(); uploadBuf.put(verts); uploadBuf.flip();
        if (stagingVbo == 0) stagingVbo = GL15.glGenBuffers();
        GL15.glBindBuffer(GL31.GL_COPY_READ_BUFFER, stagingVbo);
        GL15.glBufferData(GL31.GL_COPY_READ_BUFFER, uploadBuf, GL15.GL_STREAM_DRAW);
        GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, g.vbo);
        copy(0, sec.first, n);
        GL15.glBindBuffer(GL31.GL_COPY_READ_BUFFER, 0);
        GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, 0);
    }

    static void remove(LodSectors.SectorGpu sec) {
        Group g = sec.group;
        if (g == null) return;
        sec.group = null;
        sec.vertexCount = 0;
        g.sectors[slot(sec)] = null;
        if (g.updateHeight()) return;
        g.destroy();
        GROUPS.remove(Long.valueOf(LodSectors.pack2(g.gx, g.gz)));
        sortNeeded = true;
    }

    static void clear() {
        for (Group g : GROUPS.values()) g.destroy();
        GROUPS.clear();
        sortNeeded = true;
    }

    /** Do mais perto para o mais longe: a GPU descarta cedo o que fica escondido. */
    static Group[] nearFirst(int camCx, int camCz) {
        final int gx = camCx >> 4, gz = camCz >> 4;
        if (!sortNeeded && gx == sortGx && gz == sortGz) return sorted;
        sortNeeded = false;
        sortGx = gx;
        sortGz = gz;
        sorted = GROUPS.values().toArray(new Group[0]);
        Arrays.sort(sorted, new Comparator<Group>() {
            @Override public int compare(Group a, Group b) { return dist(a) - dist(b); }
            private int dist(Group g) { return (g.gx - gx) * (g.gx - gx) + (g.gz - gz) * (g.gz - gz); }
        });
        return sorted;
    }

    /** Desenha a lista (setores do mesmo grupo em sequencia), um desenho por grupo. part: ALL, OPAQUE ou WATER. */
    static void draw(ShaderProgram sh, LodSectors.SectorGpu[] list, int count, int part,
            double camX, double camY, double camZ) {
        int i = 0;
        while (i < count) {
            Group g = list[i].group;
            FIRSTS.clear();
            COUNTS.clear();
            for (; i < count && list[i].group == g; i++) {
                LodSectors.SectorGpu sec = list[i];
                int from = part == WATER ? sec.waterStart : 0;
                int n = (part == OPAQUE ? sec.waterStart : sec.vertexCount) - from;
                if (n <= 0) continue;
                FIRSTS.put(sec.first + from);
                COUNTS.put(n);
            }
            if (g == null || FIRSTS.position() == 0) continue;
            FIRSTS.flip();
            COUNTS.flip();
            sh.setUniform3f("u_RegionOffset", (float) (g.gx * 256.0D - camX), (float) -camY,
                    (float) (g.gz * 256.0D - camZ));
            GL30.glBindVertexArray(g.vao);
            GL14.glMultiDrawArrays(GL11.GL_TRIANGLES, FIRSTS, COUNTS);
        }
    }
}
