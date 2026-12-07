package com.hyperion.core;

import java.io.File;
import java.util.Map;
import cpw.mods.fml.relauncher.IFMLLoadingPlugin;
import cpw.mods.fml.relauncher.IFMLLoadingPlugin.MCVersion;
import cpw.mods.fml.relauncher.IFMLLoadingPlugin.TransformerExclusions;

@MCVersion("1.5.2")
@TransformerExclusions({ "com.hyperion." })
public class HyperionCorePlugin implements IFMLLoadingPlugin {

    public static File mcLocation = new File(".");
    public static boolean runtimeDeobf = false;

    @Override
    public String[] getLibraryRequestClass() {
        return null;
    }

    @Override
    public String[] getASMTransformerClass() {
        return new String[] { "com.hyperion.asm.HyperionTransformer" };
    }

    @Override
    public String getModContainerClass() {
        return "com.hyperion.core.HyperionModContainer";
    }

    @Override
    public String getSetupClass() {
        return null;
    }

    @Override
    public void injectData(Map<String, Object> data) {
        Object loc = data.get("mcLocation");
        if (loc instanceof File) {
            mcLocation = (File) loc;
        }
        Object deobf = data.get("runtimeDeobfuscationEnabled");
        if (deobf instanceof Boolean) {
            runtimeDeobf = ((Boolean) deobf).booleanValue();
        } else {
            runtimeDeobf = data.get("deobfuscationFileName") != null;
        }

        HyperionConfig.loadEarly(mcLocation);
    }
}