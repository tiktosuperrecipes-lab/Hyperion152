package com.hyperion.render.gl;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import net.minecraft.block.Block;
import net.minecraft.block.BlockGrass;
import net.minecraft.block.material.Material;
import net.minecraft.util.Icon;
import net.minecraft.world.IBlockAccess;

/** Icones da lateral da grama: overlay tingido pelo bioma (Fancy) e snow_side sob neve. */
final class GrassSide {

    // BlockGrass so expoe o snow_side por getBlockTexture(mundo, ...), que consulta apenas o material do bloco de cima.
    private static final IBlockAccess SNOW_ABOVE = (IBlockAccess) Proxy.newProxyInstance(
            GrassSide.class.getClassLoader(), new Class<?>[] { IBlockAccess.class }, new InvocationHandler() {
                @Override
                public Object invoke(Object proxy, Method method, Object[] args) {
                    return method.getReturnType() == Material.class ? Material.snow : null;
                }
            });

    private GrassSide() {
    }

    static boolean isSnow(int id) {
        Block b = (id > 0 && id < Block.blocksList.length) ? Block.blocksList[id] : null;
        return b != null && (b.blockMaterial == Material.snow || b.blockMaterial == Material.craftedSnow);
    }

    static Icon snowIcon(int face) {
        try { return Block.grass.getBlockTexture(SNOW_ABOVE, 0, 0, 0, face); } catch (Throwable ignored) { return null; }
    }

    static Icon overlayIcon() {
        return BlockGrass.getIconSideOverlay();
    }

    /** uv do overlay = uv do grass_side * xy + zw (as duas texturas podem ter resolucoes diferentes no atlas). */
    static void applyUniform(ShaderProgram sh) {
        Icon side = Block.grass.getIcon(2, 0), over = overlayIcon();
        if (side == null || over == null) return;
        float su = (over.getMaxU() - over.getMinU()) / (side.getMaxU() - side.getMinU());
        float sv = (over.getMaxV() - over.getMinV()) / (side.getMaxV() - side.getMinV());
        sh.setUniform4f("u_GrassOverlayUv", su, sv, over.getMinU() - side.getMinU() * su, over.getMinV() - side.getMinV() * sv);
    }
}
