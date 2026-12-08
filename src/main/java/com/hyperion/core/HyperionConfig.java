package com.hyperion.core;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Properties;

public final class HyperionConfig {

    private static File configFile;
    private static boolean loaded = false;

    public static boolean enableCpuOpts = true;
    public static boolean enableFastMath = true;
    public static boolean enableEntityActivation = true;
    public static int entityActivationRange = 32;
    public static boolean enableAiThrottling = true;

    public static boolean enableChunkOpts = true;
    public static boolean enableAsyncChunkIO = true;
    public static int ioThreads = 2;
    public static int chunkSendBudgetMs = 4;

    public static boolean enableGlRenderer = true;
    public static boolean enableCaveCulling = true;
    public static boolean enableSmartAnimations = true;
    public static boolean enableShaders = true;
    public static int shadowDistance = 56;
    public static int shadowResolution = 1024;
    public static int meshingThreads = 2;
    public static boolean enableVolumetricLight = true;
    public static boolean enableSkyExtras = true;
    public static boolean enableDof = false;
    public static int dofStrength = 4;
    public static boolean enableMotionBlur = false;
    public static int motionBlurStrength = 50;

    public static boolean enableLodRenderer = true;
    public static int lodDistanceChunks = 64;

    public static boolean debugAsm = false;

    private HyperionConfig() {
    }

    public static synchronized void loadEarly(File mcDir) {
        if (loaded) return;
        File dir = new File(mcDir, "config");
        if (!dir.exists()) dir.mkdirs();
        configFile = new File(dir, "hyperion152.cfg");

        Properties props = new Properties();
        if (configFile.exists()) {
            FileInputStream in = null;
            try {
                in = new FileInputStream(configFile);
                props.load(in);
            } catch (IOException ignored) {
            } finally {
                if (in != null) { try { in.close(); } catch (IOException ignored) {} }
            }
        }

        enableCpuOpts = getBool(props, "cpu.enabled", enableCpuOpts);
        enableFastMath = getBool(props, "cpu.fastMath", enableFastMath);
        enableEntityActivation = getBool(props, "cpu.entityActivation", enableEntityActivation);
        entityActivationRange = getInt(props, "cpu.entityActivationRange", entityActivationRange, 12, 128);
        enableAiThrottling = getBool(props, "cpu.aiThrottling", enableAiThrottling);

        enableChunkOpts = getBool(props, "chunk.enabled", enableChunkOpts);
        enableAsyncChunkIO = getBool(props, "chunk.asyncIO", enableAsyncChunkIO);
        ioThreads = getInt(props, "chunk.ioThreads", ioThreads, 1, 8);
        chunkSendBudgetMs = getInt(props, "chunk.sendBudgetMs", chunkSendBudgetMs, 1, 20);

        enableGlRenderer = getBool(props, "render.glEnabled", enableGlRenderer);
        enableCaveCulling = getBool(props, "render.caveCulling", enableCaveCulling);
        enableSmartAnimations = getBool(props, "render.smartAnimations", enableSmartAnimations);
        enableShaders = getBool(props, "render.shaders", enableShaders);
        shadowDistance = getInt(props, "render.shadowDistance", shadowDistance, 24, 128);
        shadowResolution = getInt(props, "render.shadowResolution", shadowResolution, 512, 2048);
        meshingThreads = getInt(props, "render.meshingThreads", meshingThreads, 1, 8);
        enableVolumetricLight = getBool(props, "shader.volumetricLight", enableVolumetricLight);
        enableSkyExtras = getBool(props, "shader.skyExtras", enableSkyExtras);
        enableDof = getBool(props, "shader.dof", enableDof);
        dofStrength = getInt(props, "shader.dofStrength", dofStrength, 1, 10);
        enableMotionBlur = getBool(props, "shader.motionBlur", enableMotionBlur);
        motionBlurStrength = getInt(props, "shader.motionBlurStrength", motionBlurStrength, 10, 100);

        enableLodRenderer = getBool(props, "lod.enabled", enableLodRenderer);
        lodDistanceChunks = getInt(props, "lod.distanceChunks", lodDistanceChunks, 16, 256);

        debugAsm = getBool(props, "debug.asm", debugAsm);

        loaded = true;
        save();
    }

    public static synchronized void save() {
        if (configFile == null) return;
        Properties props = new Properties();
        props.setProperty("cpu.enabled", String.valueOf(enableCpuOpts));
        props.setProperty("cpu.fastMath", String.valueOf(enableFastMath));
        props.setProperty("cpu.entityActivation", String.valueOf(enableEntityActivation));
        props.setProperty("cpu.entityActivationRange", String.valueOf(entityActivationRange));
        props.setProperty("cpu.aiThrottling", String.valueOf(enableAiThrottling));

        props.setProperty("chunk.enabled", String.valueOf(enableChunkOpts));
        props.setProperty("chunk.asyncIO", String.valueOf(enableAsyncChunkIO));
        props.setProperty("chunk.ioThreads", String.valueOf(ioThreads));
        props.setProperty("chunk.sendBudgetMs", String.valueOf(chunkSendBudgetMs));

        props.setProperty("render.glEnabled", String.valueOf(enableGlRenderer));
        props.setProperty("render.caveCulling", String.valueOf(enableCaveCulling));
        props.setProperty("render.smartAnimations", String.valueOf(enableSmartAnimations));
        props.setProperty("render.shaders", String.valueOf(enableShaders));
        props.setProperty("render.shadowDistance", String.valueOf(shadowDistance));
        props.setProperty("render.shadowResolution", String.valueOf(shadowResolution));
        props.setProperty("render.meshingThreads", String.valueOf(meshingThreads));
        props.setProperty("shader.volumetricLight", String.valueOf(enableVolumetricLight));
        props.setProperty("shader.skyExtras", String.valueOf(enableSkyExtras));
        props.setProperty("shader.dof", String.valueOf(enableDof));
        props.setProperty("shader.dofStrength", String.valueOf(dofStrength));
        props.setProperty("shader.motionBlur", String.valueOf(enableMotionBlur));
        props.setProperty("shader.motionBlurStrength", String.valueOf(motionBlurStrength));

        props.setProperty("lod.enabled", String.valueOf(enableLodRenderer));
        props.setProperty("lod.distanceChunks", String.valueOf(lodDistanceChunks));

        props.setProperty("debug.asm", String.valueOf(debugAsm));

        FileOutputStream out = null;
        try {
            out = new FileOutputStream(configFile);
            props.store(out, "Hyperion 1.5.2 Configuration");
        } catch (IOException ignored) {
        } finally {
            if (out != null) { try { out.close(); } catch (IOException ignored) {} }
        }
    }

    private static boolean getBool(Properties p, String key, boolean def) {
        String v = p.getProperty(key);
        return v == null ? def : Boolean.parseBoolean(v.trim());
    }

    private static int getInt(Properties p, String key, int def, int min, int max) {
        String v = p.getProperty(key);
        if (v == null) return def;
        try {
            int parsed = Integer.parseInt(v.trim());
            if (parsed < min) return min;
            if (parsed > max) return max;
            return parsed;
        } catch (NumberFormatException e) {
            return def;
        }
    }
}