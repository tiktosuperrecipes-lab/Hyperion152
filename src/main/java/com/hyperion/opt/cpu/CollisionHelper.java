package com.hyperion.opt.cpu;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.block.Block;
import net.minecraft.entity.Entity;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.MathHelper;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

public final class CollisionHelper {

    private CollisionHelper() {
    }

    /**
     * Substitui World.getCollidingBoundingBoxes evitando lookups repetidos de Chunk/Block
     * para cada coordenada (x, y, z) dentro da AABB.
     */
    @SuppressWarnings({ "rawtypes", "unchecked" })
    public static List getCollidingBoundingBoxes(World world, Entity entity, AxisAlignedBB aabb) {
        ArrayList result = new ArrayList(8);

        int minX = MathHelper.floor_double(aabb.minX);
        int maxX = MathHelper.floor_double(aabb.maxX + 1.0D);
        int minY = MathHelper.floor_double(aabb.minY);
        int maxY = MathHelper.floor_double(aabb.maxY + 1.0D);
        int minZ = MathHelper.floor_double(aabb.minZ);
        int maxZ = MathHelper.floor_double(aabb.maxZ + 1.0D);

        // minY - 1 preserva colisao de cercas/muros (1.5 blocos de altura)
        int startY = minY - 1;
        if (startY < 0) {
            startY = 0;
        }
        if (maxY > 256) {
            maxY = 256;
        }

        int lastCx = Integer.MIN_VALUE;
        int lastCz = Integer.MIN_VALUE;
        Chunk cachedChunk = null;

        for (int x = minX; x < maxX; x++) {
            int cx = x >> 4;
            int lx = x & 15;

            for (int z = minZ; z < maxZ; z++) {
                if (!world.blockExists(x, 64, z)) {
                    continue;
                }

                int cz = z >> 4;
                if (cx != lastCx || cz != lastCz) {
                    cachedChunk = world.getChunkFromChunkCoords(cx, cz);
                    lastCx = cx;
                    lastCz = cz;
                }
                if (cachedChunk == null) {
                    continue;
                }

                ExtendedBlockStorage[] storages = cachedChunk.getBlockStorageArray();
                int lz = z & 15;
                int lastSy = -1;
                ExtendedBlockStorage cachedStorage = null;

                for (int y = startY; y < maxY; y++) {
                    int sy = y >> 4;
                    if (sy != lastSy) {
                        cachedStorage = (sy >= 0 && sy < storages.length) ? storages[sy] : null;
                        lastSy = sy;
                    }
                    if (cachedStorage == null) {
                        continue;
                    }

                    int blockId = cachedStorage.getExtBlockID(lx, y & 15, lz);
                    if (blockId > 0) {
                        Block block = Block.blocksList[blockId];
                        if (block != null) {
                            block.addCollisionBoxesToList(world, x, y, z, aabb, result, entity);
                        }
                    }
                }
            }
        }

        if (entity != null) {
            double expand = 0.25D;
            List nearby = world.getEntitiesWithinAABBExcludingEntity(entity, aabb.expand(expand, expand, expand));
            for (int i = 0, n = nearby.size(); i < n; i++) {
                Entity other = (Entity) nearby.get(i);
                AxisAlignedBB box = other.getBoundingBox();
                if (box != null && box.intersectsWith(aabb)) {
                    result.add(box);
                }
                box = entity.getCollisionBox(other);
                if (box != null && box.intersectsWith(aabb)) {
                    result.add(box);
                }
            }
        }

        return result;
    }
}