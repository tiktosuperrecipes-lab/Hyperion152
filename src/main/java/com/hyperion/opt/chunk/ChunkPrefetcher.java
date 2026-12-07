package com.hyperion.opt.chunk;

import java.io.File;
import java.lang.reflect.Field;
import com.hyperion.core.HyperionConfig;
import net.minecraft.world.World;
import net.minecraft.world.chunk.storage.AnvilChunkLoader;
import net.minecraft.world.chunk.storage.IChunkLoader;
import net.minecraft.world.gen.ChunkProviderServer;

public final class ChunkPrefetcher {

    private static final int PREFETCH_RADIUS = 3;

    private static volatile Field loaderField;
    private static volatile Field worldField;
    private static volatile Field anvilDirField;
    private static volatile boolean fieldsResolved = false;

    private static int lastCenterX = Integer.MIN_VALUE;
    private static int lastCenterZ = Integer.MIN_VALUE;
    private static int lastDim = Integer.MIN_VALUE;

    private ChunkPrefetcher() {
    }

    public static void onChunkLoad(ChunkProviderServer provider, int chunkX, int chunkZ) {
        if (!HyperionConfig.enableChunkOpts || !HyperionConfig.enableAsyncChunkIO || provider == null) {
            return;
        }
        resolveFields();

        World world = getWorld(provider);
        File saveDir = getAnvilDir(provider);
        if (world == null || saveDir == null || world.provider == null) {
            return;
        }

        int dim = world.provider.dimensionId;
        if (dim == lastDim && chunkX == lastCenterX && chunkZ == lastCenterZ) {
            return;
        }
        lastDim = dim;
        lastCenterX = chunkX;
        lastCenterZ = chunkZ;

        // Varredura em espiral do centro para fora (raio 1..PREFETCH_RADIUS)
        for (int r = 1; r <= PREFETCH_RADIUS; r++) {
            for (int dx = -r; dx <= r; dx++) {
                enqueueIfMissing(provider, saveDir, dim, chunkX + dx, chunkZ - r);
                enqueueIfMissing(provider, saveDir, dim, chunkX + dx, chunkZ + r);
            }
            for (int dz = -r + 1; dz <= r - 1; dz++) {
                enqueueIfMissing(provider, saveDir, dim, chunkX - r, chunkZ + dz);
                enqueueIfMissing(provider, saveDir, dim, chunkX + r, chunkZ + dz);
            }
        }
    }

    private static void enqueueIfMissing(ChunkProviderServer provider, File saveDir, int dim, int cx, int cz) {
        if (!provider.chunkExists(cx, cz)) {
            AsyncChunkIO.prefetch(saveDir, dim, cx, cz);
        }
    }

    public static File getAnvilDir(ChunkProviderServer provider) {
        resolveFields();
        if (loaderField == null || anvilDirField == null) {
            return null;
        }
        try {
            Object loader = loaderField.get(provider);
            if (loader instanceof AnvilChunkLoader) {
                return (File) anvilDirField.get(loader);
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static World getWorld(ChunkProviderServer provider) {
        if (worldField == null) {
            return null;
        }
        try {
            return (World) worldField.get(provider);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void resolveFields() {
        if (fieldsResolved) {
            return;
        }
        synchronized (ChunkPrefetcher.class) {
            if (fieldsResolved) {
                return;
            }
            try {
                Field[] cpsFields = ChunkProviderServer.class.getDeclaredFields();
                for (int i = 0; i < cpsFields.length; i++) {
                    Field f = cpsFields[i];
                    if (IChunkLoader.class.isAssignableFrom(f.getType())) {
                        f.setAccessible(true);
                        loaderField = f;
                    } else if (World.class.isAssignableFrom(f.getType())) {
                        f.setAccessible(true);
                        worldField = f;
                    }
                }
                Field[] aclFields = AnvilChunkLoader.class.getDeclaredFields();
                for (int i = 0; i < aclFields.length; i++) {
                    Field f = aclFields[i];
                    if (f.getType() == File.class) {
                        f.setAccessible(true);
                        anvilDirField = f;
                        break;
                    }
                }
            } catch (Throwable ignored) {
            }
            fieldsResolved = true;
        }
    }
}