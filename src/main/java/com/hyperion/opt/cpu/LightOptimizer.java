package com.hyperion.opt.cpu;

import java.util.Arrays;
import net.minecraft.block.Block;
import net.minecraft.world.EnumSkyBlock;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

public final class LightOptimizer {

    private static final int RADIUS = 15;
    private static final int QUEUE_CAP = 32768;

    private static final int[] DIR_X = { 1, -1, 0, 0, 0, 0 };
    private static final int[] DIR_Y = { 0, 0, 1, -1, 0, 0 };
    private static final int[] DIR_Z = { 0, 0, 0, 0, 1, -1 };

    private static final ThreadLocal<LightState> STATE = new ThreadLocal<LightState>() {
        @Override
        protected LightState initialValue() {
            return new LightState();
        }
    };

    private LightOptimizer() {
    }

    public static void updateLightByTypeVoid(World world, EnumSkyBlock type, int originX, int originY, int originZ) {
        updateLightByType(world, type, originX, originY, originZ);
    }

    public static boolean updateLightByType(World world, EnumSkyBlock type, int originX, int originY, int originZ) {
        if (world == null || originY < 0 || originY >= 256) return false;
        if (type == EnumSkyBlock.Sky && world.provider != null && world.provider.hasNoSky) return false;

        LightState st = STATE.get();
        int baseCx = (originX >> 4) - 1;
        int baseCz = (originZ >> 4) - 1;
        if (!loadChunks3x3(world, baseCx, baseCz, st.chunks)) return false;

        int oldLight = getLight(st.chunks, baseCx, baseCz, type, originX, originY, originZ);
        int targetLight = computeLightValue(world, st.chunks, baseCx, baseCz, type, originX, originY, originZ);
        if (targetLight == oldLight) return true;

        st.resetDirty();
        int curStamp = st.nextStamp();
        int incHead = 0, incTail = 0;

        if (targetLight < oldLight) {
            int decHead = 0, decTail = 0;
            setLight(world, st, baseCx, baseCz, type, originX, originY, originZ, 0);
            st.decQueue[decTail++] = pack(0, 0, originY, oldLight);

            while (decHead < decTail) {
                int packed = st.decQueue[decHead++];
                int ux = originX + unpackDx(packed);
                int uy = unpackY(packed);
                int uz = originZ + unpackDz(packed);
                int uOldLight = unpackLight(packed);

                for (int d = 0; d < 6; d++) {
                    int nx = ux + DIR_X[d], ny = uy + DIR_Y[d], nz = uz + DIR_Z[d];
                    if (ny < 0 || ny >= 256) continue;
                    int dx = nx - originX, dz = nz - originZ;
                    if (dx < -RADIUS || dx > RADIUS || dz < -RADIUS || dz > RADIUS) continue;

                    int nLight = getLight(st.chunks, baseCx, baseCz, type, nx, ny, nz);
                    if (nLight <= 0) continue;

                    if (nLight < uOldLight) {
                        int direct = getDirectEmission(world, st.chunks, baseCx, baseCz, type, nx, ny, nz);
                        setLight(world, st, baseCx, baseCz, type, nx, ny, nz, 0);
                        if (decTail < QUEUE_CAP) {
                            st.decQueue[decTail++] = pack(dx, dz, ny, nLight);
                        }
                        if (direct > 0 && incTail < QUEUE_CAP) {
                            setLight(world, st, baseCx, baseCz, type, nx, ny, nz, direct);
                            st.incQueue[incTail++] = pack(dx, dz, ny, direct);
                        }
                    } else if (incTail < QUEUE_CAP && st.markIncStamp(dx, ny - originY, dz, curStamp)) {
                        st.incQueue[incTail++] = pack(dx, dz, ny, nLight);
                    }
                }
            }

            // Recalcula com os vizinhos ja escurecidos: o valor de antes vinha da propria luz removida.
            targetLight = computeLightValue(world, st.chunks, baseCx, baseCz, type, originX, originY, originZ);
            if (targetLight > 0 && incTail < QUEUE_CAP) {
                setLight(world, st, baseCx, baseCz, type, originX, originY, originZ, targetLight);
                st.incQueue[incTail++] = pack(0, 0, originY, targetLight);
            }
        } else {
            setLight(world, st, baseCx, baseCz, type, originX, originY, originZ, targetLight);
            st.incQueue[incTail++] = pack(0, 0, originY, targetLight);
        }

        while (incHead < incTail) {
            int packed = st.incQueue[incHead++];
            int ux = originX + unpackDx(packed);
            int uy = unpackY(packed);
            int uz = originZ + unpackDz(packed);
            int uLight = unpackLight(packed);

            if (uLight <= 1) continue;
            if (getLight(st.chunks, baseCx, baseCz, type, ux, uy, uz) > uLight) continue;

            for (int d = 0; d < 6; d++) {
                int nx = ux + DIR_X[d], ny = uy + DIR_Y[d], nz = uz + DIR_Z[d];
                if (ny < 0 || ny >= 256) continue;
                int dx = nx - originX, dz = nz - originZ;
                if (dx < -RADIUS || dx > RADIUS || dz < -RADIUS || dz > RADIUS) continue;

                int opacity = getOpacity(st.chunks, baseCx, baseCz, nx, ny, nz);
                if (opacity < 1) opacity = 1;
                int nextLight = uLight - opacity;
                if (nextLight <= 0) continue;

                int cur = getLight(st.chunks, baseCx, baseCz, type, nx, ny, nz);
                if (nextLight > cur) {
                    setLight(world, st, baseCx, baseCz, type, nx, ny, nz, nextLight);
                    if (incTail < QUEUE_CAP) {
                        st.incQueue[incTail++] = pack(dx, dz, ny, nextLight);
                    }
                }
            }
        }

        if (world.isRemote && st.dirty) {
            world.markBlockRangeForRenderUpdate(st.minX, st.minY, st.minZ, st.maxX, st.maxY, st.maxZ);
        }
        return true;
    }

    private static boolean loadChunks3x3(World world, int baseCx, int baseCz, Chunk[] out) {
        int idx = 0;
        for (int cz = 0; cz < 3; cz++) {
            for (int cx = 0; cx < 3; cx++) {
                int ccx = baseCx + cx, ccz = baseCz + cz;
                if (!world.blockExists(ccx << 4, 64, ccz << 4)) return false;
                Chunk c = world.getChunkFromChunkCoords(ccx, ccz);
                if (c == null) return false;
                out[idx++] = c;
            }
        }
        return true;
    }

    private static Chunk getCachedChunk(Chunk[] chunks, int baseCx, int baseCz, int wx, int wz) {
        int cx = (wx >> 4) - baseCx, cz = (wz >> 4) - baseCz;
        if (cx < 0 || cx > 2 || cz < 0 || cz > 2) return null;
        return chunks[cz * 3 + cx];
    }

    private static int getLight(Chunk[] chunks, int baseCx, int baseCz, EnumSkyBlock type, int wx, int wy, int wz) {
        Chunk chunk = getCachedChunk(chunks, baseCx, baseCz, wx, wz);
        if (chunk == null) return 0;
        int lx = wx & 15, lz = wz & 15;
        ExtendedBlockStorage storage = chunk.getBlockStorageArray()[wy >> 4];
        if (storage == null) {
            return (type == EnumSkyBlock.Sky && chunk.canBlockSeeTheSky(lx, wy, lz)) ? 15 : 0;
        }
        return (type == EnumSkyBlock.Sky)
                ? storage.getExtSkylightValue(lx, wy & 15, lz)
                : storage.getExtBlocklightValue(lx, wy & 15, lz);
    }

    private static void setLight(World world, LightState st, int baseCx, int baseCz,
            EnumSkyBlock type, int wx, int wy, int wz, int val) {
        Chunk chunk = getCachedChunk(st.chunks, baseCx, baseCz, wx, wz);
        if (chunk == null) return;
        int lx = wx & 15, lz = wz & 15;
        ExtendedBlockStorage storage = chunk.getBlockStorageArray()[wy >> 4];
        if (storage == null) {
            if (val <= 0) return;
            if (type == EnumSkyBlock.Sky && val == 15 && chunk.canBlockSeeTheSky(lx, wy, lz)) return;
            chunk.setLightValue(type, lx, wy, lz, val);
        } else {
            int ly = wy & 15;
            int cur = (type == EnumSkyBlock.Sky)
                    ? storage.getExtSkylightValue(lx, ly, lz)
                    : storage.getExtBlocklightValue(lx, ly, lz);
            if (cur == val) return;
            if (type == EnumSkyBlock.Sky) storage.setExtSkylightValue(lx, ly, lz, val);
            else storage.setExtBlocklightValue(lx, ly, lz, val);
            chunk.isModified = true;
        }
        if (world.isRemote) {
            st.expandDirty(wx, wy, wz);
        }
    }

    private static int getOpacity(Chunk[] chunks, int baseCx, int baseCz, int wx, int wy, int wz) {
        Chunk chunk = getCachedChunk(chunks, baseCx, baseCz, wx, wz);
        return chunk == null ? 15 : chunk.getBlockLightOpacity(wx & 15, wy, wz & 15);
    }

    private static int getDirectEmission(World world, Chunk[] chunks, int baseCx, int baseCz,
            EnumSkyBlock type, int wx, int wy, int wz) {
        Chunk chunk = getCachedChunk(chunks, baseCx, baseCz, wx, wz);
        if (chunk == null) return 0;
        int lx = wx & 15, lz = wz & 15;
        if (type == EnumSkyBlock.Sky) return chunk.canBlockSeeTheSky(lx, wy, lz) ? 15 : 0;
        int blockId = chunk.getBlockID(lx, wy, lz);
        if (blockId <= 0) return 0;
        Block block = Block.blocksList[blockId];
        return block != null ? block.getLightValue(world, wx, wy, wz) : 0;
    }

    private static int computeLightValue(World world, Chunk[] chunks, int baseCx, int baseCz,
            EnumSkyBlock type, int wx, int wy, int wz) {
        Chunk chunk = getCachedChunk(chunks, baseCx, baseCz, wx, wz);
        if (chunk == null) return 0;
        int lx = wx & 15, lz = wz & 15;
        if (type == EnumSkyBlock.Sky && chunk.canBlockSeeTheSky(lx, wy, lz)) return 15;

        int blockId = chunk.getBlockID(lx, wy, lz);
        int emission = 0, opacity = 0;
        if (blockId > 0) {
            opacity = chunk.getBlockLightOpacity(lx, wy, lz);
            if (type == EnumSkyBlock.Block) {
                Block block = Block.blocksList[blockId];
                if (block != null) emission = block.getLightValue(world, wx, wy, wz);
            }
        }
        if (opacity < 1) opacity = 1;
        if (opacity >= 15 && emission == 0) return 0;
        if (emission >= 14) return emission;

        int best = emission;
        for (int d = 0; d < 6; d++) {
            int ny = wy + DIR_Y[d];
            if (ny < 0 || ny >= 256) continue;
            int cand = getLight(chunks, baseCx, baseCz, type, wx + DIR_X[d], ny, wz + DIR_Z[d]) - opacity;
            if (cand > best) best = cand;
            if (best >= 14) return best;
        }
        return best;
    }

    private static int pack(int dx, int dz, int y, int light) {
        return ((dx + 16) & 63) | (((dz + 16) & 63) << 6) | ((y & 255) << 12) | ((light & 15) << 20);
    }

    private static int unpackDx(int p) { return (p & 63) - 16; }
    private static int unpackDz(int p) { return ((p >> 6) & 63) - 16; }
    private static int unpackY(int p) { return (p >> 12) & 255; }
    private static int unpackLight(int p) { return (p >> 20) & 15; }

    private static final class LightState {
        final Chunk[] chunks = new Chunk[9];
        final int[] decQueue = new int[QUEUE_CAP];
        final int[] incQueue = new int[QUEUE_CAP];
        final int[] incStamp = new int[32768];
        int stampSeq = 1;
        boolean dirty;
        int minX, maxX, minY, maxY, minZ, maxZ;

        void resetDirty() { dirty = false; }

        void expandDirty(int x, int y, int z) {
            if (!dirty) {
                minX = maxX = x; minY = maxY = y; minZ = maxZ = z;
                dirty = true;
            } else {
                if (x < minX) minX = x; else if (x > maxX) maxX = x;
                if (y < minY) minY = y; else if (y > maxY) maxY = y;
                if (z < minZ) minZ = z; else if (z > maxZ) maxZ = z;
            }
        }

        int nextStamp() {
            if (++stampSeq == 0) {
                Arrays.fill(incStamp, 0);
                stampSeq = 1;
            }
            return stampSeq;
        }

        boolean markIncStamp(int dx, int dy, int dz, int curStamp) {
            if (dy < -15 || dy > 15) return true;
            int idx = ((dy + 16) << 10) | ((dz + 16) << 5) | (dx + 16);
            if (incStamp[idx] == curStamp) return false;
            incStamp[idx] = curStamp;
            return true;
        }
    }
}