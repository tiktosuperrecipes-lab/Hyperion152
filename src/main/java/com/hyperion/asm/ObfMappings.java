package com.hyperion.asm;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodNode;

public final class ObfMappings {

    private static final Set<String> TARGET_CLASSES = new HashSet<String>(Arrays.asList(
            "ng", "net.minecraft.entity.EntityLiving",
            "px", "net.minecraft.pathfinding.PathNavigate",
            "aab", "net.minecraft.world.World",
            "acj", "net.minecraft.world.chunk.storage.AnvilChunkLoader",
            "iy", "net.minecraft.world.gen.ChunkProviderServer",
            "net.minecraft.world.gen.layer.IntCache",
            "iw", "net.minecraft.server.management.PlayerManager",
            "bfy", "net.minecraft.client.renderer.RenderGlobal",
            "bir", "net.minecraft.client.renderer.texture.TextureMap",
            "bil", "net.minecraft.client.renderer.texture.TextureStitched",
            "ayb", "net.minecraft.client.gui.GuiVideoSettings",
            "net.minecraft.client.Minecraft",
            "net.minecraft.client.gui.GuiIngameMenu",
            "net.minecraft.client.renderer.entity.RenderManager",
            "net.minecraft.client.renderer.entity.Render",
            "net.minecraft.client.renderer.tileentity.TileEntityRenderer",
            "bfq", "net.minecraft.client.renderer.EntityRenderer",
            "beu", "net.minecraft.client.particle.EffectRenderer",
            "so", "net.minecraft.entity.player.InventoryPlayer",
            "net.minecraft.client.renderer.ItemRenderer"
    ));

    private ObfMappings() {
    }

    public static boolean isTargetClass(String rawName, String transformedName) {
        return (rawName != null && TARGET_CLASSES.contains(rawName))
                || (transformedName != null && TARGET_CLASSES.contains(transformedName));
    }

    public static boolean isClass(String rawName, String transformedName, String notchName, String mcpName) {
        return (notchName != null && (notchName.equals(rawName) || notchName.equals(transformedName)))
                || (mcpName != null && (mcpName.equals(rawName) || mcpName.equals(transformedName)));
    }

    public static boolean matchMethod(MethodNode mn, String notchName, String srgName, String mcpName) {
        return matchMethodName(mn.name, notchName, srgName, mcpName);
    }

    public static boolean matchMethod(MethodNode mn, String notchName, String srgName, String mcpName,
            String notchDesc, String mcpDesc) {
        if (!matchMethodName(mn.name, notchName, srgName, mcpName)) return false;
        if (notchDesc == null && mcpDesc == null) return true;
        return (notchDesc != null && notchDesc.equals(mn.desc))
                || (mcpDesc != null && mcpDesc.equals(mn.desc));
    }

    public static boolean matchMethodName(String name, String notchName, String srgName, String mcpName) {
        return (notchName != null && notchName.equals(name))
                || (srgName != null && srgName.equals(name))
                || (mcpName != null && mcpName.equals(name));
    }

    public static boolean matchField(FieldNode fn, String notchName, String srgName, String mcpName) {
        return (notchName != null && notchName.equals(fn.name))
                || (srgName != null && srgName.equals(fn.name))
                || (mcpName != null && mcpName.equals(fn.name));
    }

    public static String toInternal(String dotClassName) {
        return dotClassName.replace('.', '/');
    }
}