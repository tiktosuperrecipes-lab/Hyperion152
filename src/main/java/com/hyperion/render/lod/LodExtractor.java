package com.hyperion.render.lod;

import java.nio.IntBuffer;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.block.Block;
import net.minecraft.block.BlockHalfSlab;
import net.minecraft.block.BlockStairs;
import net.minecraft.block.material.MapColor;
import net.minecraft.block.material.Material;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Icon;
import net.minecraft.world.World;
import net.minecraft.world.biome.BiomeGenBase;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;

public final class LodExtractor {

    private static final Map<Integer, Integer> BLOCK_COLOR_CACHE = new HashMap<Integer, Integer>();
    private static volatile int[] atlasPixels = null;
    private static volatile int atlasW = 0;
    private static volatile int atlasH = 0;

    private LodExtractor() {
    }

    public static void invalidateAtlasCache() {
        atlasPixels = null;
        atlasW = 0;
        atlasH = 0;
        BLOCK_COLOR_CACHE.clear();
    }

    public static boolean ensureAtlasCache(Minecraft mc) {
        if (atlasPixels != null) {
            return true;
        }
        if (mc == null || mc.renderEngine == null) {
            return false;
        }
        int prevAlign = GL11.glGetInteger(GL11.GL_PACK_ALIGNMENT);
        try {
            GL13.glActiveTexture(GL13.GL_TEXTURE0);
            mc.renderEngine.bindTexture("/terrain.png");
            int w = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_WIDTH);
            int h = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_HEIGHT);
            if (w > 0 && h > 0 && w <= 4096 && h <= 4096) {
                GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 4);
                IntBuffer buf = BufferUtils.createIntBuffer(w * h);
                GL11.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL12.GL_BGRA, GL11.GL_UNSIGNED_BYTE, buf);
                int[] pixels = new int[w * h];
                buf.get(pixels);

                boolean hasOpaque = false;
                for (int i = 0; i < pixels.length; i += 17) {
                    if (((pixels[i] >>> 24) & 0xFF) > 24) {
                        hasOpaque = true;
                        break;
                    }
                }
                if (hasOpaque) {
                    atlasW = w;
                    atlasH = h;
                    atlasPixels = pixels;
                    BLOCK_COLOR_CACHE.clear();
                    return true;
                }
            }
        } catch (Throwable ignored) {
        } finally {
            GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, prevAlign);
        }
        return false;
    }

    public static LodColumnData extractFromChunk(World world, Chunk chunk) {
        if (world == null || chunk == null) {
            return null;
        }
        ExtendedBlockStorage[] storages = chunk.getBlockStorageArray();
        int topSection = 15;
        while (topSection >= 0 && (storages[topSection] == null || storages[topSection].isEmpty())) {
            topSection--;
        }
        if (topSection < 0) {
            return null;
        }

        LodColumnData data = new LodColumnData(chunk.xPosition, chunk.zPosition);
        byte[] biomeArray = chunk.getBiomeArray();
        int baseX = chunk.xPosition << 4;
        int baseZ = chunk.zPosition << 4;
        int maxScanY = Math.min(255, (topSection << 4) + 15);
        boolean anySolid = false;
        ChunkSource src = new ChunkSource(storages);

        for (int lz = 0; lz < 16; lz++) {
            int wz = baseZ + lz;
            for (int lx = 0; lx < 16; lx++) {
                src.biome = resolveBiomeFast(world, biomeArray, (lz << 4) | lx, baseX + lx, wz);
                if (LodColumnScanner.scan(src, lx, lz, maxScanY, data)) anySolid = true;
            }
        }
        return anySolid ? data : null;
    }

    /** Blocos de um chunk carregado; a cor usa o bioma da coluna atual. */
    private static final class ChunkSource implements LodColumnScanner.Source {
        private final ExtendedBlockStorage[] st;
        BiomeGenBase biome;

        ChunkSource(ExtendedBlockStorage[] st) { this.st = st; }

        private ExtendedBlockStorage at(int y) {
            return (y < 0 || y > 255) ? null : st[y >> 4];
        }

        @Override public boolean sectionEmpty(int sy) { return st[sy] == null || st[sy].isEmpty(); }

        @Override public int id(int lx, int y, int lz) {
            ExtendedBlockStorage e = at(y);
            return e == null ? 0 : e.getExtBlockID(lx, y & 15, lz);
        }

        @Override public int meta(int lx, int y, int lz) {
            ExtendedBlockStorage e = at(y);
            return e == null ? 0 : e.getExtBlockMetadata(lx, y & 15, lz);
        }

        @Override public int sky(int lx, int y, int lz) {
            ExtendedBlockStorage e = at(y);
            return e == null ? 15 : e.getExtSkylightValue(lx, y & 15, lz);
        }

        @Override public int color(Block block, int id, int meta) {
            return resolveBlockColor(block, id, meta, biome);
        }
    }

    private static boolean[] ignored;

    /** Blocos que o LOD trata como ar: plantas/decoracao e tudo que e vazado ou transparente (vidro, grade, cerca). */
    public static boolean isIgnoredSurfaceBlock(int id) {
        boolean[] t = ignored;
        if (t == null) {
            t = new boolean[Block.blocksList.length];
            Block[] list = { Block.tallGrass, Block.plantYellow, Block.plantRed, Block.deadBush, Block.torchWood,
                    Block.redstoneWire, Block.sapling, Block.reed, Block.waterlily, Block.mushroomBrown,
                    Block.mushroomRed, Block.vine,
                    Block.glass, Block.thinGlass, Block.fenceIron, Block.fence, Block.netherFence, Block.fenceGate,
                    Block.ladder, Block.signPost, Block.signWall, Block.rail, Block.railPowered, Block.railDetector,
                    Block.railActivator, Block.lever, Block.stoneButton, Block.woodenButton, Block.pressurePlateStone,
                    Block.pressurePlatePlanks, Block.pressurePlateGold, Block.pressurePlateIron,
                    Block.torchRedstoneIdle, Block.torchRedstoneActive, Block.tripWire, Block.tripWireSource,
                    Block.web, Block.flowerPot, Block.skull };
            for (Block b : list) if (b != null) t[b.blockID] = true;
            for (int i = 1; i < t.length; i++) {
                Block b = Block.blocksList[i];
                if (b != null && !t[i] && isSeeThrough(b)) t[i] = true;
                else if (b != null && !t[i] && !opaque(b)) {
                    System.out.println("[Hyperion LOD] nao-opaco mantido solido: id=" + i + " " + b.getUnlocalizedName()
                            + " " + b.getClass().getSimpleName());
                }
            }
            ignored = t;
        }
        return id > 0 && id < t.length && t[id];
    }

    private static boolean opaque(Block b) {
        try {
            return b.isOpaqueCube();
        } catch (Throwable e) {
            return true;
        }
    }

    /** Regra generica (inclui blocos de mod): vidro, translucidos e modelos vazados nao cubicos. */
    private static boolean isSeeThrough(Block b) {
        try {
            if (b.isOpaqueCube()) return false;
            Material m = b.blockMaterial;
            if (m == Material.water || m == Material.lava || m == Material.leaves || m == Material.ice
                    || m == Material.snow || m == Material.craftedSnow) return false;
            if (b instanceof BlockHalfSlab || b instanceof BlockStairs) return false;
            if (m == Material.glass || b.getRenderBlockPass() == 1) return true;
            switch (b.getRenderType()) {
                // cubo, fluido, escada, cacto, cama, pistao, bau, caldeirao, portal do end, ovo, tronco, muro, bigorna, quartzo
                case 0: case 4: case 10: case 13: case 14: case 16: case 17: case 22: case 24: case 26: case 27:
                case 31: case 32: case 35: case 39:
                    return false;
                default:
                    return true; // cercas, paineis, cabos, TESR (-1) e modelos de mod
            }
        } catch (Throwable e) {
            return false;
        }
    }

    public static int getColorForIdMeta(int id, int meta) {
        if (id <= 0 || id >= Block.blocksList.length) {
            return paletteColor(id, meta);
        }
        Block block = Block.blocksList[id];
        if (block == null) {
            return paletteColor(id, meta);
        }
        return resolveBlockColor(block, id, meta, null);
    }

    private static BiomeGenBase resolveBiomeFast(World world, byte[] biomeArray, int idx, int wx, int wz) {
        if (biomeArray != null) {
            int bId = biomeArray[idx] & 0xFF;
            if (bId < BiomeGenBase.biomeList.length) {
                BiomeGenBase b = BiomeGenBase.biomeList[bId];
                if (b != null) return b;
            }
        }
        return world.getBiomeGenForCoords(wx, wz);
    }

    private static int resolveBlockColor(Block block, int id, int meta, BiomeGenBase biome) {
        if (id == Block.glass.blockID) {
            return 0xA8C8D4;
        }
        if (id == Block.ice.blockID) {
            return 0x8CB8E8;
        }
        int base = getCachedTextureColor(block, id, meta);
        if (id == Block.grass.blockID) {
            int gc = biome != null ? biome.getBiomeGrassColor() : 0x6BB34A;
            return darken(multiplyRgb(base, gc), 0.90F);
        }
        if (id == Block.leaves.blockID) {
            int sub = meta & 3;
            int fc;
            if (sub == 1) {
                fc = 0x619961;
            } else if (sub == 2) {
                fc = 0x80A755;
            } else {
                fc = biome != null ? biome.getBiomeFoliageColor() : 0x48B518;
            }
            return darken(multiplyRgb(base, fc), 0.78F);
        }
        if (id == Block.waterStill.blockID || id == Block.waterMoving.blockID) {
            int wc = biome != null ? biome.getWaterColorMultiplier() : 0xFFFFFF;
            return blendDeepWater(multiplyRgb(base, wc));
        }
        return base;
    }

    private static int blendDeepWater(int rgb) {
        int r = (((rgb >> 16) & 0xFF) * 6 + 0x26 * 4) / 10;
        int g = (((rgb >> 8) & 0xFF) * 6 + 0x4A * 4) / 10;
        int b = ((rgb & 0xFF) * 6 + 0x7A * 4) / 10;
        return (r << 16) | (g << 8) | b;
    }

    private static int getCachedTextureColor(Block block, int id, int meta) {
        Integer key = Integer.valueOf((id << 4) | (meta & 15));
        Integer cached = BLOCK_COLOR_CACHE.get(key);
        if (cached != null) {
            return cached.intValue();
        }
        int col = sampleIconFromAtlas(block, meta);
        if (col < 0) {
            col = paletteColor(id, meta);
            if (col < 0) {
                col = fallbackBlockColor(block, id);
            }
        }
        if (atlasPixels != null) {
            BLOCK_COLOR_CACHE.put(key, Integer.valueOf(col));
        }
        return col;
    }

    private static int sampleIconFromAtlas(Block block, int meta) {
        int[] pixels = atlasPixels;
        int w = atlasW;
        int h = atlasH;
        if (pixels == null || w <= 0 || h <= 0) {
            return -1;
        }
        try {
            Icon icon = block.getIcon(1, meta);
            if (icon == null) {
                icon = block.getIcon(0, meta);
            }
            if (icon == null) {
                return -1;
            }
            int x0 = clamp((int) Math.floor(icon.getMinU() * w), 0, w - 1);
            int x1 = clamp((int) Math.ceil(icon.getMaxU() * w), x0 + 1, w);
            int y0 = clamp((int) Math.floor(icon.getMinV() * h), 0, h - 1);
            int y1 = clamp((int) Math.ceil(icon.getMaxV() * h), y0 + 1, h);

            // Media em luz linear (como o Photon ilumina cada texel), devolvida em sRGB.
            float[] lin = linTable();
            double sr = 0.0, sg = 0.0, sb = 0.0;
            int count = 0;
            for (int y = y0; y < y1; y++) {
                int row = y * w;
                for (int x = x0; x < x1; x++) {
                    int argb = pixels[row + x];
                    int a = (argb >>> 24) & 0xFF;
                    if (a > 24) {
                        sr += lin[(argb >> 16) & 0xFF];
                        sg += lin[(argb >> 8) & 0xFF];
                        sb += lin[argb & 0xFF];
                        count++;
                    }
                }
            }
            if (count == 0) {
                return -1;
            }
            return (toSrgb(sr / count) << 16) | (toSrgb(sg / count) << 8) | toSrgb(sb / count);
        } catch (Throwable ignored) {
            return -1;
        }
    }

    private static float[] LIN;

    private static float[] linTable() {
        float[] t = LIN;
        if (t == null) {
            t = new float[256];
            for (int i = 0; i < 256; i++) t[i] = (float) Math.pow(i / 255.0, 2.2);
            LIN = t;
        }
        return t;
    }

    private static int toSrgb(double lin) {
        return clamp((int) Math.round(Math.pow(lin, 1.0 / 2.2) * 255.0), 0, 255);
    }

    private static int paletteColor(int id, int meta) {
        switch (id) {
            case 1: return 0x7A7A7A;
            case 2: return 0x4E7830;
            case 3: return 0x6A4C34;
            case 4: return 0x737373;
            case 5: return (meta & 3) == 1 ? 0x674C2F : ((meta & 3) == 2 ? 0xC4B47A : 0x9B7E4F);
            case 7: return 0x565656;
            case 8:
            case 9: return 0x2F5790;
            case 10:
            case 11: return 0xD85A18;
            case 12: return 0xDBCFA3;
            case 13: return 0x7A726D;
            case 17: return (meta & 3) == 1 ? 0x3B2A1A : ((meta & 3) == 2 ? 0xD5D3CC : 0x6A5334);
            case 18: return 0x2E5C18;
            case 20: return 0xA8C8D4;
            case 24: return 0xC4B982;
            case 35: return 0xE2E2E2;
            case 41: return 0xF4E06A;
            case 42: return 0xC8C8C8;
            case 43:
            case 44:
            case 98: return 0x7A7A7A;
            case 45: return 0x9A5B46;
            case 49: return 0x1E1B26;
            case 57: return 0x8FD8D0;
            case 78:
            case 80: return 0xECF0F3;
            case 79: return 0x8CB8E8;
            case 82: return 0x9FA5AF;
            case 87: return 0x6B342E;
            case 89: return 0xC7B07A;
            case 110: return 0x6F606D;
            case 121: return 0xDDDFA5;
            case 155: return 0xE2E5E9;
            default: return -1;
        }
    }

    private static int fallbackBlockColor(Block block, int id) {
        if (id == Block.grass.blockID || id == Block.leaves.blockID) return 0xDCDCDC;
        if (id == Block.waterStill.blockID || id == Block.waterMoving.blockID) return 0x325E99;
        if (block.blockMaterial != null && block.blockMaterial.materialMapColor != null) {
            MapColor mc = block.blockMaterial.materialMapColor;
            if (mc.colorValue > 0) return mc.colorValue;
        }
        return 0x888888;
    }

    private static int clamp(int v, int min, int max) {
        return v < min ? min : (v > max ? max : v);
    }

    private static int darken(int rgb, float f) {
        int r = (int) (((rgb >> 16) & 0xFF) * f);
        int g = (int) (((rgb >> 8) & 0xFF) * f);
        int b = (int) ((rgb & 0xFF) * f);
        return (r << 16) | (g << 8) | b;
    }

    private static int multiplyRgb(int a, int b) {
        if (b == 0xFFFFFF) return a;
        int r = (((a >> 16) & 0xFF) * ((b >> 16) & 0xFF)) / 255;
        int g = (((a >> 8) & 0xFF) * ((b >> 8) & 0xFF)) / 255;
        int bl = ((a & 0xFF) * (b & 0xFF)) / 255;
        return (r << 16) | (g << 8) | bl;
    }
}