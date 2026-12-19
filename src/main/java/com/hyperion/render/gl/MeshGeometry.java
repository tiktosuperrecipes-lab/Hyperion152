package com.hyperion.render.gl;

import net.minecraft.block.Block;
import net.minecraft.block.BlockHalfSlab;
import net.minecraft.client.renderer.RenderBlocks;
import net.minecraft.util.Icon;

final class MeshGeometry {

    private static final int[] DX = { 0, 0, 0, 0, -1, 1 };
    private static final int[] DY = { -1, 1, 0, 0, 0, 0 };
    private static final int[] DZ = { 0, 0, -1, 1, 0, 0 };
    private static final float[] FACE_SHADE = { 0.5F, 1.0F, 0.8F, 0.8F, 0.6F, 0.6F };

    private static final int[][][] CORNER_DIRS = {
        { {-1,0,0, 0,0,1}, {-1,0,0, 0,0,-1}, {1,0,0, 0,0,-1}, {1,0,0, 0,0,1} },
        { {-1,0,0, 0,0,-1}, {-1,0,0, 0,0,1}, {1,0,0, 0,0,1}, {1,0,0, 0,0,-1} },
        { {1,0,0, 0,-1,0}, {-1,0,0, 0,-1,0}, {-1,0,0, 0,1,0}, {1,0,0, 0,1,0} },
        { {-1,0,0, 0,-1,0}, {1,0,0, 0,-1,0}, {1,0,0, 0,1,0}, {-1,0,0, 0,1,0} },
        { {0,0,-1, 0,-1,0}, {0,0,1, 0,-1,0}, {0,0,1, 0,1,0}, {0,0,-1, 0,1,0} },
        { {0,0,1, 0,-1,0}, {0,0,-1, 0,-1,0}, {0,0,-1, 0,1,0}, {0,0,1, 0,1,0} }
    };

    /** Lateral da grama em Fancy: rgb = cor do bioma, alpha = sombra de face * AO; o shader opaco compoe o overlay. */
    static final int MAT_GRASS_SIDE = 253;

    private MeshGeometry() {
    }

    /** Mascara de material do Photon (block.properties - 10000) por id de bloco do 1.5.2; 0 = generico. */
    static int materialCode(int id) {
        switch (id) {
            case 6: case 31: case 32: case 37: case 38: case 39: case 40:
            case 59: case 104: case 105: case 115: case 141: case 142: return 2;
            case 18: return 5;
            case 12: case 24: return 7;
            case 79: return 8;
            case 49: case 112: return 11;
            case 41: case 42: return 12;
            case 22: case 57: case 133: case 155: return 13;
            case 83: case 99: case 100: case 106: return 14;
            case 30: case 35: return 15;
            case 101: return 18;
            case 17: case 47: case 58: return 29;
            case 89: case 124: return 35;
            case 10: case 11: return 39;
            case 51: return 40;
            case 91: return 42;
            case 52: return 47;
            case 152: return 58;
            case 90: return 62;
            case 119: return 63;
            default: return 0;
        }
    }

    static void buildCubeOrSlab(MeshBuilder.SubchunkSnapshot snap, Block block, int id, int meta,
            int px, int py, int pz, float wx, float wy, float wz, boolean smooth, MeshBuilder.IntList out) {
        float minY = 0.0F, maxY = 1.0F;
        boolean fullCube = block.isOpaqueCube();
        if (block instanceof BlockHalfSlab && !fullCube) {
            boolean upper = (meta & 8) != 0;
            minY = upper ? 0.5F : 0.0F;
            maxY = upper ? 1.0F : 0.5F;
        } else if (id == Block.snow.blockID) {
            maxY = ((meta & 7) + 1) * 0.125F;
            fullCube = false;
        }

        int tint = getBlockTint(snap, block, id, px, pz);
        float[] cornerAo = new float[4];
        int[] cornerBc = new int[4];
        int[] cornerSc = new int[4];

        for (int face = 0; face < 6; face++) {
            int nx = px + DX[face], ny = py + DY[face], nz = pz + DZ[face];
            int nid = snap.getId(nx, ny, nz);
            Block nb = (nid > 0 && nid < Block.blocksList.length) ? Block.blocksList[nid] : null;
            if (nb != null) {
                // So descarta a face que encosta na borda da celula (slab superior: base recuada em 0.5).
                if (nb.isOpaqueCube() && (face == 0 ? minY == 0.0F : face != 1 || maxY == 1.0F)) continue;
                if (!fullCube && nid == id && snap.getMeta(nx, ny, nz) == meta && face > 1) continue;
                if ((id == Block.glass.blockID && nid == Block.glass.blockID)
                        || (id == Block.ice.blockID && nid == Block.ice.blockID)) continue;
            }

            Icon icon = getSafeIcon(block, face, meta);
            int mat = materialCode(id);
            boolean grassOverlay = false;
            if (id == Block.grass.blockID && face > 1) {
                Icon snowSide = GrassSide.isSnow(snap.getId(px, py + 1, pz)) ? GrassSide.snowIcon(face) : null;
                if (snowSide != null) icon = snowSide;
                else grassOverlay = RenderBlocks.fancyGrass;
            }
            if (icon == null) continue;
            AnimatedTexTracker.markVisible(icon);
            if (grassOverlay) {
                mat = MAT_GRASS_SIDE;
                AnimatedTexTracker.markVisible(GrassSide.overlayIcon());
            }

            int rgb = (id != Block.grass.blockID || face == 1 || grassOverlay) ? tint : 0xFFFFFF;
            float baseShade = FACE_SHADE[face];
            int baseBl = snap.getBlockLightNb(nx, ny, nz);
            int baseSl = snap.getSkyLightNb(nx, ny, nz);
            if (!fullCube && id != Block.snow.blockID) {
                baseBl = Math.max(baseBl, snap.getBlockLightNb(px, py, pz));
                baseSl = Math.max(baseSl, snap.getSkyLightNb(px, py, pz));
            }
            if ((baseBl == 0 && baseSl == 0) && (!fullCube || (nb != null && !nb.isOpaqueCube()))) {
                for (int d = 0; d < 6; d++) {
                    int ax = clamp18(nx + DX[d]), ay = clamp18(ny + DY[d]), az = clamp18(nz + DZ[d]);
                    if (!snap.isOpaque(ax, ay, az)) {
                        baseBl = Math.max(baseBl, snap.getBlockLightNb(ax, ay, az));
                        baseSl = Math.max(baseSl, snap.getSkyLightNb(ax, ay, az));
                    }
                }
            }

            if (smooth) {
                int sx = (fullCube || id == Block.snow.blockID) ? (id == Block.snow.blockID ? px : nx) : px;
                int sy = (id == Block.snow.blockID) ? py : ((fullCube || face == 1) ? ny : py);
                int sz = (fullCube || id == Block.snow.blockID) ? (id == Block.snow.blockID ? pz : nz) : pz;
                for (int c = 0; c < 4; c++) {
                    int[] d = CORNER_DIRS[face][c];
                    int c1x = clamp18(sx + d[0]), c1y = clamp18(sy + d[1]), c1z = clamp18(sz + d[2]);
                    int c2x = clamp18(sx + d[3]), c2y = clamp18(sy + d[4]), c2z = clamp18(sz + d[5]);
                    int c3x = clamp18(sx + d[0] + d[3]), c3y = clamp18(sy + d[1] + d[4]), c3z = clamp18(sz + d[2] + d[5]);
                    boolean o1 = snap.isOpaque(c1x, c1y, c1z), o2 = snap.isOpaque(c2x, c2y, c2z), oc = snap.isOpaque(c3x, c3y, c3z);
                    cornerAo[c] = (fullCube || id == Block.snow.blockID)
                            ? ((o1 && o2) ? 0.58F : (1.0F - ((o1 ? 1 : 0) + (o2 ? 1 : 0) + (oc ? 1 : 0)) * 0.11F)) : 1.0F;
                    int sumBl = baseBl, sumSl = baseSl, n = 1;
                    if (!o1) { sumBl += snap.getBlockLightNb(c1x, c1y, c1z); sumSl += snap.getSkyLightNb(c1x, c1y, c1z); n++; }
                    if (!o2) { sumBl += snap.getBlockLightNb(c2x, c2y, c2z); sumSl += snap.getSkyLightNb(c2x, c2y, c2z); n++; }
                    if ((!o1 || !o2) && !oc) { sumBl += snap.getBlockLightNb(c3x, c3y, c3z); sumSl += snap.getSkyLightNb(c3x, c3y, c3z); n++; }
                    cornerBc[c] = ChunkVertexFormat.lightToCoord((float) sumBl / (float) n);
                    cornerSc[c] = ChunkVertexFormat.lightToCoord((float) sumSl / (float) n);
                }
            } else {
                int bc = ChunkVertexFormat.lightToCoord(baseBl), sc = ChunkVertexFormat.lightToCoord(baseSl);
                for (int c = 0; c < 4; c++) { cornerAo[c] = 1.0F; cornerBc[c] = bc; cornerSc[c] = sc; }
            }
            emitBoxFaceSmooth(out, face, wx, wy + minY, wz, wx + 1.0F, wy + maxY, wz + 1.0F,
                    icon, rgb, baseShade, cornerAo, cornerBc, cornerSc, mat);
        }
    }

    static void buildCross(MeshBuilder.SubchunkSnapshot snap, Block block, int meta,
            int px, int py, int pz, float wx, float wy, float wz, MeshBuilder.IntList out) {
        Icon icon = getSafeIcon(block, 0, meta);
        if (icon == null) return;
        AnimatedTexTracker.markVisible(icon);
        int tint = getBlockTint(snap, block, block.blockID, px, pz);
        int r = (tint >> 16) & 0xFF, g = (tint >> 8) & 0xFF, b = tint & 0xFF;
        int bc = ChunkVertexFormat.lightToCoord(snap.getBlockLight(px, py, pz));
        int sc = ChunkVertexFormat.lightToCoord(snap.getSkyLight(px, py, pz));
        float u0 = icon.getMinU(), u1 = icon.getMaxU(), v0 = icon.getMinV(), v1 = icon.getMaxV();
        float x0 = wx + 0.15F, x1 = wx + 0.85F, z0 = wz + 0.15F, z1 = wz + 0.85F, y1 = wy + 1.0F;
        int mat = materialCode(block.blockID);

        emitQuadFlat(out, x0, wy, z0, u0, v1, x0, y1, z0, u0, v0, x1, y1, z1, u1, v0, x1, wy, z1, u1, v1, r, g, b, 255, bc, sc, mat);
        emitQuadFlat(out, x1, wy, z1, u0, v1, x1, y1, z1, u0, v0, x0, y1, z0, u1, v0, x0, wy, z0, u1, v1, r, g, b, 255, bc, sc, mat);
        emitQuadFlat(out, x0, wy, z1, u0, v1, x0, y1, z1, u0, v0, x1, y1, z0, u1, v0, x1, wy, z0, u1, v1, r, g, b, 255, bc, sc, mat);
        emitQuadFlat(out, x1, wy, z0, u0, v1, x1, y1, z0, u0, v0, x0, y1, z1, u1, v0, x0, wy, z1, u1, v1, r, g, b, 255, bc, sc, mat);
    }

    /** Portal do Nether: placa de 0.25 como o vanilla (fina em x sem vizinho portal em x), no passe translucido. */
    static void buildPortal(MeshBuilder.SubchunkSnapshot snap, Block block, int id,
            int px, int py, int pz, float wx, float wy, float wz, MeshBuilder.IntList out) {
        Icon icon = getSafeIcon(block, 0, 0);
        if (icon == null) return;
        AnimatedTexTracker.markVisible(icon);
        boolean thinX = snap.getId(px - 1, py, pz) != id && snap.getId(px + 1, py, pz) != id;
        float x0 = wx, x1 = wx + 1.0F, z0 = wz, z1 = wz + 1.0F;
        if (thinX) { x0 = wx + 0.375F; x1 = wx + 0.625F; } else { z0 = wz + 0.375F; z1 = wz + 0.625F; }
        int bc = ChunkVertexFormat.lightToCoord(snap.getBlockLight(px, py, pz));
        int sc = ChunkVertexFormat.lightToCoord(snap.getSkyLight(px, py, pz));
        float[] ao = { 1.0F, 1.0F, 1.0F, 1.0F };
        int[] cbc = { bc, bc, bc, bc }, csc = { sc, sc, sc, sc };
        for (int face = 0; face < 6; face++) {
            boolean big = thinX ? face >= 4 : (face == 2 || face == 3);
            if (!big) {
                int nx = px + DX[face], ny = py + DY[face], nz = pz + DZ[face];
                if (snap.getId(nx, ny, nz) == id || snap.isOpaque(nx, ny, nz)) continue;
            }
            emitBoxFaceSmooth(out, face, x0, wy, z0, x1, wy + 1.0F, z1, icon, 0xFFFFFF, FACE_SHADE[face], ao, cbc, csc, 62);
        }
    }

    static void buildLiquid(MeshBuilder.SubchunkSnapshot snap, Block block, int id,
            int px, int py, int pz, float wx, float wy, float wz, MeshBuilder.IntList out) {
        boolean sameAbove = isSameLiquid(id, snap.getId(px, py + 1, pz));
        float h00 = sameAbove ? 1.0F : getLiquidCornerHeight(snap, id, px, py, pz);
        float h01 = sameAbove ? 1.0F : getLiquidCornerHeight(snap, id, px, py, pz + 1);
        float h11 = sameAbove ? 1.0F : getLiquidCornerHeight(snap, id, px + 1, py, pz + 1);
        float h10 = sameAbove ? 1.0F : getLiquidCornerHeight(snap, id, px + 1, py, pz);

        boolean isWater = id == Block.waterStill.blockID || id == Block.waterMoving.blockID;
        int matFlag = isWater ? 255 : materialCode(id);
        int tint = isWater ? snap.waterColors[pz * 18 + px] : 0xFFFFFF;
        int br = (tint >> 16) & 0xFF, bg = (tint >> 8) & 0xFF, bb = tint & 0xFF;

        for (int face = 0; face < 6; face++) {
            int nx = px + DX[face], ny = py + DY[face], nz = pz + DZ[face];
            int nid = snap.getId(nx, ny, nz);
            if (isSameLiquid(id, nid) || snap.isOpaque(nx, ny, nz)) continue;
            Icon icon = getSafeIcon(block, face, 0);
            if (icon == null) continue;
            AnimatedTexTracker.markVisible(icon);

            float shade = FACE_SHADE[face];
            int r = clampByte(br * shade), g = clampByte(bg * shade), b = clampByte(bb * shade);
            int[] cbc = new int[4], csc = new int[4];
            for (int v = 0; v < 4; v++) {
                cbc[v] = ChunkVertexFormat.lightToCoord(liquidCornerLight(snap, px, py, pz, face, LIQ_CORNERS[face][v], false));
                csc[v] = ChunkVertexFormat.lightToCoord(liquidCornerLight(snap, px, py, pz, face, LIQ_CORNERS[face][v], true));
            }
            float u0 = icon.getMinU(), u1 = icon.getMaxU(), v0 = icon.getMinV(), v1 = icon.getMaxV();
            float x0 = wx, x1 = wx + 1.0F, z0 = wz, z1 = wz + 1.0F;

            switch (face) {
                case 0: emitQuadLit(out, x0, wy, z1, u0, v1, x0, wy, z0, u0, v0, x1, wy, z0, u1, v0, x1, wy, z1, u1, v1, r, g, b, cbc, csc, matFlag); break;
                case 1: emitQuadLit(out, x0, wy + h00, z0, u0, v0, x0, wy + h01, z1, u0, v1, x1, wy + h11, z1, u1, v1, x1, wy + h10, z0, u1, v0, r, g, b, cbc, csc, matFlag); break;
                case 2: emitQuadLit(out, x1, wy, z0, u0, v1, x0, wy, z0, u1, v1, x0, wy + h00, z0, u1, v0, x1, wy + h10, z0, u0, v0, r, g, b, cbc, csc, matFlag); break;
                case 3: emitQuadLit(out, x0, wy, z1, u0, v1, x1, wy, z1, u1, v1, x1, wy + h11, z1, u1, v0, x0, wy + h01, z1, u0, v0, r, g, b, cbc, csc, matFlag); break;
                case 4: emitQuadLit(out, x0, wy, z0, u0, v1, x0, wy, z1, u1, v1, x0, wy + h01, z1, u1, v0, x0, wy + h00, z0, u0, v0, r, g, b, cbc, csc, matFlag); break;
                case 5: emitQuadLit(out, x1, wy, z1, u0, v1, x1, wy, z0, u1, v1, x1, wy + h10, z0, u1, v0, x1, wy + h11, z1, u0, v0, r, g, b, cbc, csc, matFlag); break;
            }
        }
    }

    // Canto de cada vertice das faces do liquido (bits x | y << 1 | z << 2), na ordem de emissao do buildLiquid.
    private static final int[][] LIQ_CORNERS = {
            { 4, 0, 1, 5 }, { 2, 6, 7, 3 }, { 1, 0, 2, 3 }, { 4, 5, 7, 6 }, { 0, 4, 6, 2 }, { 5, 1, 3, 7 } };

    /**
     * Luz suave de um canto do liquido: media das 4 celulas que tocam o canto (por celula, o maximo entre a camada da
     * face e a do proprio liquido). Celulas opacas ficam fora da media; sem nenhuma, usa a luz flat da face.
     */
    private static float liquidCornerLight(MeshBuilder.SubchunkSnapshot snap, int px, int py, int pz,
            int face, int corner, boolean sky) {
        int fx = DX[face], fy = DY[face], fz = DZ[face];
        int ax = (corner & 1), ay = (corner >> 1) & 1, az = (corner >> 2) & 1;
        int sum = 0, n = 0;
        for (int dx = fx != 0 ? 0 : ax - 1; dx <= (fx != 0 ? 0 : ax); dx++) {
            for (int dy = fy != 0 ? 0 : ay - 1; dy <= (fy != 0 ? 0 : ay); dy++) {
                for (int dz = fz != 0 ? 0 : az - 1; dz <= (fz != 0 ? 0 : az); dz++) {
                    int cx = px + dx, cy = py + dy, cz = pz + dz;
                    int best = -1;
                    if (!snap.isOpaque(cx + fx, cy + fy, cz + fz)) best = light(snap, cx + fx, cy + fy, cz + fz, sky);
                    if (!snap.isOpaque(cx, cy, cz)) best = Math.max(best, light(snap, cx, cy, cz, sky));
                    if (best >= 0) { sum += best; n++; }
                }
            }
        }
        if (n > 0) return sum / (float) n;
        return Math.max(light(snap, px, py, pz, sky), light(snap, px + fx, py + fy, pz + fz, sky));
    }

    private static int light(MeshBuilder.SubchunkSnapshot snap, int x, int y, int z, boolean sky) {
        return sky ? snap.getSkyLight(x, y, z) : snap.getBlockLight(x, y, z);
    }

    private static void emitQuadLit(MeshBuilder.IntList out,
            float x0, float y0, float z0, float u0, float v0, float x1, float y1, float z1, float u1, float v1,
            float x2, float y2, float z2, float u2, float v2, float x3, float y3, float z3, float u3, float v3,
            int r, int g, int b, int[] bc, int[] sc, int matFlag) {
        int base = out.alloc(6 * ChunkVertexFormat.INTS_PER_VERTEX);
        int[] arr = out.data;
        ChunkVertexFormat.writeVertex(arr, base,      x0, y0, z0, u0, v0, r, g, b, 255, bc[0], sc[0], matFlag);
        ChunkVertexFormat.writeVertex(arr, base + 6,  x1, y1, z1, u1, v1, r, g, b, 255, bc[1], sc[1], matFlag);
        ChunkVertexFormat.writeVertex(arr, base + 12, x2, y2, z2, u2, v2, r, g, b, 255, bc[2], sc[2], matFlag);
        ChunkVertexFormat.writeVertex(arr, base + 18, x0, y0, z0, u0, v0, r, g, b, 255, bc[0], sc[0], matFlag);
        ChunkVertexFormat.writeVertex(arr, base + 24, x2, y2, z2, u2, v2, r, g, b, 255, bc[2], sc[2], matFlag);
        ChunkVertexFormat.writeVertex(arr, base + 30, x3, y3, z3, u3, v3, r, g, b, 255, bc[3], sc[3], matFlag);
    }

    private static float getLiquidCornerHeight(MeshBuilder.SubchunkSnapshot snap, int id, int cx, int py, int cz) {
        int count = 0;
        float sumPct = 0.0F;
        for (int dz = -1; dz <= 0; dz++) {
            for (int dx = -1; dx <= 0; dx++) {
                int x = clamp18(cx + dx), z = clamp18(cz + dz);
                if (py + 1 < 18 && isSameLiquid(id, snap.getId(x, py + 1, z))) return 1.0F;
                int nid = snap.getId(x, py, z);
                if (isSameLiquid(id, nid)) {
                    int m = snap.getMeta(x, py, z);
                    if (m >= 8 || m == 0) { sumPct += (1.0F / 9.0F) * 10.0F; count += 10; }
                    else { sumPct += ((m + 1) / 9.0F); count++; }
                } else if (!snap.isOpaque(x, py, z)) { sumPct += 1.0F; count++; }
            }
        }
        return count == 0 ? 1.0F : (1.0F - (sumPct / (float) count));
    }

    private static boolean isSameLiquid(int a, int b) {
        if (a == b) return true;
        if ((a == Block.waterStill.blockID || a == Block.waterMoving.blockID)
                && (b == Block.waterStill.blockID || b == Block.waterMoving.blockID)) return true;
        return (a == Block.lavaStill.blockID || a == Block.lavaMoving.blockID)
                && (b == Block.lavaStill.blockID || b == Block.lavaMoving.blockID);
    }

    private static void emitQuadFlat(MeshBuilder.IntList out,
            float x0, float y0, float z0, float u0, float v0, float x1, float y1, float z1, float u1, float v1,
            float x2, float y2, float z2, float u2, float v2, float x3, float y3, float z3, float u3, float v3,
            int r, int g, int b, int a, int bc, int sc, int matFlag) {
        int base = out.alloc(6 * ChunkVertexFormat.INTS_PER_VERTEX);
        int[] arr = out.data;
        ChunkVertexFormat.writeVertex(arr, base,      x0, y0, z0, u0, v0, r, g, b, a, bc, sc, matFlag);
        ChunkVertexFormat.writeVertex(arr, base + 6,  x1, y1, z1, u1, v1, r, g, b, a, bc, sc, matFlag);
        ChunkVertexFormat.writeVertex(arr, base + 12, x2, y2, z2, u2, v2, r, g, b, a, bc, sc, matFlag);
        ChunkVertexFormat.writeVertex(arr, base + 18, x0, y0, z0, u0, v0, r, g, b, a, bc, sc, matFlag);
        ChunkVertexFormat.writeVertex(arr, base + 24, x2, y2, z2, u2, v2, r, g, b, a, bc, sc, matFlag);
        ChunkVertexFormat.writeVertex(arr, base + 30, x3, y3, z3, u3, v3, r, g, b, a, bc, sc, matFlag);
    }

    private static int getBlockTint(MeshBuilder.SubchunkSnapshot snap, Block block, int id, int px, int pz) {
        int idx = pz * 18 + px;
        if (id == Block.grass.blockID || id == Block.tallGrass.blockID || id == Block.vine.blockID) return snap.grassColors[idx];
        if (id == Block.leaves.blockID) return snap.foliageColors[idx];
        return block.getBlockColor();
    }

    private static Icon getSafeIcon(Block block, int side, int meta) {
        try { return block.getIcon(side, meta); } catch (Throwable ignored) { return null; }
    }

    private static int clamp18(int v) { return v < 0 ? 0 : (v > 17 ? 17 : v); }
    private static int clampByte(float v) { int i = (int) (v + 0.5F); return i < 0 ? 0 : (i > 255 ? 255 : i); }

    private static void emitBoxFaceSmooth(MeshBuilder.IntList out, int face,
            float x0, float y0, float z0, float x1, float y1, float z1,
            Icon icon, int rgb, float baseShade, float[] ao, int[] bc, int[] sc, int mat) {
        float u0 = icon.getMinU(), u1 = icon.getMaxU(), v0 = icon.getMinV(), v1 = icon.getMaxV();
        if (face >= 2) {
            float by = (float) Math.floor(y0);
            float fy0 = y0 - by, fy1 = y1 - by;
            if (fy0 > 0.0F || fy1 < 1.0F) {
                v0 = icon.getInterpolatedV(16.0D - fy1 * 16.0D);
                v1 = icon.getInterpolatedV(16.0D - fy0 * 16.0D);
            }
        }
        float vx0 = 0, vy0 = 0, vz0 = 0, vu0 = 0, vv0 = 0, vx1 = 0, vy1 = 0, vz1 = 0, vu1 = 0, vv1 = 0;
        float vx2 = 0, vy2 = 0, vz2 = 0, vu2 = 0, vv2 = 0, vx3 = 0, vy3 = 0, vz3 = 0, vu3 = 0, vv3 = 0;
        switch (face) {
            case 0: vx0=x0; vy0=y0; vz0=z1; vu0=u0; vv0=v1; vx1=x0; vy1=y0; vz1=z0; vu1=u0; vv1=v0; vx2=x1; vy2=y0; vz2=z0; vu2=u1; vv2=v0; vx3=x1; vy3=y0; vz3=z1; vu3=u1; vv3=v1; break;
            case 1: vx0=x0; vy0=y1; vz0=z0; vu0=u0; vv0=v0; vx1=x0; vy1=y1; vz1=z1; vu1=u0; vv1=v1; vx2=x1; vy2=y1; vz2=z1; vu2=u1; vv2=v1; vx3=x1; vy3=y1; vz3=z0; vu3=u1; vv3=v0; break;
            case 2: vx0=x1; vy0=y0; vz0=z0; vu0=u0; vv0=v1; vx1=x0; vy1=y0; vz1=z0; vu1=u1; vv1=v1; vx2=x0; vy2=y1; vz2=z0; vu2=u1; vv2=v0; vx3=x1; vy3=y1; vz3=z0; vu3=u0; vv3=v0; break;
            case 3: vx0=x0; vy0=y0; vz0=z1; vu0=u0; vv0=v1; vx1=x1; vy1=y0; vz1=z1; vu1=u1; vv1=v1; vx2=x1; vy2=y1; vz2=z1; vu2=u1; vv2=v0; vx3=x0; vy3=y1; vz3=z1; vu3=u0; vv3=v0; break;
            case 4: vx0=x0; vy0=y0; vz0=z0; vu0=u0; vv0=v1; vx1=x0; vy1=y0; vz1=z1; vu1=u1; vv1=v1; vx2=x0; vy2=y1; vz2=z1; vu2=u1; vv2=v0; vx3=x0; vy3=y1; vz3=z0; vu3=u0; vv3=v0; break;
            case 5: vx0=x1; vy0=y0; vz0=z1; vu0=u0; vv0=v1; vx1=x1; vy1=y0; vz1=z0; vu1=u1; vv1=v1; vx2=x1; vy2=y1; vz2=z0; vu2=u1; vv2=v0; vx3=x1; vy3=y1; vz3=z1; vu3=u0; vv3=v0; break;
        }
        int br = (rgb >> 16) & 0xFF, bg = (rgb >> 8) & 0xFF, bb = rgb & 0xFF;
        float s0 = baseShade * ao[0], s1 = baseShade * ao[1], s2 = baseShade * ao[2], s3 = baseShade * ao[3];
        int a0 = 255, a1 = 255, a2 = 255, a3 = 255;
        if (mat == MAT_GRASS_SIDE) {
            a0 = clampByte(255.0F * s0); a1 = clampByte(255.0F * s1); a2 = clampByte(255.0F * s2); a3 = clampByte(255.0F * s3);
            s0 = s1 = s2 = s3 = 1.0F;
        }
        int r0 = clampByte(br * s0), g0 = clampByte(bg * s0), b0 = clampByte(bb * s0);
        int r1 = clampByte(br * s1), g1 = clampByte(bg * s1), b1 = clampByte(bb * s1);
        int r2 = clampByte(br * s2), g2 = clampByte(bg * s2), b2 = clampByte(bb * s2);
        int r3 = clampByte(br * s3), g3 = clampByte(bg * s3), b3 = clampByte(bb * s3);

        float b02 = ao[0] * (bc[0] + sc[0]) + ao[2] * (bc[2] + sc[2]);
        float b13 = ao[1] * (bc[1] + sc[1]) + ao[3] * (bc[3] + sc[3]);
        int base = out.alloc(6 * ChunkVertexFormat.INTS_PER_VERTEX);
        int[] arr = out.data;
        if (b02 >= b13) {
            ChunkVertexFormat.writeVertex(arr, base,      vx0, vy0, vz0, vu0, vv0, r0, g0, b0, a0, bc[0], sc[0], mat);
            ChunkVertexFormat.writeVertex(arr, base + 6,  vx1, vy1, vz1, vu1, vv1, r1, g1, b1, a1, bc[1], sc[1], mat);
            ChunkVertexFormat.writeVertex(arr, base + 12, vx2, vy2, vz2, vu2, vv2, r2, g2, b2, a2, bc[2], sc[2], mat);
            ChunkVertexFormat.writeVertex(arr, base + 18, vx0, vy0, vz0, vu0, vv0, r0, g0, b0, a0, bc[0], sc[0], mat);
            ChunkVertexFormat.writeVertex(arr, base + 24, vx2, vy2, vz2, vu2, vv2, r2, g2, b2, a2, bc[2], sc[2], mat);
            ChunkVertexFormat.writeVertex(arr, base + 30, vx3, vy3, vz3, vu3, vv3, r3, g3, b3, a3, bc[3], sc[3], mat);
        } else {
            ChunkVertexFormat.writeVertex(arr, base,      vx1, vy1, vz1, vu1, vv1, r1, g1, b1, a1, bc[1], sc[1], mat);
            ChunkVertexFormat.writeVertex(arr, base + 6,  vx2, vy2, vz2, vu2, vv2, r2, g2, b2, a2, bc[2], sc[2], mat);
            ChunkVertexFormat.writeVertex(arr, base + 12, vx3, vy3, vz3, vu3, vv3, r3, g3, b3, a3, bc[3], sc[3], mat);
            ChunkVertexFormat.writeVertex(arr, base + 18, vx1, vy1, vz1, vu1, vv1, r1, g1, b1, a1, bc[1], sc[1], mat);
            ChunkVertexFormat.writeVertex(arr, base + 24, vx3, vy3, vz3, vu3, vv3, r3, g3, b3, a3, bc[3], sc[3], mat);
            ChunkVertexFormat.writeVertex(arr, base + 30, vx0, vy0, vz0, vu0, vv0, r0, g0, b0, a0, bc[0], sc[0], mat);
        }
    }
}