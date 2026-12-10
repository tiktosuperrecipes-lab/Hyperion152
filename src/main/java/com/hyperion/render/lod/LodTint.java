package com.hyperion.render.lod;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.Vec3Pool;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.biome.BiomeGenBase;
import net.minecraftforge.common.ForgeDirection;

/**
 * Tinta que o bloco aplica sobre a textura (folhas e gramas de mods costumam ter textura cinza). Perguntada ao proprio
 * bloco num mundo minimo, com um unico bloco e bioma, e guardada por bloco, meta e bioma.
 */
final class LodTint implements IBlockAccess {

    private static final Map<Integer, Integer> CACHE = new ConcurrentHashMap<Integer, Integer>();

    private final int id, meta;
    private final BiomeGenBase biome;

    private LodTint(int id, int meta, BiomeGenBase biome) {
        this.id = id;
        this.meta = meta;
        this.biome = biome;
    }

    static int of(Block block, int id, int meta, BiomeGenBase biome) {
        BiomeGenBase b = biome != null ? biome : BiomeGenBase.plains;
        Integer key = Integer.valueOf((id << 12) | ((meta & 15) << 8) | (b.biomeID & 0xFF));
        Integer cached = CACHE.get(key);
        if (cached != null) return cached.intValue();
        int tint;
        try {
            tint = block.colorMultiplier(new LodTint(id, meta, b), 0, 64, 0);
        } catch (Throwable t) {
            try {
                tint = block.getRenderColor(meta);
            } catch (Throwable t2) {
                tint = 0xFFFFFF;
            }
        }
        tint &= 0xFFFFFF;
        CACHE.put(key, Integer.valueOf(tint));
        return tint;
    }

    private boolean here(int x, int y, int z) { return x == 0 && y == 64 && z == 0; }

    @Override public int getBlockId(int x, int y, int z) { return here(x, y, z) ? id : 0; }
    @Override public int getBlockMetadata(int x, int y, int z) { return here(x, y, z) ? meta : 0; }
    @Override public Material getBlockMaterial(int x, int y, int z) {
        return here(x, y, z) ? Block.blocksList[id].blockMaterial : Material.air;
    }
    @Override public BiomeGenBase getBiomeGenForCoords(int x, int z) { return biome; }
    @Override public TileEntity getBlockTileEntity(int x, int y, int z) { return null; }
    @Override public int getLightBrightnessForSkyBlocks(int x, int y, int z, int min) { return 15 << 20; }
    @Override public float getBrightness(int x, int y, int z, int min) { return 1.0F; }
    @Override public float getLightBrightness(int x, int y, int z) { return 1.0F; }
    @Override public boolean isBlockOpaqueCube(int x, int y, int z) { return false; }
    @Override public boolean isBlockNormalCube(int x, int y, int z) { return false; }
    @Override public boolean isAirBlock(int x, int y, int z) { return !here(x, y, z); }
    @Override public int getHeight() { return 256; }
    @Override public boolean extendedLevelsInChunkCache() { return false; }
    @Override public boolean doesBlockHaveSolidTopSurface(int x, int y, int z) { return false; }
    @Override public Vec3Pool getWorldVec3Pool() { return new Vec3Pool(300, 2000); }
    @Override public int isBlockProvidingPowerTo(int x, int y, int z, int side) { return 0; }
    @Override public boolean isBlockSolidOnSide(int x, int y, int z, ForgeDirection side, boolean def) { return def; }
}
