package com.hyperion.render.gl;

import com.hyperion.core.HyperionConfig;
import net.minecraft.client.particle.EntityFX;
import net.minecraft.client.particle.EntityPickupFX;
import net.minecraft.client.renderer.Tessellator;

/**
 * Chamado no lugar de EntityFX.renderParticle (via ASM em EffectRenderer): pula a montagem dos vertices de
 * particulas fora do frustum ou em subchunks invisiveis. O tick das particulas nao muda.
 */
public final class ParticleCuller {

    /** Folga em blocos: cobre o quad (ate ~0.1 * escala), interpolacao e particulas grandes (explosao/fogos). */
    private static final float MARGIN = 2.5F;

    private static int culled = 0;

    private ParticleCuller() {
    }

    public static void render(EntityFX fx, Tessellator tess, float pt, float rx, float rxz, float rz, float ryz, float rxy) {
        if (shouldCull(fx)) {
            culled++;
            return;
        }
        fx.renderParticle(tess, pt, rx, rxz, rz, ryz, rxy);
    }

    private static boolean shouldCull(EntityFX fx) {
        if (!HyperionConfig.enableParticleCulling || fx == null || !TerrainRenderer.isActive()
                || !FrameState.hasFrustumThisFrame()) {
            return false;
        }
        if (fx instanceof EntityPickupFX) return false; // desenha o item entre o chao e o jogador
        float x = (float) (fx.posX - EntityFX.interpPosX);
        float y = (float) (fx.posY - EntityFX.interpPosY);
        float z = (float) (fx.posZ - EntityFX.interpPosZ);
        if (!FrameState.isRelBoxInFrustum(x - MARGIN, y - MARGIN, z - MARGIN, x + MARGIN, y + MARGIN, z + MARGIN)) {
            return true;
        }
        if (!HyperionConfig.enableCaveCulling) return false;
        return !VisibilityCuller.isBoxVisible(fx.posX - MARGIN, fx.posY - MARGIN, fx.posZ - MARGIN,
                fx.posX + MARGIN, fx.posY + MARGIN, fx.posZ + MARGIN);
    }

    public static int consumeCulled() {
        int c = culled;
        culled = 0;
        return c;
    }
}
