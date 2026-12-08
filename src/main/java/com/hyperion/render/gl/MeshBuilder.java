package com.hyperion.render.gl;

import java.util.Arrays;
import net.minecraft.block.Block;
import net.minecraft.block.BlockFire;
import net.minecraft.block.BlockHalfSlab;
import net.minecraft.world.World;
import net.minecraft.world.biome.BiomeGenBase;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

public final class MeshBuilder {

    public static final long ALL_VIS_MASK = (1L << 36) - 1L;

    private static final ThreadLocal<BfsScratch> BFS_SCRATCH = new ThreadLocal<BfsScratch>() {
        @Override
        protected BfsScratch initialValue() {
            return new BfsScratch();
        }
    };

    private MeshBuilder() {
    }

    public static SubchunkSnapshot captureSnapshot(World world, int chunkX, int sectionY, int chunkZ) {
        if (world == null || sectionY < 0 || sectionY >= 16) return null;
        Chunk center = world.getChunkFromChunkCoords(chunkX, chunkZ);
        if (center == null) return null;
        ExtendedBlockStorage centerEbs = center.getBlockStorageArray()[sectionY];
        if (centerEbs == null || centerEbs.isEmpty()) {
            SubchunkSnapshot empty = new SubchunkSnapshot(true);
            empty.reset(chunkX, sectionY, chunkZ, false);
            return empty;
        }

        Chunk[] chunks = new Chunk[9];
        for (int cz = 0; cz < 3; cz++) {
            for (int cx = 0; cx < 3; cx++) {
                int ccx = chunkX + cx - 1, ccz = chunkZ + cz - 1;
                chunks[cz * 3 + cx] = (cx == 1 && cz == 1) ? center
                        : (world.blockExists(ccx << 4, 64, ccz << 4) ? world.getChunkFromChunkCoords(ccx, ccz) : null);
            }
        }
        boolean incomplete = (chunks[1] == null || chunks[3] == null || chunks[5] == null || chunks[7] == null);

        SubchunkSnapshot snap = ChunkMesherPool.acquireSnapshot();
        snap.reset(chunkX, sectionY, chunkZ, incomplete);
        int baseX = chunkX << 4, baseY = sectionY << 4, baseZ = chunkZ << 4;
        boolean hasSky = world.provider == null || !world.provider.hasNoSky;

        for (int pz = 0; pz < 18; pz += 2) {
            int wz = baseZ + pz - 1;
            int czOff = pz == 0 ? 0 : (pz >= 17 ? 2 : 1);
            for (int px = 0; px < 18; px += 2) {
                int wx = baseX + px - 1;
                int cxOff = px == 0 ? 0 : (px >= 17 ? 2 : 1);
                BiomeGenBase biome = readBiomeFast(chunks[czOff * 3 + cxOff], wx, wz);
                int gc = biome != null ? biome.getBiomeGrassColor() : 0x7CBD6B;
                int fc = biome != null ? biome.getBiomeFoliageColor() : 0x48B518;
                int wc = biome != null ? biome.getWaterColorMultiplier() : 0xFFFFFF;
                for (int dz = 0; dz < 2; dz++) {
                    for (int dx = 0; dx < 2; dx++) {
                        int idx2d = (pz + dz) * 18 + (px + dx);
                        snap.grassColors[idx2d] = gc;
                        snap.foliageColors[idx2d] = fc;
                        snap.waterColors[idx2d] = wc;
                    }
                }
            }
        }

        for (int py = 0; py < 18; py++) {
            int wy = baseY + py - 1;
            int sy = wy >> 4, ly = wy & 15;
            boolean validY = (wy >= 0 && wy < 256);
            for (int pz = 0; pz < 18; pz++) {
                int czOff = pz == 0 ? 0 : (pz >= 17 ? 2 : 1);
                int lz = (baseZ + pz - 1) & 15;
                int row = (py * 18 + pz) * 18;
                for (int px = 0; px < 18; px++) {
                    int idx = row + px;
                    if (!validY) { snap.clearCell(idx, false); continue; }
                    int cxOff = px == 0 ? 0 : (px >= 17 ? 2 : 1);
                    Chunk c = chunks[czOff * 3 + cxOff];
                    if (c == null) { snap.clearCell(idx, false); continue; }
                    int lx = (baseX + px - 1) & 15;
                    ExtendedBlockStorage ebs = c.getBlockStorageArray()[sy];
                    if (ebs != null) {
                        int id = ebs.getExtBlockID(lx, ly, lz);
                        snap.blockIds[idx] = (short) id;
                        snap.metas[idx] = id > 0 ? (byte) ebs.getExtBlockMetadata(lx, ly, lz) : 0;
                        snap.blockLights[idx] = (byte) ebs.getExtBlocklightValue(lx, ly, lz);
                        snap.skyLights[idx] = hasSky ? (byte) ebs.getExtSkylightValue(lx, ly, lz) : 0;
                    } else {
                        snap.clearCell(idx, hasSky && c.canBlockSeeTheSky(lx, wy, lz));
                    }
                }
            }
        }
        return snap;
    }

    private static BiomeGenBase readBiomeFast(Chunk chunk, int wx, int wz) {
        if (chunk != null) {
            byte[] arr = chunk.getBiomeArray();
            if (arr != null) {
                int id = arr[((wz & 15) << 4) | (wx & 15)] & 0xFF;
                if (id < BiomeGenBase.biomeList.length) {
                    BiomeGenBase b = BiomeGenBase.biomeList[id];
                    if (b != null) return b;
                }
            }
        }
        return BiomeGenBase.plains;
    }

    public static BuiltMesh buildFallbackOnly(SubchunkSnapshot snap, long version) {
        if (snap == null || snap.isEmpty) {
            return new BuiltMesh(snap != null ? snap.chunkX : 0, snap != null ? snap.sectionY : 0,
                    snap != null ? snap.chunkZ : 0, version, snap != null && snap.incompleteNeighbors,
                    null, null, null, null, 0, ALL_VIS_MASK);
        }
        IntList fallback = new IntList(64);
        int fbMask = 0;
        for (int ly = 0; ly < 16; ly++) {
            for (int lz = 0; lz < 16; lz++) {
                for (int lx = 0; lx < 16; lx++) {
                    int id = snap.getId(lx + 1, ly + 1, lz + 1);
                    if (id > 0 && id < Block.blocksList.length && Block.blocksList[id] != null) {
                        Block b = Block.blocksList[id];
                        fallback.add((lx & 15) | ((ly & 15) << 4) | ((lz & 15) << 8));
                        if (b.canRenderInPass(0)) fbMask |= 1;
                        if (b.canRenderInPass(1)) fbMask |= 2;
                    }
                }
            }
        }
        return new BuiltMesh(snap.chunkX, snap.sectionY, snap.chunkZ, version, snap.incompleteNeighbors,
                null, null, null, fallback.size > 0 ? fallback.toArray() : null, fbMask, ALL_VIS_MASK);
    }

    public static BuiltMesh build(SubchunkSnapshot snap, long version, boolean smoothLighting) {
        if (snap == null || snap.isEmpty) {
            return new BuiltMesh(snap != null ? snap.chunkX : 0, snap != null ? snap.sectionY : 0,
                    snap != null ? snap.chunkZ : 0, version, snap != null && snap.incompleteNeighbors,
                    null, null, null, null, 0, ALL_VIS_MASK);
        }

        long visGraph = computeVisGraph(snap);
        snap.smoothBiomes();
        IntList opaque = new IntList(4096);
        IntList cutout = new IntList(512);
        IntList trans = new IntList(512);
        IntList fallback = new IntList(32);
        int fbMask = 0;

        float regOffX = (snap.chunkX & 1) * 16.0F;
        float regOffY = (snap.sectionY & 1) * 16.0F;
        float regOffZ = (snap.chunkZ & 1) * 16.0F;

        for (int ly = 0; ly < 16; ly++) {
            int py = ly + 1;
            for (int lz = 0; lz < 16; lz++) {
                int pz = lz + 1;
                for (int lx = 0; lx < 16; lx++) {
                    int px = lx + 1;
                    int id = snap.getId(px, py, pz);
                    if (id <= 0 || id >= Block.blocksList.length) continue;
                    Block block = Block.blocksList[id];
                    if (block == null) continue;

                    try {
                        int meta = snap.getMeta(px, py, pz);
                        int rtype = block.getRenderType();
                        boolean isTrans = block.getRenderBlockPass() > 0;
                        float wx = regOffX + lx, wy = regOffY + ly, wz = regOffZ + lz;

                        if (id == Block.portal.blockID) {
                            MeshGeometry.buildPortal(snap, block, id, px, py, pz, wx, wy, wz, trans);
                        } else if ((rtype == 0 || rtype == 31) && isSupportedCubeType(block, id)) {
                            IntList out = isTrans ? trans : (isOpaquePassBlock(block, id) ? opaque : cutout);
                            MeshGeometry.buildCubeOrSlab(snap, block, id, meta, px, py, pz, wx, wy, wz, smoothLighting, out);
                        } else if (rtype == 1) {
                            MeshGeometry.buildCross(snap, block, meta, px, py, pz, wx, wy, wz, isTrans ? trans : cutout);
                        } else if (rtype == 4) {
                            MeshGeometry.buildLiquid(snap, block, id, px, py, pz, wx, wy, wz, isTrans ? trans : opaque);
                        } else {
                            if (block instanceof BlockFire) {
                                BlockFire bf = (BlockFire) block;
                                AnimatedTexTracker.markVisible(bf.func_94438_c(0));
                                AnimatedTexTracker.markVisible(bf.func_94438_c(1));
                            }
                            fallback.add((lx & 15) | ((ly & 15) << 4) | ((lz & 15) << 8));
                            if (block.canRenderInPass(0)) fbMask |= 1;
                            if (block.canRenderInPass(1)) fbMask |= 2;
                        }
                    } catch (Throwable ignored) {
                        fallback.add((lx & 15) | ((ly & 15) << 4) | ((lz & 15) << 8));
                        if (block.canRenderInPass(0)) fbMask |= 1;
                        if (block.canRenderInPass(1)) fbMask |= 2;
                    }
                }
            }
        }

        return new BuiltMesh(snap.chunkX, snap.sectionY, snap.chunkZ, version, snap.incompleteNeighbors,
                opaque.size > 0 ? opaque.toArray() : null,
                cutout.size > 0 ? cutout.toArray() : null,
                trans.size > 0 ? trans.toArray() : null,
                fallback.size > 0 ? fallback.toArray() : null, fbMask, visGraph);
    }

    private static long computeVisGraph(SubchunkSnapshot snap) {
        BfsScratch s = BFS_SCRATCH.get();
        int stamp = ++s.stamp;
        if (stamp == 0) { Arrays.fill(s.visited, 0); stamp = s.stamp = 1; }
        int[] visArr = s.visited;
        short[] q = s.queue;
        long vis = 0L;

        for (int sy = 0; sy < 16; sy++) {
            for (int sz = 0; sz < 16; sz++) {
                for (int sx = 0; sx < 16; sx++) {
                    int start = (sy << 8) | (sz << 4) | sx;
                    if (visArr[start] == stamp || snap.isOpaque(sx + 1, sy + 1, sz + 1)) continue;
                    visArr[start] = stamp;
                    int head = 0, tail = 0;
                    q[tail++] = (short) start;
                    int faceMask = 0;

                    while (head < tail) {
                        int c = q[head++] & 0xFFF;
                        int cx = c & 15, cz = (c >> 4) & 15, cy = (c >> 8) & 15;
                        if (cy == 0) faceMask |= 1;
                        if (cy == 15) faceMask |= 2;
                        if (cz == 0) faceMask |= 4;
                        if (cz == 15) faceMask |= 8;
                        if (cx == 0) faceMask |= 16;
                        if (cx == 15) faceMask |= 32;

                        if (cx > 0) { int nc = c - 1; if (visArr[nc] != stamp && !snap.isOpaque(cx, cy + 1, cz + 1)) { visArr[nc] = stamp; q[tail++] = (short) nc; } }
                        if (cx < 15) { int nc = c + 1; if (visArr[nc] != stamp && !snap.isOpaque(cx + 2, cy + 1, cz + 1)) { visArr[nc] = stamp; q[tail++] = (short) nc; } }
                        if (cz > 0) { int nc = c - 16; if (visArr[nc] != stamp && !snap.isOpaque(cx + 1, cy + 1, cz)) { visArr[nc] = stamp; q[tail++] = (short) nc; } }
                        if (cz < 15) { int nc = c + 16; if (visArr[nc] != stamp && !snap.isOpaque(cx + 1, cy + 1, cz + 2)) { visArr[nc] = stamp; q[tail++] = (short) nc; } }
                        if (cy > 0) { int nc = c - 256; if (visArr[nc] != stamp && !snap.isOpaque(cx + 1, cy, cz + 1)) { visArr[nc] = stamp; q[tail++] = (short) nc; } }
                        if (cy < 15) { int nc = c + 256; if (visArr[nc] != stamp && !snap.isOpaque(cx + 1, cy + 2, cz + 1)) { visArr[nc] = stamp; q[tail++] = (short) nc; } }
                    }

                    if (faceMask != 0) {
                        for (int f1 = 0; f1 < 6; f1++) {
                            if ((faceMask & (1 << f1)) == 0) continue;
                            for (int f2 = 0; f2 < 6; f2++) {
                                if ((faceMask & (1 << f2)) != 0) vis |= (1L << (f1 * 6 + f2));
                            }
                        }
                        if (vis == ALL_VIS_MASK) return ALL_VIS_MASK;
                    }
                }
            }
        }
        return vis;
    }

    private static boolean isSupportedCubeType(Block block, int id) {
        if (block.isOpaqueCube() || block instanceof BlockHalfSlab) return true;
        return id == Block.snow.blockID || id == Block.leaves.blockID
                || id == Block.glass.blockID || id == Block.ice.blockID;
    }

    private static boolean isOpaquePassBlock(Block block, int id) {
        if (id == Block.leaves.blockID || id == Block.glass.blockID) return false;
        return block.isOpaqueCube() || (block instanceof BlockHalfSlab) || id == Block.snow.blockID;
    }

    private static final class BfsScratch {
        final int[] visited = new int[4096];
        final short[] queue = new short[4096];
        int stamp = 1;
    }

    public static final class SubchunkSnapshot {
        public final boolean poolable, isEmpty;
        public int chunkX, sectionY, chunkZ;
        public boolean incompleteNeighbors;
        final short[] blockIds;
        final byte[] metas, blockLights, skyLights;
        final int[] grassColors, foliageColors, waterColors;

        SubchunkSnapshot(boolean emptyOnly) {
            this.isEmpty = emptyOnly; this.poolable = !emptyOnly;
            this.blockIds = emptyOnly ? null : new short[5832];
            this.metas = emptyOnly ? null : new byte[5832];
            this.blockLights = emptyOnly ? null : new byte[5832];
            this.skyLights = emptyOnly ? null : new byte[5832];
            this.grassColors = emptyOnly ? null : new int[324];
            this.foliageColors = emptyOnly ? null : new int[324];
            this.waterColors = emptyOnly ? null : new int[324];
        }

        void reset(int cx, int sy, int cz, boolean incomplete) {
            this.chunkX = cx; this.sectionY = sy; this.chunkZ = cz;
            this.incompleteNeighbors = incomplete;
        }

        void clearCell(int idx, boolean sky15) {
            blockIds[idx] = 0; metas[idx] = 0; blockLights[idx] = 0;
            skyLights[idx] = sky15 ? (byte) 15 : 0;
        }

        void smoothBiomes() {
            if (isEmpty) return;
            smooth2d(grassColors); smooth2d(foliageColors); smooth2d(waterColors);
        }

        private static void smooth2d(int[] arr) {
            int[] copy = Arrays.copyOf(arr, arr.length);
            for (int z = 1; z < 17; z++) {
                for (int x = 1; x < 17; x++) {
                    int sr = 0, sg = 0, sb = 0;
                    for (int dz = -1; dz <= 1; dz++) {
                        int row = (z + dz) * 18;
                        for (int dx = -1; dx <= 1; dx++) {
                            int c = copy[row + x + dx];
                            sr += (c >> 16) & 0xFF; sg += (c >> 8) & 0xFF; sb += c & 0xFF;
                        }
                    }
                    arr[z * 18 + x] = ((sr / 9) << 16) | ((sg / 9) << 8) | (sb / 9);
                }
            }
        }

        int getId(int px, int py, int pz) { return blockIds[(py * 18 + pz) * 18 + px] & 0xFFFF; }
        int getMeta(int px, int py, int pz) { return metas[(py * 18 + pz) * 18 + px] & 0xFF; }
        int getBlockLight(int px, int py, int pz) { return blockLights[(py * 18 + pz) * 18 + px] & 15; }
        int getSkyLight(int px, int py, int pz) { return skyLights[(py * 18 + pz) * 18 + px] & 15; }
        boolean isOpaque(int px, int py, int pz) {
            int id = getId(px, py, pz);
            if (id <= 0 || id >= Block.blocksList.length) return false;
            Block b = Block.blocksList[id];
            return b != null && b.isOpaqueCube();
        }
    }

    public static final class BuiltMesh {
        public final int chunkX, sectionY, chunkZ;
        public final long version, visGraph;
        public final boolean incompleteNeighbors;
        public final int[] solidVertices, cutoutVertices, translucentVertices, fallbackLocalCoords;
        public final int fallbackPassMask;

        BuiltMesh(int chunkX, int sectionY, int chunkZ, long version, boolean incompleteNeighbors,
                int[] solidVertices, int[] cutoutVertices, int[] translucentVertices,
                int[] fallbackLocalCoords, int fallbackPassMask, long visGraph) {
            this.chunkX = chunkX; this.sectionY = sectionY; this.chunkZ = chunkZ;
            this.version = version; this.incompleteNeighbors = incompleteNeighbors;
            this.solidVertices = solidVertices; this.cutoutVertices = cutoutVertices;
            this.translucentVertices = translucentVertices;
            this.fallbackLocalCoords = fallbackLocalCoords;
            this.fallbackPassMask = fallbackPassMask;
            this.visGraph = visGraph;
        }
    }

    static final class IntList {
        int[] data;
        int size = 0;
        IntList(int cap) { this.data = new int[cap]; }
        int alloc(int count) {
            int start = size, need = start + count;
            if (need > data.length) data = Arrays.copyOf(data, Math.max(data.length << 1, need));
            size = need;
            return start;
        }
        void add(int v) {
            if (size == data.length) data = Arrays.copyOf(data, data.length << 1);
            data[size++] = v;
        }
        int[] toArray() { return Arrays.copyOf(data, size); }
    }
}