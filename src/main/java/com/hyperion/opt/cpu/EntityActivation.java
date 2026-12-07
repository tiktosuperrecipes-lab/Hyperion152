package com.hyperion.opt.cpu;

import java.util.List;
import com.hyperion.core.HyperionConfig;
import com.hyperion.core.HyperionStats;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.boss.IBossDisplayData;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.world.World;

public final class EntityActivation {

    private EntityActivation() {
    }

    /**
     * Chamado via hook ASM no inicio de EntityLiving.updateAITasks / updateEntityActionState.
     * Retorna true quando a entidade esta distante e deve pular a IA pesada neste tick.
     */
    public static boolean shouldSkipAI(EntityLiving entity) {
        if (!HyperionConfig.enableEntityActivation || entity == null) {
            return false;
        }
        World world = entity.worldObj;
        if (world == null || world.isRemote) {
            return false;
        }
        if (entity instanceof EntityPlayer || entity instanceof IBossDisplayData) {
            return false;
        }
        if (entity.isDead || entity.hurtTime > 0 || entity.ticksExisted < 40) {
            return false;
        }
        if (entity.riddenByEntity != null || entity.ridingEntity != null) {
            return false;
        }
        if (entity.getAttackTarget() != null) {
            return false;
        }

        double minDistSq = nearestPlayerDistSq(world, entity.posX, entity.posY, entity.posZ);
        int range = HyperionConfig.entityActivationRange;
        double rangeSq = (double) range * (double) range;

        if (minDistSq <= rangeSq) {
            return false;
        }

        // Entre range e 2*range: roda 1 a cada 4 ticks. Acima disso: 1 a cada 16 ticks.
        int mask = (minDistSq <= rangeSq * 4.0D) ? 3 : 15;
        if (((entity.ticksExisted + entity.entityId) & mask) != 0) {
            HyperionStats.entitiesAiSkipped.incrementAndGet();
            return true;
        }
        return false;
    }

    @SuppressWarnings("rawtypes")
    private static double nearestPlayerDistSq(World world, double x, double y, double z) {
        List players = world.playerEntities;
        int n = players.size();
        if (n == 0) {
            return Double.MAX_VALUE;
        }
        double best = Double.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            Object obj = players.get(i);
            if (!(obj instanceof EntityPlayer)) {
                continue;
            }
            EntityPlayer p = (EntityPlayer) obj;
            double dx = p.posX - x;
            double dy = p.posY - y;
            double dz = p.posZ - z;
            double dSq = dx * dx + dy * dy + dz * dz;
            if (dSq < best) {
                best = dSq;
            }
        }
        return best;
    }
}