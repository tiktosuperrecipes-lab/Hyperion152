package com.hyperion.render.gl;

import java.util.Arrays;
import com.hyperion.core.HyperionConfig;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.MathHelper;

public final class VisibilityCuller {

    private static final int RAD_MAX = 17;
    private static final int SPAN = 35; // -17..+17
    private static final int GRID_SIZE = SPAN * 16 * SPAN;
    private static final int REG_SPAN = 19; // -9..+9 regioes ao redor da camera
    private static final int REG_GRID_SIZE = REG_SPAN * 8 * REG_SPAN;

    private static final int[] DX = { 0, 0, 0, 0, -1, 1 };
    private static final int[] DY = { -1, 1, 0, 0, 0, 0 };
    private static final int[] DZ = { 0, 0, -1, 1, 0, 0 };
    private static final int[] OPP = { 1, 0, 3, 2, 5, 4 };

    private static final int[] VIS_STAMP = new int[GRID_SIZE];
    private static final byte[] ENTRY_MASK = new byte[GRID_SIZE];
    private static final int[] QUEUE = new int[GRID_SIZE * 2];
    private static final RegionBuffer[] REG_GRID = new RegionBuffer[REG_GRID_SIZE];
    // Teste de frustum memorizado por subchunk dentro do quadro (cada no pode ser alcancado por ate 6 faces).
    private static final int[] FR_STAMP = new int[GRID_SIZE];
    private static final boolean[] FR_RESULT = new boolean[GRID_SIZE];

    // Entradas do ultimo calculo: se nada mudou (camera parada, sem malhas novas), o resultado e o mesmo.
    private static boolean lastValid = false;
    private static double lastCamX, lastCamY, lastCamZ;
    private static int lastRadius, lastTerrainVersion;
    private static final float[] LAST_FRUSTUM = new float[24];

    private static int curStamp = 1;
    private static int originCx = 0, originCz = 0, activeRad = 0;
    private static boolean cullingActive = false;

    private VisibilityCuller() {
    }

    public static void reset() {
        cullingActive = false;
        lastValid = false;
    }

    private static boolean sameInputs(double camX, double camY, double camZ, int radiusChunks, float[][] frustum) {
        if (!lastValid || camX != lastCamX || camY != lastCamY || camZ != lastCamZ
                || radiusChunks != lastRadius || TerrainWork.meshVersion != lastTerrainVersion) return false;
        for (int p = 0; p < 6; p++) {
            for (int i = 0; i < 4; i++) {
                if (Float.floatToRawIntBits(frustum[p][i]) != Float.floatToRawIntBits(LAST_FRUSTUM[p * 4 + i])) return false;
            }
        }
        return true;
    }

    private static void storeInputs(double camX, double camY, double camZ, int radiusChunks, float[][] frustum) {
        lastCamX = camX; lastCamY = camY; lastCamZ = camZ;
        lastRadius = radiusChunks; lastTerrainVersion = TerrainWork.meshVersion;
        for (int p = 0; p < 6; p++) {
            for (int i = 0; i < 4; i++) LAST_FRUSTUM[p * 4 + i] = frustum[p][i];
        }
        lastValid = true;
    }

    static void compute(double camX, double camY, double camZ, int radiusChunks, float[][] frustum) {
        if (!HyperionConfig.enableCaveCulling) {
            cullingActive = false;
            lastValid = false;
            return;
        }
        int camCx = MathHelper.floor_double(camX) >> 4;
        int camSy = MathHelper.floor_double(camY) >> 4;
        int camCz = MathHelper.floor_double(camZ) >> 4;
        if (camSy < 0 || camSy > 15) {
            cullingActive = false;
            lastValid = false;
            return;
        }
        if (cullingActive && sameInputs(camX, camY, camZ, radiusChunks, frustum)) return;

        int rad = radiusChunks + 1;
        if (rad > RAD_MAX) rad = RAD_MAX;
        originCx = camCx;
        originCz = camCz;
        activeRad = rad;

        int baseRx = (camCx >> 1) - 9;
        int baseRz = (camCz >> 1) - 9;
        Arrays.fill(REG_GRID, null);
        for (RegionBuffer reg : TerrainWork.regions()) {
            int rlx = reg.regionX - baseRx;
            int rly = reg.regionY;
            int rlz = reg.regionZ - baseRz;
            if (rlx >= 0 && rlx < REG_SPAN && rly >= 0 && rly < 8 && rlz >= 0 && rlz < REG_SPAN) {
                REG_GRID[(rlz * 8 + rly) * REG_SPAN + rlx] = reg;
            }
        }

        int stamp = ++curStamp;
        if (stamp == 0) {
            Arrays.fill(VIS_STAMP, 0);
            Arrays.fill(FR_STAMP, 0);
            stamp = curStamp = 1;
        }

        int head = 0, tail = 0;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dy = -1; dy <= 1; dy++) {
                int sy = camSy + dy;
                if (sy < 0 || sy > 15) continue;
                for (int dx = -1; dx <= 1; dx++) {
                    int lx = 17 + dx, lz = 17 + dz;
                    int idx = (lz * 16 + sy) * SPAN + lx;
                    VIS_STAMP[idx] = stamp;
                    ENTRY_MASK[idx] = 0x3F;
                    QUEUE[tail++] = lx | (lz << 6) | (sy << 12) | (6 << 16);
                }
            }
        }

        while (head < tail) {
            int node = QUEUE[head++];
            int lx = node & 63;
            int lz = (node >> 6) & 63;
            int sy = (node >> 12) & 15;
            int entryFace = (node >> 16) & 7;
            int dirMask = (node >> 19) & 63;

            int cx = camCx + lx - 17;
            int cz = camCz + lz - 17;
            long visGraph = getVisGraph(cx, sy, cz, baseRx, baseRz);

            for (int d = 0; d < 6; d++) {
                if ((dirMask & (1 << OPP[d])) != 0) continue;
                if (entryFace < 6 && (visGraph & (1L << (entryFace * 6 + d))) == 0L) continue;

                int nlx = lx + DX[d];
                int nsy = sy + DY[d];
                int nlz = lz + DZ[d];
                if (nsy < 0 || nsy > 15) continue;
                int ndx = nlx - 17, ndz = nlz - 17;
                if (ndx < -rad || ndx > rad || ndz < -rad || ndz > rad) continue;

                int nCx = camCx + ndx, nCz = camCz + ndz;
                int nIdx = (nlz * 16 + nsy) * SPAN + nlx;
                if (Math.abs(ndx) > 1 || Math.abs(ndz) > 1 || Math.abs(nsy - camSy) > 1) {
                    if (FR_STAMP[nIdx] != stamp) {
                        FR_STAMP[nIdx] = stamp;
                        FR_RESULT[nIdx] = isSubchunkInFrustum(nCx, nsy, nCz, camX, camY, camZ, frustum);
                    }
                    if (!FR_RESULT[nIdx]) continue;
                }

                if (VIS_STAMP[nIdx] != stamp) {
                    VIS_STAMP[nIdx] = stamp;
                    ENTRY_MASK[nIdx] = 0;
                }
                int newEntry = OPP[d];
                int eBit = 1 << newEntry;
                if ((ENTRY_MASK[nIdx] & eBit) != 0) continue;
                ENTRY_MASK[nIdx] |= eBit;

                if (tail < QUEUE.length) {
                    int nextDirMask = dirMask | (1 << d);
                    QUEUE[tail++] = nlx | (nlz << 6) | (nsy << 12) | (newEntry << 16) | (nextDirMask << 19);
                }
            }
        }
        cullingActive = true;
        storeInputs(camX, camY, camZ, radiusChunks, frustum);
    }

    static int getRegionVisibleMask(int regX, int regY, int regZ) {
        if (!cullingActive) return 0xFF;
        int bx = regX << 1, by = regY << 1, bz = regZ << 1;
        if (by < 0 || by > 14) return 0xFF;
        int mask = 0;
        for (int slot = 0; slot < 8; slot++) {
            int cx = bx + (slot & 1);
            int cz = bz + ((slot >> 1) & 1);
            int sy = by + ((slot >> 2) & 1);
            if (isSubchunkVisible(cx, sy, cz)) mask |= (1 << slot);
        }
        return mask;
    }

    public static boolean isSubchunkVisible(int cx, int sy, int cz) {
        if (!cullingActive) return true;
        if (sy < 0 || sy > 15) return true;
        int dx = cx - originCx, dz = cz - originCz;
        if (Math.abs(dx) > activeRad || Math.abs(dz) > activeRad) return true;
        int idx = ((dz + 17) * 16 + sy) * SPAN + (dx + 17);
        return VIS_STAMP[idx] == curStamp;
    }

    public static boolean isBoxVisible(AxisAlignedBB bb) {
        if (bb == null) return true;
        return isBoxVisible(bb.minX, bb.minY, bb.minZ, bb.maxX, bb.maxY, bb.maxZ);
    }

    public static boolean isBoxVisible(double bMinX, double bMinY, double bMinZ, double bMaxX, double bMaxY, double bMaxZ) {
        if (!cullingActive || !HyperionConfig.enableCaveCulling) return true;
        int minSy = MathHelper.floor_double(bMinY) >> 4;
        int maxSy = MathHelper.floor_double(bMaxY) >> 4;
        if (maxSy < 0 || minSy > 15) return true;
        if (minSy < 0) minSy = 0;
        if (maxSy > 15) maxSy = 15;

        int minCx = MathHelper.floor_double(bMinX) >> 4;
        int maxCx = MathHelper.floor_double(bMaxX) >> 4;
        int minCz = MathHelper.floor_double(bMinZ) >> 4;
        int maxCz = MathHelper.floor_double(bMaxZ) >> 4;

        for (int cz = minCz; cz <= maxCz; cz++) {
            for (int cx = minCx; cx <= maxCx; cx++) {
                for (int sy = minSy; sy <= maxSy; sy++) {
                    if (isSubchunkVisible(cx, sy, cz)) return true;
                }
            }
        }
        return false;
    }

    public static boolean isTileEntityVisible(TileEntity te) {
        if (!cullingActive || te == null || !HyperionConfig.enableCaveCulling) return true;
        int cx = te.xCoord >> 4, sy = te.yCoord >> 4, cz = te.zCoord >> 4;
        if (isSubchunkVisible(cx, sy, cz)) return true;
        try {
            AxisAlignedBB bb = te.getRenderBoundingBox();
            if (bb == null || bb == TileEntity.INFINITE_EXTENT_AABB || (bb.maxY - bb.minY) > 64.0D) {
                return true;
            }
            return isBoxVisible(bb);
        } catch (Throwable ignored) {
            return true;
        }
    }

    private static long getVisGraph(int cx, int sy, int cz, int baseRx, int baseRz) {
        int rlx = (cx >> 1) - baseRx;
        int rly = sy >> 1;
        int rlz = (cz >> 1) - baseRz;
        if (rlx < 0 || rlx >= REG_SPAN || rly < 0 || rly >= 8 || rlz < 0 || rlz >= REG_SPAN) {
            return MeshBuilder.ALL_VIS_MASK;
        }
        RegionBuffer reg = REG_GRID[(rlz * 8 + rly) * REG_SPAN + rlx];
        if (reg == null) return MeshBuilder.ALL_VIS_MASK;
        int slot = ((sy & 1) << 2) | ((cz & 1) << 1) | (cx & 1);
        return reg.slotVisGraph[slot];
    }

    private static boolean isSubchunkInFrustum(int cx, int sy, int cz,
            double camX, double camY, double camZ, float[][] frustum) {
        float minX = (float) ((double) (cx << 4) - camX);
        float minY = (float) ((double) (sy << 4) - camY);
        float minZ = (float) ((double) (cz << 4) - camZ);
        float maxX = minX + 16.0F, maxY = minY + 16.0F, maxZ = minZ + 16.0F;
        for (int p = 0; p < 6; p++) {
            float a = frustum[p][0], b = frustum[p][1], c = frustum[p][2], d = frustum[p][3];
            float px = a >= 0.0F ? maxX : minX, py = b >= 0.0F ? maxY : minY, pz = c >= 0.0F ? maxZ : minZ;
            if (a * px + b * py + c * pz + d < 0.0F) return false;
        }
        return true;
    }
}