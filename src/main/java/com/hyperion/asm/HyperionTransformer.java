package com.hyperion.asm;

import java.util.logging.Level;
import java.util.logging.Logger;
import com.hyperion.asm.patch.ChunkPatches;
import com.hyperion.asm.patch.CpuPatches;
import com.hyperion.asm.patch.RenderPatches;
import com.hyperion.asm.patch.WorldGenPatches;
import com.hyperion.asm.patch.ZoomPatches;
import com.hyperion.core.HyperionConfig;
import com.hyperion.core.HyperionStats;
import cpw.mods.fml.relauncher.IClassTransformer;

public class HyperionTransformer implements IClassTransformer {

    private static final Logger LOG = Logger.getLogger("HyperionASM");

    @Override
    public byte[] transform(String name, String transformedName, byte[] bytes) {
        if (bytes == null) {
            return null;
        }
        if (!ObfMappings.isTargetClass(name, transformedName)) {
            return bytes;
        }

        byte[] current = bytes;
        try {
            if (HyperionConfig.enableCpuOpts) {
                current = CpuPatches.transform(name, transformedName, current);
            }
            if (HyperionConfig.enableChunkOpts) {
                current = ChunkPatches.transform(name, transformedName, current);
            }
            current = WorldGenPatches.transform(transformedName, current);
            current = RenderPatches.transform(name, transformedName, current);
            current = ZoomPatches.transform(name, transformedName, current);

            if (current != bytes) {
                HyperionStats.asmPatchedClasses.incrementAndGet();
                if (HyperionConfig.debugAsm) {
                    LOG.log(Level.INFO, "[HyperionASM] Patch aplicado em "
                            + transformedName + " (raw=" + name + ")");
                }
            }
            return current;
        } catch (Throwable t) {
            LOG.log(Level.SEVERE, "[HyperionASM] Erro ao transformar "
                    + transformedName + " (raw=" + name + "), mantendo original.", t);
            return bytes;
        }
    }
}