package com.hyperion.render.gl;

import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.entity.Entity;
import net.minecraft.world.World;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;

/**
 * Entidades no shadow map do sol, com o shader fallback ja ligado (modelview = translacao relativa a camera).
 * Usa renderEntityWithPosYaw direto: o renderEntity tem o culling de frustum da camera (hookShouldSkipEntity),
 * e uma entidade atras do jogador ainda projeta sombra na frente dele.
 */
final class EntityShadowCaster {

    private EntityShadowCaster() {
    }

    static void draw(Minecraft mc, World world, double camX, double camY, double camZ, float pt, float range) {
        RenderManager rm = RenderManager.instance;
        if (rm == null || rm.renderEngine == null || rm.options == null) return;
        List<?> list = world.loadedEntityList;
        double r2 = (double) range * range;
        boolean fancy = rm.options.fancyGraphics;
        rm.options.fancyGraphics = false; // sem a sombra redonda vanilla (decalque no chao) no shadow map
        try {
            for (int i = 0, n = list.size(); i < n; i++) {
                Entity e = (Entity) list.get(i);
                if (e == mc.renderViewEntity && mc.gameSettings.thirdPersonView == 0) continue;
                double x = e.lastTickPosX + (e.posX - e.lastTickPosX) * pt - camX;
                double y = e.lastTickPosY + (e.posY - e.lastTickPosY) * pt - camY;
                double z = e.lastTickPosZ + (e.posZ - e.lastTickPosZ) * pt - camZ;
                if (x * x + z * z > r2) continue;
                float yaw = e.prevRotationYaw + (e.rotationYaw - e.prevRotationYaw) * pt;
                rm.renderEntityWithPosYaw(e, x, y, z, yaw, pt);
            }
        } finally {
            rm.options.fancyGraphics = fancy;
            // Estado que os renderers vanilla deixam alterado.
            GL13.glActiveTexture(GL13.GL_TEXTURE0);
            GL11.glMatrixMode(GL11.GL_MODELVIEW);
            GL11.glLoadIdentity();
            GL11.glDisable(GL11.GL_BLEND);
            GL11.glDisable(GL12.GL_RESCALE_NORMAL);
            GL11.glDisable(GL11.GL_LIGHTING);
            GL11.glEnable(GL11.GL_TEXTURE_2D);
            GL11.glEnable(GL11.GL_DEPTH_TEST);
            GL11.glDepthMask(true);
            GL11.glColor4f(1.0F, 1.0F, 1.0F, 1.0F);
            mc.renderEngine.bindTexture("/terrain.png"); // os translucidos do shadow pass usam o atlas na unidade 0
        }
    }
}
