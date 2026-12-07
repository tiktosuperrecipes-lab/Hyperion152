package com.hyperion.core;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import com.hyperion.asm.patch.RenderHooks;
import com.hyperion.render.gl.RegionBuffer;
import com.hyperion.render.gl.TerrainRenderer;
import com.hyperion.render.lod.LodRenderer;
import net.minecraft.block.Block;
import net.minecraft.command.CommandBase;
import net.minecraft.command.ICommand;
import net.minecraft.command.ICommandSender;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.EnumChatFormatting;
import net.minecraft.util.MathHelper;
import net.minecraft.world.World;

public class CommandHyperion extends CommandBase {

    @Override
    public String getCommandName() {
        return "hyperion";
    }

    @Override
    public String getCommandUsage(ICommandSender sender) {
        return "/hyperion [stats|scanfb|toggle <cpu|fastmath|ai|chunk|gl|lod>|debug]";
    }

    @Override
    public int getRequiredPermissionLevel() {
        return 0;
    }

    @Override
    public boolean canCommandSenderUseCommand(ICommandSender sender) {
        return true;
    }

    @Override
    public void processCommand(ICommandSender sender, String[] args) {
        if (args.length == 0 || "stats".equalsIgnoreCase(args[0])) {
            sendStats(sender);
            return;
        }

        if ("scanfb".equalsIgnoreCase(args[0])) {
            scanNearbyFallback(sender);
            return;
        }

        if ("debug".equalsIgnoreCase(args[0])) {
            HyperionConfig.debugAsm = !HyperionConfig.debugAsm;
            HyperionConfig.save();
            msg(sender, EnumChatFormatting.YELLOW + "[Hyperion] debugAsm = " + HyperionConfig.debugAsm);
            return;
        }

        if ("toggle".equalsIgnoreCase(args[0]) && args.length >= 2) {
            handleToggle(sender, args[1].toLowerCase(Locale.ENGLISH));
            return;
        }

        msg(sender, EnumChatFormatting.RED + "Uso: " + getCommandUsage(sender));
    }

    private void scanNearbyFallback(ICommandSender sender) {
        if (!(sender instanceof EntityPlayer)) {
            msg(sender, EnumChatFormatting.RED + "Apenas jogadores podem usar /hyperion scanfb.");
            return;
        }
        EntityPlayer p = (EntityPlayer) sender;
        World w = p.worldObj;
        int px = MathHelper.floor_double(p.posX);
        int py = MathHelper.floor_double(p.posY);
        int pz = MathHelper.floor_double(p.posZ);

        Set<Integer> seenIds = new HashSet<Integer>();
        int shown = 0;
        msg(sender, EnumChatFormatting.AQUA + "=== Blocos nao-cubicos num raio de 4 blocos ===");
        for (int y = Math.max(0, py - 2); y <= Math.min(255, py + 3) && shown < 8; y++) {
            for (int z = pz - 4; z <= pz + 4 && shown < 8; z++) {
                for (int x = px - 4; x <= px + 4 && shown < 8; x++) {
                    int id = w.getBlockId(x, y, z);
                    if (id <= 0 || id >= Block.blocksList.length) continue;
                    Block b = Block.blocksList[id];
                    if (b == null) continue;
                    int rt = b.getRenderType();
                    if (rt == 0 && b.isOpaqueCube()) continue;
                    if (!seenIds.add(Integer.valueOf(id))) continue;
                    int meta = w.getBlockMetadata(x, y, z);
                    msg(sender, id + " " + b.getClass().getSimpleName()
                            + " rt=" + rt
                            + " pass=" + b.getRenderBlockPass()
                            + " te=" + b.hasTileEntity(meta)
                            + " " + RenderHooks.teInstanceInfo(w, x, y, z)
                            + " [" + TerrainRenderer.inspectFallbackAt(x, y, z) + "]");
                    shown++;
                }
            }
        }
        if (shown == 0) {
            msg(sender, EnumChatFormatting.YELLOW + "Nenhum bloco especial encontrado no raio de 4 blocos.");
        }
    }

    private void sendStats(ICommandSender sender) {
        double avgFrameMs = HyperionStats.getAvgFrameMs();
        double avgFps = avgFrameMs > 0.0D ? (1000.0D / avgFrameMs) : 0.0D;
        double low1Fps = HyperionStats.getOnePercentLowFps();
        double srvMs = HyperionStats.getAvgServerTickMs();

        msg(sender, EnumChatFormatting.AQUA + "=== Hyperion 1.5.2 Stats ===");
        msg(sender, String.format(Locale.ENGLISH,
                "FPS avg: %.1f (%.2f ms) | 1%% low: %.1f FPS | Server tick: %.2f ms",
                avgFps, avgFrameMs, low1Fps, srvMs));
        msg(sender, "Render: " + HyperionStats.glTierInfo
                + " | DrawCalls: " + HyperionStats.lastDrawCalls
                + " | Chunks: " + HyperionStats.lastChunksDrawn
                + " (culled: " + HyperionStats.lastChunksCulled + ")"
                + " | LODs: " + HyperionStats.lastLodDrawn);
        msg(sender, "Terrain: " + TerrainRenderer.getDebugInfo());
        msg(sender, "PerfMax: " + TerrainRenderer.consumePerfReport());
        msg(sender, "Diag: upd=" + RenderHooks.asmUpdateRenderersPatched
                + "(" + RenderHooks.hookUpdateCalls + ") ldr=" + RenderHooks.loadRenderersHooked
                + " te=" + RenderHooks.rgTeStatus
                + " fbLists=" + RegionBuffer.diagFallbackListsBuilt
                + " modFb=" + RegionBuffer.diagModBlocksCompiled
                + "(" + RegionBuffer.diagLastModBlock + ")");
        msg(sender, "LOD: " + LodRenderer.getDebugInfo());
        msg(sender, "AI puladas: " + HyperionStats.entitiesAiSkipped.get()
                + " | Async chunks: " + HyperionStats.asyncChunksLoaded.get()
                + " | ASM classes: " + HyperionStats.asmPatchedClasses.get());
    }

    private void handleToggle(ICommandSender sender, String key) {
        boolean val;
        if ("cpu".equals(key)) {
            HyperionConfig.enableCpuOpts = !HyperionConfig.enableCpuOpts;
            val = HyperionConfig.enableCpuOpts;
        } else if ("fastmath".equals(key)) {
            HyperionConfig.enableFastMath = !HyperionConfig.enableFastMath;
            val = HyperionConfig.enableFastMath;
        } else if ("ai".equals(key)) {
            HyperionConfig.enableEntityActivation = !HyperionConfig.enableEntityActivation;
            val = HyperionConfig.enableEntityActivation;
        } else if ("chunk".equals(key)) {
            HyperionConfig.enableChunkOpts = !HyperionConfig.enableChunkOpts;
            val = HyperionConfig.enableChunkOpts;
        } else if ("gl".equals(key)) {
            HyperionConfig.enableGlRenderer = !HyperionConfig.enableGlRenderer;
            val = HyperionConfig.enableGlRenderer;
        } else if ("lod".equals(key)) {
            HyperionConfig.enableLodRenderer = !HyperionConfig.enableLodRenderer;
            val = HyperionConfig.enableLodRenderer;
        } else {
            msg(sender, EnumChatFormatting.RED + "Modulo desconhecido: " + key);
            return;
        }

        HyperionConfig.save();
        msg(sender, EnumChatFormatting.GREEN + "[Hyperion] " + key + " = " + val + " (reinicie se envolver ASM)");
    }

    private static void msg(ICommandSender sender, String text) {
        sender.sendChatToPlayer(text);
    }

    @Override
    public int compareTo(Object other) {
        if (other instanceof ICommand) {
            return this.getCommandName().compareTo(((ICommand) other).getCommandName());
        }
        return 0;
    }
}