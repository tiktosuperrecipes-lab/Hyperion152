package com.hyperion.render.gl;

import java.nio.IntBuffer;
import com.hyperion.core.CpuTimers;
import net.minecraft.block.Block;
import net.minecraft.block.BlockFire;
import net.minecraft.client.renderer.RenderBlocks;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.world.World;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;

public class RegionBuffer {

    private static final int SLOTS = 8;

    private static IntBuffer sharedUploadBuf = BufferUtils.createIntBuffer(32768);
    private static final IntBuffer SHARED_FIRSTS = BufferUtils.createIntBuffer(SLOTS);
    private static final IntBuffer SHARED_COUNTS = BufferUtils.createIntBuffer(SLOTS);
    private static final float[] TRANS_SORT_DIST = new float[SLOTS];
    private static final int[] TRANS_SORT_SLOT = new int[SLOTS];
    private static RenderBlocks sharedRb;
    private static World sharedRbWorld;

    public static volatile int diagFallbackListsBuilt = 0;
    public static volatile int diagModBlocksCompiled = 0;
    public static volatile String diagLastModBlock = "none";

    public final int regionX, regionY, regionZ;
    public float sortDistSq = 0.0F;
    public final long[] slotVisGraph = new long[SLOTS];

    private final SolidPassBuffer solidPass = new SolidPassBuffer();
    private final PassBuffer transPass = new PassBuffer();
    /** Fila de upload (TerrainWork): quadro em que entrou e se veio de edicao do jogador. */
    int pendingSinceFrame;
    boolean uploadUrgent;
    private final int[][] fallbackCoords = new int[SLOTS][];
    private final int[] fallbackSlotMasks = new int[SLOTS];

    private final int[] fallbackSolidLists = new int[SLOTS];
    private final int[] fallbackTransLists = new int[SLOTS];
    private int fallbackSolidDirtyMask = 0, fallbackTransDirtyMask = 0;
    private int fallbackSolidListMask = 0, fallbackTransListMask = 0;
    private int fallbackSolidResolvedMask = 0, fallbackTransResolvedMask = 0;
    private int fallbackExpectedSolidMask = 0, fallbackExpectedTransMask = 0;
    private int activeSubchunks = 0;

    public RegionBuffer(int regionX, int regionY, int regionZ) {
        this.regionX = regionX; this.regionY = regionY; this.regionZ = regionZ;
        for (int i = 0; i < SLOTS; i++) slotVisGraph[i] = MeshBuilder.ALL_VIS_MASK;
    }

    public static void resetDiag() {
        diagFallbackListsBuilt = 0; diagModBlocksCompiled = 0; diagLastModBlock = "none";
        sharedRb = null; sharedRbWorld = null;
    }

    public void applyMesh(MeshBuilder.BuiltMesh mesh) {
        int slot = ((mesh.sectionY & 1) << 2) | ((mesh.chunkZ & 1) << 1) | (mesh.chunkX & 1);
        int bit = 1 << slot;
        slotVisGraph[slot] = mesh.visGraph;

        boolean had = solidPass.hasSlot(slot) || transPass.chunks[slot] != null || fallbackCoords[slot] != null;
        int oldMask = fallbackSlotMasks[slot];
        int newMask = mesh.fallbackPassMask;
        boolean hasFbCoords = mesh.fallbackLocalCoords != null && mesh.fallbackLocalCoords.length > 0;

        solidPass.setSlot(slot, mesh.solidVertices, mesh.cutoutVertices);
        transPass.setSlot(slot, mesh.translucentVertices);
        fallbackCoords[slot] = mesh.fallbackLocalCoords;
        fallbackSlotMasks[slot] = newMask;

        if ((newMask & 1) != 0 && hasFbCoords) fallbackExpectedSolidMask |= bit;
        else fallbackExpectedSolidMask &= ~bit;
        if ((newMask & 2) != 0 && hasFbCoords) fallbackExpectedTransMask |= bit;
        else fallbackExpectedTransMask &= ~bit;

        if ((oldMask & 1) != 0 || (newMask & 1) != 0) {
            fallbackSolidDirtyMask |= bit; fallbackSolidResolvedMask &= ~bit;
        }
        if ((oldMask & 2) != 0 || (newMask & 2) != 0) {
            fallbackTransDirtyMask |= bit; fallbackTransResolvedMask &= ~bit;
        }

        boolean hasNow = solidPass.hasSlot(slot) || transPass.chunks[slot] != null || fallbackCoords[slot] != null;
        if (!had && hasNow) activeSubchunks++;
        else if (had && !hasNow) activeSubchunks--;
    }

    public boolean isEmpty() { return activeSubchunks <= 0; }
    public boolean hasOpaque() { return solidPass.opaqueVertices > 0; }
    public boolean hasCutout() { return solidPass.cutoutVertices > 0; }
    public boolean hasTranslucent() { return transPass.totalVertices > 0; }

    public boolean hasAnyFallbackWork(int pass) {
        if (pass == 0) {
            return (fallbackSolidListMask | fallbackSolidDirtyMask
                    | (fallbackExpectedSolidMask & ~fallbackSolidResolvedMask)) != 0;
        }
        return (fallbackTransListMask | fallbackTransDirtyMask
                | (fallbackExpectedTransMask & ~fallbackTransResolvedMask)) != 0;
    }

    public boolean hasFallbackCoord(int slot, int packedLocal) {
        int[] arr = fallbackCoords[slot & 7];
        if (arr == null) return false;
        for (int i = 0; i < arr.length; i++) if (arr[i] == packedLocal) return true;
        return false;
    }

    int fallbackSlotMask(int slot) { return fallbackSlotMasks[slot & 7]; }
    boolean fallbackSolidDirtyAt(int slot) { return (fallbackSolidDirtyMask & (1 << (slot & 7))) != 0; }
    boolean fallbackTransDirtyAt(int slot) { return (fallbackTransDirtyMask & (1 << (slot & 7))) != 0; }
    boolean fallbackSolidHasAt(int slot) { return (fallbackSolidListMask & (1 << (slot & 7))) != 0; }
    boolean fallbackTransHasAt(int slot) { return (fallbackTransListMask & (1 << (slot & 7))) != 0; }
    int fallbackSolidListAt(int slot) { return fallbackSolidLists[slot & 7]; }
    int fallbackTransListAt(int slot) { return fallbackTransLists[slot & 7]; }

    public void uploadIfDirty() { solidPass.uploadIfDirty(); transPass.uploadIfDirty(); }

    public int drawSolidOpaque(ShaderProgram sh, double cx, double cy, double cz) { return drawSolidOpaque(sh, 0xFF, cx, cy, cz); }
    public int drawSolidCutout(ShaderProgram sh, double cx, double cy, double cz) { return drawSolidCutout(sh, 0xFF, cx, cy, cz); }
    public int drawTranslucent(ShaderProgram sh, double cx, double cy, double cz) { return drawTranslucent(sh, 0xFF, cx, cy, cz); }
    public int drawFallback(World w, int p, double cx, double cy, double cz, boolean ar) { return drawFallback(w, p, 0xFF, cx, cy, cz, ar); }

    public int drawShadowOpaque(ShaderProgram sh, double camX, double camY, double camZ) {
        return drawMasked(solidPass.vaoId, solidPass.activeOpaqueMask, 0xFF, 0,
                solidPass.opaqueVertices, solidPass.opFirst, solidPass.opCount, sh, camX, camY, camZ);
    }

    public int drawShadowCutout(ShaderProgram sh, double camX, double camY, double camZ) {
        return drawMasked(solidPass.vaoId, solidPass.activeCutoutMask, 0xFF, solidPass.opaqueVertices,
                solidPass.cutoutVertices, solidPass.cuFirst, solidPass.cuCount, sh, camX, camY, camZ);
    }

    public int drawSolidOpaque(ShaderProgram sh, int visMask, double camX, double camY, double camZ) {
        return drawMasked(solidPass.vaoId, solidPass.activeOpaqueMask, visMask, 0,
                solidPass.opaqueVertices, solidPass.opFirst, solidPass.opCount, sh, camX, camY, camZ);
    }

    public int drawSolidCutout(ShaderProgram sh, int visMask, double camX, double camY, double camZ) {
        return drawMasked(solidPass.vaoId, solidPass.activeCutoutMask, visMask, solidPass.opaqueVertices,
                solidPass.cutoutVertices, solidPass.cuFirst, solidPass.cuCount, sh, camX, camY, camZ);
    }

    public int drawTranslucent(ShaderProgram sh, int visMask, double camX, double camY, double camZ) {
        int mask = transPass.activeMask & visMask;
        if (mask == 0 || transPass.vaoId == 0 || transPass.totalVertices <= 0) return 0;
        sh.setUniform3f("u_RegionOffset",
                (float) ((double) (regionX << 5) - camX),
                (float) ((double) (regionY << 5) - camY),
                (float) ((double) (regionZ << 5) - camZ));
        GL30.glBindVertexArray(transPass.vaoId);
        if (Integer.bitCount(mask) == 1) {
            int s = Integer.numberOfTrailingZeros(mask);
            GL11.glDrawArrays(GL11.GL_TRIANGLES, transPass.firsts[s], transPass.counts[s]);
            return 1;
        }
        int count = 0;
        int rem = mask;
        double baseX = (double) (regionX << 5) + 8.0D - camX;
        double baseY = (double) (regionY << 5) + 8.0D - camY;
        double baseZ = (double) (regionZ << 5) + 8.0D - camZ;
        while (rem != 0) {
            int s = Integer.numberOfTrailingZeros(rem);
            rem &= ~(1 << s);
            double dx = baseX + ((s & 1) << 4);
            double dz = baseZ + (((s >> 1) & 1) << 4);
            double dy = baseY + (((s >> 2) & 1) << 4);
            float dSq = (float) (dx * dx + dy * dy + dz * dz);
            int pos = count;
            while (pos > 0 && TRANS_SORT_DIST[pos - 1] < dSq) {
                TRANS_SORT_DIST[pos] = TRANS_SORT_DIST[pos - 1];
                TRANS_SORT_SLOT[pos] = TRANS_SORT_SLOT[pos - 1];
                pos--;
            }
            TRANS_SORT_DIST[pos] = dSq;
            TRANS_SORT_SLOT[pos] = s;
            count++;
        }
        SHARED_FIRSTS.clear();
        SHARED_COUNTS.clear();
        for (int i = 0; i < count; i++) {
            int s = TRANS_SORT_SLOT[i];
            SHARED_FIRSTS.put(transPass.firsts[s]);
            SHARED_COUNTS.put(transPass.counts[s]);
        }
        SHARED_FIRSTS.flip();
        SHARED_COUNTS.flip();
        GL14.glMultiDrawArrays(GL11.GL_TRIANGLES, SHARED_FIRSTS, SHARED_COUNTS);
        return count;
    }

    private int drawMasked(int vaoId, int activeMask, int visMask, int fullFirst, int fullCount,
            int[] firsts, int[] counts, ShaderProgram sh, double camX, double camY, double camZ) {
        int mask = activeMask & visMask;
        if (mask == 0 || vaoId == 0 || fullCount <= 0) return 0;
        sh.setUniform3f("u_RegionOffset",
                (float) ((double) (regionX << 5) - camX),
                (float) ((double) (regionY << 5) - camY),
                (float) ((double) (regionZ << 5) - camZ));
        GL30.glBindVertexArray(vaoId);
        if (mask == activeMask) {
            GL11.glDrawArrays(GL11.GL_TRIANGLES, fullFirst, fullCount);
            return 1;
        }
        SHARED_FIRSTS.clear();
        SHARED_COUNTS.clear();
        int draws = 0;
        while (mask != 0) {
            int s = Integer.numberOfTrailingZeros(mask);
            mask &= ~(1 << s);
            SHARED_FIRSTS.put(firsts[s]);
            SHARED_COUNTS.put(counts[s]);
            draws++;
        }
        SHARED_FIRSTS.flip();
        SHARED_COUNTS.flip();
        GL14.glMultiDrawArrays(GL11.GL_TRIANGLES, SHARED_FIRSTS, SHARED_COUNTS);
        return draws;
    }

    public int drawFallback(World world, int pass, int visMask, double camX, double camY, double camZ, boolean allowRebuild) {
        boolean isSolid = (pass == 0);
        int dirtyMask = (isSolid
                ? (fallbackSolidDirtyMask | (fallbackExpectedSolidMask & ~fallbackSolidResolvedMask))
                : (fallbackTransDirtyMask | (fallbackExpectedTransMask & ~fallbackTransResolvedMask))) & visMask;
        boolean rebuilt = false;
        if (dirtyMask != 0 && allowRebuild) {
            rebuildFallbackSlot(world, pass, Integer.numberOfTrailingZeros(dirtyMask));
            rebuilt = true;
        }

        int listMask = (isSolid ? fallbackSolidListMask : fallbackTransListMask) & visMask;
        if (listMask == 0) return rebuilt ? 1 : 0;
        int[] lists = isSolid ? fallbackSolidLists : fallbackTransLists;
        GL11.glPushMatrix();
        GL11.glTranslated((double) (regionX << 5) - camX, (double) (regionY << 5) - camY, (double) (regionZ << 5) - camZ);
        int rem = listMask;
        while (rem != 0) {
            int slot = Integer.numberOfTrailingZeros(rem);
            rem &= ~(1 << slot);
            if (lists[slot] != 0) GL11.glCallList(lists[slot]);
        }
        GL11.glPopMatrix();
        return rebuilt ? 3 : 2;
    }

    private void rebuildFallbackSlot(World world, int pass, int slot) {
        boolean isSolid = (pass == 0);
        int passBit = isSolid ? 1 : 2, bit = 1 << slot;
        if (isSolid) { fallbackSolidDirtyMask &= ~bit; fallbackSolidListMask &= ~bit; }
        else { fallbackTransDirtyMask &= ~bit; fallbackTransListMask &= ~bit; }

        int[] coords = fallbackCoords[slot];
        if (coords == null || coords.length == 0 || (fallbackSlotMasks[slot] & passBit) == 0) {
            if (isSolid) fallbackSolidResolvedMask |= bit; else fallbackTransResolvedMask |= bit;
            return;
        }

        int regMinX = regionX << 5, regMinY = regionY << 5, regMinZ = regionZ << 5;
        int baseX = ((regionX << 1) | (slot & 1)) << 4;
        int baseZ = ((regionZ << 1) | ((slot >> 1) & 1)) << 4;
        int baseY = ((regionY << 1) | ((slot >> 2) & 1)) << 4;

        if (sharedRb == null || sharedRbWorld != world) { sharedRb = new RenderBlocks(world); sharedRbWorld = world; }
        RenderBlocks rb = sharedRb;
        Tessellator tess = Tessellator.instance;
        int[] lists = isSolid ? fallbackSolidLists : fallbackTransLists;
        int listId = lists[slot];
        boolean started = false;

        for (int i = 0; i < coords.length; i++) {
            int packed = coords[i];
            int wx = baseX + (packed & 15), wy = baseY + ((packed >> 4) & 15), wz = baseZ + ((packed >> 8) & 15);
            int id = world.getBlockId(wx, wy, wz);
            if (id <= 0 || id >= Block.blocksList.length) continue;
            Block b = Block.blocksList[id];
            if (b == null || !b.canRenderInPass(pass)) continue;

            markFallbackIcons(b, world.getBlockMetadata(wx, wy, wz));
            if (!started) {
                if (listId == 0) { listId = GL11.glGenLists(1); lists[slot] = listId; }
                GL11.glNewList(listId, GL11.GL_COMPILE);
                tess.startDrawingQuads();
                tess.setTranslation(-regMinX, -regMinY, -regMinZ);
                started = true;
            }
            int rtype = b.getRenderType();
            if (rtype > 39) { diagModBlocksCompiled++; diagLastModBlock = b.getClass().getSimpleName() + ":rt=" + rtype; }
            // Marca de material no normal (sem uso no terreno): 0 = nao emite; 0.2 + 0.025 * luz = emissor real.
            int lv = b.getLightValue(world, wx, wy, wz);
            tess.setNormal(0.0F, 0.0F, lv > 0 ? 0.2F + 0.025F * Math.min(15, lv) : 0.0F);
            try {
                rb.renderBlockByRenderType(b, wx, wy, wz);
                rb.clearOverrideBlockTexture();
                rb.setRenderBounds(0.0D, 0.0D, 0.0D, 1.0D, 1.0D, 1.0D);
            } catch (Throwable ignored) {
                sharedRb = new RenderBlocks(world); rb = sharedRb;
            }
        }

        if (started) {
            tess.draw(); tess.setTranslation(0.0D, 0.0D, 0.0D); GL11.glEndList();
            diagFallbackListsBuilt++;
            if (isSolid) { fallbackSolidListMask |= bit; fallbackSolidResolvedMask |= bit; }
            else { fallbackTransListMask |= bit; fallbackTransResolvedMask |= bit; }
        } else if (!world.blockExists(baseX, baseY, baseZ)) {
            if (isSolid) fallbackSolidDirtyMask |= bit; else fallbackTransDirtyMask |= bit;
        } else {
            if (isSolid) fallbackSolidResolvedMask |= bit; else fallbackTransResolvedMask |= bit;
        }
    }

    private static void markFallbackIcons(Block b, int meta) {
        if (b instanceof BlockFire) {
            BlockFire bf = (BlockFire) b;
            AnimatedTexTracker.markVisible(bf.func_94438_c(0)); AnimatedTexTracker.markVisible(bf.func_94438_c(1));
            return;
        }
        try { AnimatedTexTracker.markVisible(b.getIcon(0, meta)); AnimatedTexTracker.markVisible(b.getIcon(2, meta)); }
        catch (Throwable ignored) {}
    }

    public void destroy() {
        solidPass.destroy(); transPass.destroy();
        for (int i = 0; i < SLOTS; i++) {
            if (fallbackSolidLists[i] != 0) { GL11.glDeleteLists(fallbackSolidLists[i], 1); fallbackSolidLists[i] = 0; }
            if (fallbackTransLists[i] != 0) { GL11.glDeleteLists(fallbackTransLists[i], 1); fallbackTransLists[i] = 0; }
        }
        fallbackSolidListMask = 0; fallbackTransListMask = 0;
        fallbackSolidResolvedMask = 0; fallbackTransResolvedMask = 0;
    }

    private static IntBuffer ensureUploadBuffer(int intsNeeded) {
        if (sharedUploadBuf.capacity() < intsNeeded) {
            sharedUploadBuf = BufferUtils.createIntBuffer(Math.max(sharedUploadBuf.capacity() << 1, intsNeeded));
        }
        sharedUploadBuf.clear();
        return sharedUploadBuf;
    }

    private static final class SolidPassBuffer {
        final int[][] opaqueChunks = new int[SLOTS][], cutoutChunks = new int[SLOTS][];
        final int[] opFirst = new int[SLOTS], opCount = new int[SLOTS];
        final int[] cuFirst = new int[SLOTS], cuCount = new int[SLOTS];
        int vaoId = 0, vboId = 0, vboCapacityInts = 0;
        int opaqueVertices = 0, cutoutVertices = 0, activeOpaqueMask = 0, activeCutoutMask = 0;
        boolean dirty = false;

        boolean hasSlot(int slot) { return opaqueChunks[slot] != null || cutoutChunks[slot] != null; }
        void setSlot(int slot, int[] op, int[] cu) { opaqueChunks[slot] = op; cutoutChunks[slot] = cu; dirty = true; }

        void uploadIfDirty() {
            if (!dirty) return;
            dirty = false;
            int opInts = 0, cuInts = 0;
            for (int i = 0; i < SLOTS; i++) {
                if (opaqueChunks[i] != null) opInts += opaqueChunks[i].length;
                if (cutoutChunks[i] != null) cuInts += cutoutChunks[i].length;
            }
            int totalInts = opInts + cuInts;
            if (totalInts == 0) { opaqueVertices = 0; cutoutVertices = 0; activeOpaqueMask = 0; activeCutoutMask = 0; return; }
            if (vaoId == 0) {
                vaoId = GL30.glGenVertexArrays(); vboId = GL15.glGenBuffers();
                GL30.glBindVertexArray(vaoId); GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vboId);
                ChunkVertexFormat.setupVertexAttributes(); GL30.glBindVertexArray(0);
            }
            IntBuffer buf = ensureUploadBuffer(totalInts);
            int cursor = 0; activeOpaqueMask = 0; activeCutoutMask = 0;
            for (int i = 0; i < SLOTS; i++) {
                int[] d = opaqueChunks[i];
                if (d != null && d.length > 0) {
                    int vc = d.length / ChunkVertexFormat.INTS_PER_VERTEX;
                    opFirst[i] = cursor; opCount[i] = vc; cursor += vc; activeOpaqueMask |= (1 << i);
                    buf.put(d);
                } else { opFirst[i] = 0; opCount[i] = 0; }
            }
            opaqueVertices = cursor;
            for (int i = 0; i < SLOTS; i++) {
                int[] d = cutoutChunks[i];
                if (d != null && d.length > 0) {
                    int vc = d.length / ChunkVertexFormat.INTS_PER_VERTEX;
                    cuFirst[i] = cursor; cuCount[i] = vc; cursor += vc; activeCutoutMask |= (1 << i);
                    buf.put(d);
                } else { cuFirst[i] = 0; cuCount[i] = 0; }
            }
            cutoutVertices = cursor - opaqueVertices;
            buf.flip();
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vboId);
            if (totalInts > vboCapacityInts) vboCapacityInts = totalInts + (totalInts >> 2);
            GL15.glBufferData(GL15.GL_ARRAY_BUFFER, (long) vboCapacityInts * 4L, GL15.GL_STATIC_DRAW);
            GL15.glBufferSubData(GL15.GL_ARRAY_BUFFER, 0L, buf);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
            CpuTimers.count(CpuTimers.C_UP_BYTES, totalInts << 2);
        }

        void destroy() {
            if (vboId != 0) { GL15.glDeleteBuffers(vboId); vboId = 0; }
            if (vaoId != 0) { GL30.glDeleteVertexArrays(vaoId); vaoId = 0; }
            vboCapacityInts = 0; opaqueVertices = 0; cutoutVertices = 0; activeOpaqueMask = 0; activeCutoutMask = 0;
        }
    }

    private static final class PassBuffer {
        final int[][] chunks = new int[SLOTS][];
        final int[] firsts = new int[SLOTS], counts = new int[SLOTS];
        int vaoId = 0, vboId = 0, vboCapacityInts = 0, totalVertices = 0, activeMask = 0;
        boolean dirty = false;

        void setSlot(int slot, int[] verts) { chunks[slot] = verts; dirty = true; }

        void uploadIfDirty() {
            if (!dirty) return;
            dirty = false;
            int totalInts = 0;
            for (int i = 0; i < SLOTS; i++) if (chunks[i] != null) totalInts += chunks[i].length;
            if (totalInts == 0) { totalVertices = 0; activeMask = 0; return; }
            if (vaoId == 0) {
                vaoId = GL30.glGenVertexArrays(); vboId = GL15.glGenBuffers();
                GL30.glBindVertexArray(vaoId); GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vboId);
                ChunkVertexFormat.setupVertexAttributes(); GL30.glBindVertexArray(0);
            }
            IntBuffer buf = ensureUploadBuffer(totalInts);
            int cursor = 0; activeMask = 0;
            for (int i = 0; i < SLOTS; i++) {
                int[] d = chunks[i];
                if (d != null && d.length > 0) {
                    int vc = d.length / ChunkVertexFormat.INTS_PER_VERTEX;
                    firsts[i] = cursor; counts[i] = vc; cursor += vc; activeMask |= (1 << i);
                    buf.put(d);
                } else { firsts[i] = 0; counts[i] = 0; }
            }
            totalVertices = cursor;
            buf.flip();
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vboId);
            if (totalInts > vboCapacityInts) vboCapacityInts = totalInts + (totalInts >> 2);
            GL15.glBufferData(GL15.GL_ARRAY_BUFFER, (long) vboCapacityInts * 4L, GL15.GL_STATIC_DRAW);
            GL15.glBufferSubData(GL15.GL_ARRAY_BUFFER, 0L, buf);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
            CpuTimers.count(CpuTimers.C_UP_BYTES, totalInts << 2);
        }

        void destroy() {
            if (vboId != 0) { GL15.glDeleteBuffers(vboId); vboId = 0; }
            if (vaoId != 0) { GL30.glDeleteVertexArrays(vaoId); vaoId = 0; }
            vboCapacityInts = 0; totalVertices = 0; activeMask = 0;
        }
    }
}