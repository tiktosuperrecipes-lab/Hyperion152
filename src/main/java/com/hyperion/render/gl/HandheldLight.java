package com.hyperion.render.gl;

import com.hyperion.core.HyperionConfig;
import java.util.List;
import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.world.World;

/**
 * Luz dinamica de itens luminosos (na mao do jogador, de mobs/jogadores ou dropados): ate 8 fontes pontuais
 * enviadas como uniforms (lib/dyn_light.glsl). Modo: 0 desligado, 1 so o jogador, 2 todas as entidades.
 */
final class HandheldLight {

    private static final int MAX = 8;
    private static final double RANGE_SQ = 24.0D * 24.0D;
    private static final String[] POS = new String[MAX], COLOR = new String[MAX];
    private static final float[] px = new float[MAX], py = new float[MAX], pz = new float[MAX], lv = new float[MAX];
    private static final float[][] col = new float[MAX][];
    private static final double[] distSq = new double[MAX];
    private static int count = 0;

    static {
        for (int i = 0; i < MAX; i++) {
            POS[i] = ("u_DynLightPos[" + i + "]").intern();
            COLOR[i] = ("u_DynLightColor[" + i + "]").intern();
        }
    }

    private HandheldLight() {
    }

    /** Uma vez por frame (pass 0), com a mesma origem de camera do terreno. */
    static void update(World world, double camX, double camY, double camZ, double partialTicks) {
        count = 0;
        int mode = HyperionConfig.handheldLight;
        Minecraft mc = Minecraft.getMinecraft();
        if (mode <= 0 || world == null || mc == null || mc.thePlayer == null) return;
        if (mode == 1) {
            consider(mc.thePlayer, mc.thePlayer.getHeldItem(), camX, camY, camZ, partialTicks);
            return;
        }
        List<?> list = world.loadedEntityList;
        for (int i = 0, n = list.size(); i < n; i++) {
            Object o = list.get(i);
            ItemStack st;
            if (o instanceof EntityLiving) st = ((EntityLiving) o).getHeldItem();
            else if (o instanceof EntityItem) st = ((EntityItem) o).getEntityItem();
            else continue;
            if (st != null) consider((Entity) o, st, camX, camY, camZ, partialTicks);
        }
    }

    private static void consider(Entity e, ItemStack st, double camX, double camY, double camZ, double pt) {
        if (st == null || e.isDead) return;
        int id = st.itemID;
        int level = levelOf(id);
        if (level <= 0) return;
        double x = e.lastTickPosX + (e.posX - e.lastTickPosX) * pt - camX;
        double y = e.lastTickPosY + (e.posY - e.lastTickPosY) * pt - camY
                + (e.boundingBox.minY - e.posY) + e.height * 0.65D;
        double z = e.lastTickPosZ + (e.posZ - e.lastTickPosZ) * pt - camZ;
        double d = x * x + y * y + z * z;
        if (d > RANGE_SQ) return;
        int slot;
        if (count < MAX) {
            slot = count++;
        } else { // cheio: troca a mais distante
            slot = 0;
            for (int i = 1; i < MAX; i++) if (distSq[i] > distSq[slot]) slot = i;
            if (distSq[slot] <= d) return;
        }
        px[slot] = (float) x; py[slot] = (float) y; pz[slot] = (float) z;
        lv[slot] = level; distSq[slot] = d;
        col[slot] = LightColors.of(HyperionConfig.enableColoredLight ? colorIdOf(id) : -1);
    }

    /** Nivel de luz do item: tabela vanilla, senao Block.lightValue (vale para blocos de mods). */
    private static int levelOf(int id) {
        if (id == Item.bucketLava.itemID) return 15;
        if (id == Item.blazeRod.itemID) return 10;
        if (id == Item.lightStoneDust.itemID || id == Item.blazePowder.itemID || id == Item.magmaCream.itemID) return 8;
        if (id == Item.netherStar.itemID) return 12;
        if (id > 0 && id < Block.blocksList.length && Block.blocksList[id] != null) return Math.min(15, Block.lightValue[id]);
        return 0;
    }

    private static int colorIdOf(int id) {
        if (id == Item.bucketLava.itemID || id == Item.blazeRod.itemID
                || id == Item.blazePowder.itemID || id == Item.magmaCream.itemID) return Block.lavaStill.blockID;
        if (id == Item.lightStoneDust.itemID) return Block.glowStone.blockID;
        if (id == Item.netherStar.itemID) return Block.beacon.blockID;
        return id;
    }

    static void applyUniforms(ShaderProgram sh) {
        sh.setUniform1i("u_DynLightCount", count);
        for (int i = 0; i < count; i++) {
            sh.setUniform4f(POS[i], px[i], py[i], pz[i], lv[i]);
            sh.setUniform3f(COLOR[i], col[i][0], col[i][1], col[i][2]);
        }
    }
}
