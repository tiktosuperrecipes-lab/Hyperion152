package com.hyperion.render.lod;

import java.util.Collections;
import java.util.List;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EnumCreatureType;
import net.minecraft.profiler.Profiler;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.IProgressUpdate;
import net.minecraft.world.ChunkPosition;
import net.minecraft.world.World;
import net.minecraft.world.WorldProvider;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.biome.BiomeGenBase;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.EmptyChunk;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.SaveHandlerMP;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.common.DimensionManager;

/**
 * Mundo falso, so em memoria, com a seed e o tipo do mundo real: da ao gerador de terreno um WorldProvider e um
 * WorldChunkManager proprios, sem tocar no mundo do servidor nem no disco. Nao e registrado em lugar nenhum.
 */
final class LodGenWorld extends World {

    /** Blocos visiveis neste mundo enquanto as arvores sao plantadas; null = so ar. */
    LodCanvas canvas;

    private LodGenWorld(WorldServer real, WorldProvider provider) {
        super(new SaveHandlerMP(), "HyperionLodGen", provider, settingsOf(real.getWorldInfo(), real.getSeed()),
                new Profiler(), real.getWorldLogAgent());
        int dim = provider.dimensionId;
        provider.registerWorld(this);
        provider.dimensionId = dim;
        this.chunkProvider = createChunkProvider();
    }

    /** Chamar na thread do servidor: os mods recebem aqui os eventos de criacao de biomas e geradores. */
    static LodGenWorld create(WorldServer real) {
        return new LodGenWorld(real, DimensionManager.createProviderFor(real.provider.dimensionId));
    }

    private static WorldSettings settingsOf(WorldInfo info, long seed) {
        return new WorldSettings(seed, info.getGameType(), info.isMapFeaturesEnabled(),
                info.isHardcoreModeEnabled(), info.getTerrainType()).func_82750_a(info.getGeneratorOptions());
    }

    @Override protected IChunkProvider createChunkProvider() { return new Empty(); }
    @Override public Entity getEntityByID(int id) { return null; }

    // Acesso a blocos direto no canvas: sem chunks, luz, avisos a vizinhos nem entidades.

    @Override public int getBlockId(int x, int y, int z) { return canvas == null ? 0 : canvas.get(x, y, z) >> 4; }
    @Override public int getBlockMetadata(int x, int y, int z) { return canvas == null ? 0 : canvas.get(x, y, z) & 15; }
    @Override public int getHeightValue(int x, int z) { return canvas == null ? 0 : canvas.heightValue(x, z); }
    @Override public int getTopSolidOrLiquidBlock(int x, int z) { return getHeightValue(x, z); }
    @Override public boolean blockExists(int x, int y, int z) { return canvas != null && canvas.contains(x, y, z); }
    @Override public TileEntity getBlockTileEntity(int x, int y, int z) { return null; }
    @Override public void setBlockTileEntity(int x, int y, int z, TileEntity te) { }
    @Override public boolean spawnEntityInWorld(Entity e) { return false; }

    @Override public boolean setBlock(int x, int y, int z, int id, int meta, int flags) {
        return canvas != null && canvas.set(x, y, z, id, meta);
    }

    @Override public boolean setBlockMetadataWithNotify(int x, int y, int z, int meta, int flags) {
        return setBlock(x, y, z, getBlockId(x, y, z), meta, flags);
    }

    @Override public BiomeGenBase getBiomeGenForCoordsBody(int x, int z) {
        return provider.worldChunkMgr.getBiomeGenAt(x, z);
    }

    /** Nenhum chunk existe: consultas de blocos devolvem ar. */
    private final class Empty implements IChunkProvider {
        @Override public boolean chunkExists(int x, int z) { return false; }
        @Override public Chunk provideChunk(int x, int z) { return new EmptyChunk(LodGenWorld.this, x, z); }
        @Override public Chunk loadChunk(int x, int z) { return provideChunk(x, z); }
        @Override public void populate(IChunkProvider p, int x, int z) { }
        @Override public boolean saveChunks(boolean all, IProgressUpdate p) { return true; }
        @Override public boolean unloadQueuedChunks() { return false; }
        @Override public boolean canSave() { return false; }
        @Override public String makeString() { return "HyperionLodGen"; }
        @Override public List getPossibleCreatures(EnumCreatureType t, int x, int y, int z) { return Collections.EMPTY_LIST; }
        @Override public ChunkPosition findClosestStructure(World w, String s, int x, int y, int z) { return null; }
        @Override public int getLoadedChunkCount() { return 0; }
        @Override public void recreateStructures(int x, int z) { }
        @Override public void func_104112_b() { }
    }
}
