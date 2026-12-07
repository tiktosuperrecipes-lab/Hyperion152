package com.hyperion.opt.cpu;

import com.hyperion.core.HyperionConfig;
import net.minecraft.entity.EntityLiving;

public final class AiOptimizer {

    private static final int CACHE_SIZE = 1024;
    private static final int CACHE_MASK = CACHE_SIZE - 1;
    private static final int FAIL_COOLDOWN_TICKS = 10;

    private static final int[] cachedEntityIds = new int[CACHE_SIZE];
    private static final int[] cachedTargetHash = new int[CACHE_SIZE];
    private static final long[] cachedFailTime = new long[CACHE_SIZE];

    private AiOptimizer() {
    }

    public static boolean canAttemptPath(EntityLiving entity, int x, int y, int z) {
        if (!HyperionConfig.enableAiThrottling || entity == null || entity.worldObj == null) {
            return true;
        }
        if (entity.worldObj.isRemote) {
            return true;
        }

        int slot = entity.entityId & CACHE_MASK;
        int hash = packCoords(x, y, z, entity.dimension);
        long now = entity.worldObj.getTotalWorldTime();

        if (cachedEntityIds[slot] == entity.entityId && cachedTargetHash[slot] == hash) {
            long age = now - cachedFailTime[slot];
            if (age >= 0L && age < FAIL_COOLDOWN_TICKS) {
                return false;
            }
        }
        return true;
    }

    public static void recordPathResult(EntityLiving entity, int x, int y, int z, boolean success) {
        if (!HyperionConfig.enableAiThrottling || entity == null || entity.worldObj == null) {
            return;
        }
        if (entity.worldObj.isRemote) {
            return;
        }

        int slot = entity.entityId & CACHE_MASK;
        if (success) {
            if (cachedEntityIds[slot] == entity.entityId) {
                cachedEntityIds[slot] = 0;
            }
            return;
        }

        cachedEntityIds[slot] = entity.entityId;
        cachedTargetHash[slot] = packCoords(x, y, z, entity.dimension);
        cachedFailTime[slot] = entity.worldObj.getTotalWorldTime();
    }

    public static boolean shouldSkipPeriodicTask(EntityLiving entity, int intervalMask) {
        if (!HyperionConfig.enableAiThrottling || entity == null) {
            return false;
        }
        return ((entity.ticksExisted + entity.entityId) & intervalMask) != 0;
    }

    private static int packCoords(int x, int y, int z, int dim) {
        int h = x * 73856093;
        h ^= y * 19349663;
        h ^= z * 83492791;
        h ^= dim * 297121507;
        return h;
    }
}