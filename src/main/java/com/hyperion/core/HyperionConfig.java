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
    public static boolean enableEntityActivation = true;
    public static int entityActivationRange = 32;
    public static boolean enableAiThrottling = true;
    public static boolean enableFastEntityLists = true;

    public static boolean enableChunkOpts = true;
    public static boolean enableAsyncChunkIO = true;
    public static int ioThreads = 2;
    public static int chunkSendBudgetMs = 4;

    public static boolean enableGlRenderer = true;
    public static boolean enableCaveCulling = true;
    public static boolean enableSmartAnimations = true;
    public static boolean enableParticleCulling = true;
    public static boolean enableShaders = true;
    public static int shadowDistance = 128;
    public static int shadowResolution = 1024;
    /** 0 = auto (ver {@link #effectiveMeshingThreads()}). */
    public static int meshingThreads = 0;
    public static boolean enableVolumetricLight = true;
    public static boolean enableSkyExtras = true;
    public static boolean enableDof = false;
    public static int dofStrength = 4;
    public static boolean enableMotionBlur = false;
    public static int motionBlurStrength = 50;
    // Opcoes do Photon (Fase B): padroes = valores originais dos shaders (ShaderDefines so emite o que difere).
    public static int shadowSamples = 12;
    public static int shadowSoftness = 100;
    public static int cloudShadowStrength = 80;
    public static boolean enableEntityShadows = true;
    public static boolean enableGtao = true;
    public static int gtaoSlices = 2;
    public static int vlSteps = 12;
    public static int blockLightIntensity = 100;
    public static int emissionIntensity = 100;
    public static boolean enableColoredLight = true;
    public static int coloredLightRange = 32;
    public static int handheldLight = 1; // 0 desligada, 1 so o jogador, 2 todas as entidades
    public static int cloudQuality = 2;
    public static boolean enableCirrus = true;
    public static boolean enableAurora = true;
    public static boolean enableRainbow = true;
    public static boolean enableSsr = true;
    public static int ssrSteps = 24;
    public static int refractionStrength = 100;
    public static int waveDetail = 3;
    public static int waterTurbidity = 100;
    public static int waveStrength = 100;
    public static boolean enableFxaa = true;
    public static boolean enableBloom = true;
    public static int bloomIntensity = 100;
    public static int exposureBias = 0;
    public static int saturation = 100;
    public static int contrast = 105;

    public static boolean enableLodRenderer = true;
    public static int lodDistanceChunks = 128;
    /** Qualidade do detalhe (alcance dos passos finos): 0 = Baixo, 1 = Medio, 2 = Alto, 3 = Ultra. */
    public static int lodQuality = 1;
    /** Geracao distante: 0 = desligada (so chunks existentes), 1 = Surface, 2 = Features. */
    public static int lodGenMode = 2;
    /** Features: ate onde plantar arvores; alem disso o terreno e preenchido como no Surface. */
    public static int lodFeaturesRange = 48;
    /** Nao desenha o LOD tapado pelo terreno real (LodOcclusion). */
    public static boolean enableLodOcclusion = true;
    public static boolean enableLodOcclusionDebug = false;

    public static boolean debugAsm = false;
    public static boolean debugGlErrors = false;

    private static final int CONFIG_VERSION = 2;

    private HyperionConfig() {
    }

    /** Threads de meshing: o valor configurado, ou no auto nucleos - 3 (cliente, servidor integrado, LOD/IO), entre 2 e 6. */
    public static int effectiveMeshingThreads() {
        return meshingThreads > 0 ? meshingThreads : autoMeshingThreads();
    }

    public static int autoMeshingThreads() {
        int n = Runtime.getRuntime().availableProcessors() - 3;
        return n < 2 ? 2 : (n > 6 ? 6 : n);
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
        enableEntityActivation = getBool(props, "cpu.entityActivation", enableEntityActivation);
        entityActivationRange = getInt(props, "cpu.entityActivationRange", entityActivationRange, 12, 128);
        enableAiThrottling = getBool(props, "cpu.aiThrottling", enableAiThrottling);
        enableFastEntityLists = getBool(props, "cpu.fastEntityLists", enableFastEntityLists);

        enableChunkOpts = getBool(props, "chunk.enabled", enableChunkOpts);
        enableAsyncChunkIO = getBool(props, "chunk.asyncIO", enableAsyncChunkIO);
        ioThreads = getInt(props, "chunk.ioThreads", ioThreads, 1, 8);
        chunkSendBudgetMs = getInt(props, "chunk.sendBudgetMs", chunkSendBudgetMs, 1, 20);

        enableGlRenderer = getBool(props, "render.glEnabled", enableGlRenderer);
        enableCaveCulling = getBool(props, "render.caveCulling", enableCaveCulling);
        enableSmartAnimations = getBool(props, "render.smartAnimations", enableSmartAnimations);
        enableParticleCulling = getBool(props, "render.particleCulling", enableParticleCulling);
        enableShaders = getBool(props, "render.shaders", enableShaders);
        shadowDistance = getInt(props, "render.shadowDistance", shadowDistance, 24, 256);
        shadowResolution = getInt(props, "render.shadowResolution", shadowResolution, 512, 2048);
        meshingThreads = getInt(props, "render.meshingThreads", meshingThreads, 0, 8);
        // Configs anteriores a versao 2 salvaram o antigo padrao fixo (2): migra para auto.
        if (props.getProperty("config.version") == null && meshingThreads == 2) meshingThreads = 0;
        enableVolumetricLight = getBool(props, "shader.volumetricLight", enableVolumetricLight);
        enableSkyExtras = getBool(props, "shader.skyExtras", enableSkyExtras);
        enableDof = getBool(props, "shader.dof", enableDof);
        dofStrength = getInt(props, "shader.dofStrength", dofStrength, 1, 10);
        enableMotionBlur = getBool(props, "shader.motionBlur", enableMotionBlur);
        motionBlurStrength = getInt(props, "shader.motionBlurStrength", motionBlurStrength, 10, 100);
        shadowSamples = getInt(props, "shader.shadowSamples", shadowSamples, 6, 24);
        shadowSoftness = getInt(props, "shader.shadowSoftness", shadowSoftness, 0, 300);
        cloudShadowStrength = getInt(props, "shader.cloudShadow", cloudShadowStrength, 0, 100);
        enableEntityShadows = getBool(props, "shader.entityShadows", enableEntityShadows);
        enableGtao = getBool(props, "shader.gtao", enableGtao);
        gtaoSlices = getInt(props, "shader.gtaoSlices", gtaoSlices, 1, 4);
        vlSteps = getInt(props, "shader.vlSteps", vlSteps, 6, 24);
        blockLightIntensity = getInt(props, "shader.blockLight", blockLightIntensity, 25, 200);
        emissionIntensity = getInt(props, "shader.emission", emissionIntensity, 0, 200);
        enableColoredLight = getBool(props, "shader.coloredLight", enableColoredLight);
        coloredLightRange = getInt(props, "shader.coloredLightRange", coloredLightRange, 8, 64);
        handheldLight = getInt(props, "shader.handheldLight", handheldLight, 0, 2);
        cloudQuality = getInt(props, "shader.cloudQuality", cloudQuality, 0, 3);
        enableCirrus = getBool(props, "shader.cirrus", enableCirrus);
        enableAurora = getBool(props, "shader.aurora", enableAurora);
        enableRainbow = getBool(props, "shader.rainbow", enableRainbow);
        enableSsr = getBool(props, "shader.ssr", enableSsr);
        ssrSteps = getInt(props, "shader.ssrSteps", ssrSteps, 8, 48);
        refractionStrength = getInt(props, "shader.refraction", refractionStrength, 0, 200);
        waveDetail = getInt(props, "shader.waveDetail", waveDetail, 1, 6);
        waterTurbidity = getInt(props, "shader.waterTurbidity", waterTurbidity, 0, 200);
        waveStrength = getInt(props, "shader.waveStrength", waveStrength, 0, 200);
        enableFxaa = getBool(props, "shader.fxaa", enableFxaa);
        enableBloom = getBool(props, "shader.bloom", enableBloom);
        bloomIntensity = getInt(props, "shader.bloomIntensity", bloomIntensity, 0, 300);
        exposureBias = getInt(props, "shader.exposureBias", exposureBias, -8, 8);
        saturation = getInt(props, "shader.saturation", saturation, 0, 200);
        contrast = getInt(props, "shader.contrast", contrast, 80, 150);

        enableLodRenderer = getBool(props, "lod.enabled", enableLodRenderer);
        lodDistanceChunks = getInt(props, "lod.distanceChunks", lodDistanceChunks, 16, 256);
        lodQuality = getInt(props, "lod.quality", lodQuality, 0, 3);
        lodGenMode = getInt(props, "lod.generation", lodGenMode, 0, 2);
        enableLodOcclusion = getBool(props, "lod.occlusion", enableLodOcclusion);
        enableLodOcclusionDebug = getBool(props, "lod.occlusionDebug", enableLodOcclusionDebug);
        lodFeaturesRange = getInt(props, "lod.featuresRange", lodFeaturesRange, 16, 96);

        debugAsm = getBool(props, "debug.asm", debugAsm);
        debugGlErrors = getBool(props, "debug.glErrors", debugGlErrors);

        loaded = true;
        save();
    }

    public static synchronized void save() {
        if (configFile == null) return;
        Properties props = new Properties();
        props.setProperty("cpu.enabled", String.valueOf(enableCpuOpts));
        props.setProperty("cpu.entityActivation", String.valueOf(enableEntityActivation));
        props.setProperty("cpu.entityActivationRange", String.valueOf(entityActivationRange));
        props.setProperty("cpu.aiThrottling", String.valueOf(enableAiThrottling));
        props.setProperty("cpu.fastEntityLists", String.valueOf(enableFastEntityLists));

        props.setProperty("chunk.enabled", String.valueOf(enableChunkOpts));
        props.setProperty("chunk.asyncIO", String.valueOf(enableAsyncChunkIO));
        props.setProperty("chunk.ioThreads", String.valueOf(ioThreads));
        props.setProperty("chunk.sendBudgetMs", String.valueOf(chunkSendBudgetMs));

        props.setProperty("render.glEnabled", String.valueOf(enableGlRenderer));
        props.setProperty("render.caveCulling", String.valueOf(enableCaveCulling));
        props.setProperty("render.smartAnimations", String.valueOf(enableSmartAnimations));
        props.setProperty("render.particleCulling", String.valueOf(enableParticleCulling));
        props.setProperty("render.shaders", String.valueOf(enableShaders));
        props.setProperty("render.shadowDistance", String.valueOf(shadowDistance));
        props.setProperty("render.shadowResolution", String.valueOf(shadowResolution));
        props.setProperty("config.version", String.valueOf(CONFIG_VERSION));
        props.setProperty("render.meshingThreads", String.valueOf(meshingThreads));
        props.setProperty("shader.volumetricLight", String.valueOf(enableVolumetricLight));
        props.setProperty("shader.skyExtras", String.valueOf(enableSkyExtras));
        props.setProperty("shader.dof", String.valueOf(enableDof));
        props.setProperty("shader.dofStrength", String.valueOf(dofStrength));
        props.setProperty("shader.motionBlur", String.valueOf(enableMotionBlur));
        props.setProperty("shader.motionBlurStrength", String.valueOf(motionBlurStrength));
        props.setProperty("shader.shadowSamples", String.valueOf(shadowSamples));
        props.setProperty("shader.shadowSoftness", String.valueOf(shadowSoftness));
        props.setProperty("shader.cloudShadow", String.valueOf(cloudShadowStrength));
        props.setProperty("shader.entityShadows", String.valueOf(enableEntityShadows));
        props.setProperty("shader.gtao", String.valueOf(enableGtao));
        props.setProperty("shader.gtaoSlices", String.valueOf(gtaoSlices));
        props.setProperty("shader.vlSteps", String.valueOf(vlSteps));
        props.setProperty("shader.blockLight", String.valueOf(blockLightIntensity));
        props.setProperty("shader.emission", String.valueOf(emissionIntensity));
        props.setProperty("shader.coloredLight", String.valueOf(enableColoredLight));
        props.setProperty("shader.coloredLightRange", String.valueOf(coloredLightRange));
        props.setProperty("shader.handheldLight", String.valueOf(handheldLight));
        props.setProperty("shader.cloudQuality", String.valueOf(cloudQuality));
        props.setProperty("shader.cirrus", String.valueOf(enableCirrus));
        props.setProperty("shader.aurora", String.valueOf(enableAurora));
        props.setProperty("shader.rainbow", String.valueOf(enableRainbow));
        props.setProperty("shader.ssr", String.valueOf(enableSsr));
        props.setProperty("shader.ssrSteps", String.valueOf(ssrSteps));
        props.setProperty("shader.refraction", String.valueOf(refractionStrength));
        props.setProperty("shader.waveDetail", String.valueOf(waveDetail));
        props.setProperty("shader.waterTurbidity", String.valueOf(waterTurbidity));
        props.setProperty("shader.waveStrength", String.valueOf(waveStrength));
        props.setProperty("shader.fxaa", String.valueOf(enableFxaa));
        props.setProperty("shader.bloom", String.valueOf(enableBloom));
        props.setProperty("shader.bloomIntensity", String.valueOf(bloomIntensity));
        props.setProperty("shader.exposureBias", String.valueOf(exposureBias));
        props.setProperty("shader.saturation", String.valueOf(saturation));
        props.setProperty("shader.contrast", String.valueOf(contrast));

        props.setProperty("lod.enabled", String.valueOf(enableLodRenderer));
        props.setProperty("lod.distanceChunks", String.valueOf(lodDistanceChunks));
        props.setProperty("lod.quality", String.valueOf(lodQuality));
        props.setProperty("lod.generation", String.valueOf(lodGenMode));
        props.setProperty("lod.occlusion", String.valueOf(enableLodOcclusion));
        props.setProperty("lod.occlusionDebug", String.valueOf(enableLodOcclusionDebug));
        props.setProperty("lod.featuresRange", String.valueOf(lodFeaturesRange));

        props.setProperty("debug.asm", String.valueOf(debugAsm));
        props.setProperty("debug.glErrors", String.valueOf(debugGlErrors));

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