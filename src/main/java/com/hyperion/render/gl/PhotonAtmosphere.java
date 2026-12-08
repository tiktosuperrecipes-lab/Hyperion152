package com.hyperion.render.gl;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.imageio.ImageIO;
import com.hyperion.core.HyperionConfig;
import com.hyperion.render.lod.LodRenderer;
import net.minecraft.block.material.Material;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.EntityLiving;
import net.minecraft.util.MathHelper;
import net.minecraft.world.EnumSkyBlock;
import net.minecraft.world.World;
import net.minecraft.world.biome.BiomeGenBase;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;

/**
 * Estado por quadro e texturas do ceu/nevoa/nuvens no estilo Photon
 * (porte parcial do Photon Shaders v1.4, uso pessoal; licenca em /hyperion/photon/LICENSE.txt).
 */
public final class PhotonAtmosphere {

    private static final Logger LOG = Logger.getLogger("HyperionGL");
    private static final String BASE = "/hyperion/photon/";

    // Normal do plano da orbita do sol (mesma inclinacao/rotacao do ShadowRenderer).
    private static final float AXIS_X = -ShadowRenderer.SUN_COS_TILT * ShadowRenderer.SUN_SIN_YAW;
    private static final float AXIS_Y = -ShadowRenderer.SUN_SIN_TILT;
    private static final float AXIS_Z = ShadowRenderer.SUN_COS_TILT * ShadowRenderer.SUN_COS_YAW;

    private static int lutTex = 0, noiseTex = 0, bubblyTex = 0, swirleyTex = 0;
    private static boolean texTried = false, texValid = false;
    private static boolean active = false;

    private static float sunX = 0.0F, sunY = 1.0F, sunZ = 0.0F;
    private static float wSunrise = 0.0F, wNoon = 1.0F, wSunset = 0.0F, wMidnight = 0.0F;
    private static float worldAge = 0.0F, rain = 0.0F, wetness = 0.0F, eyeSky = 1.0F;
    private static boolean underwater = false, skyless = false;
    private static float biomeT = 0.6F, biomeH = -0.2F;
    private static float moonPhase = 0.0F, farDist = 256.0F, lightning = 0.0F;
    private static long lastNs = 0L;

    private static final FloatBuffer CLEAR_BUF = BufferUtils.createFloatBuffer(16);

    private PhotonAtmosphere() {
    }

    public static boolean isActive() { return active; }
    public static boolean isUnderwaterSky() { return underwater && !skyless; }
    public static float getFarDist() { return farDist; }
    public static boolean hasNoiseTexture() { return noiseTex != 0; }

    public static void reset() {
        if (lutTex != 0) { GL11.glDeleteTextures(lutTex); lutTex = 0; }
        if (noiseTex != 0) { GL11.glDeleteTextures(noiseTex); noiseTex = 0; }
        if (bubblyTex != 0) { GL11.glDeleteTextures(bubblyTex); bubblyTex = 0; }
        if (swirleyTex != 0) { GL11.glDeleteTextures(swirleyTex); swirleyTex = 0; }
        texTried = false; texValid = false; active = false; lastNs = 0L;
    }

    /** Decide no inicio do quadro se o ceu/nevoa do Photon substituem os vanilla. */
    public static void beginFrame(Minecraft mc) {
        active = false;
        World world = mc.theWorld;
        EntityLiving viewer = mc.renderViewEntity;
        if (world == null || viewer == null || world.provider == null) return;
        boolean tex = ensureTextures(); // ruido tambem usado no ceu do End
        if (world.provider.hasNoSky) return;
        if (viewer.isInsideOfMaterial(Material.water) || viewer.isInsideOfMaterial(Material.lava)) return;
        active = tex;
    }

    public static void endFrame() { active = false; }

    public static void update(Minecraft mc, World world, EntityLiving viewer, float pt) {
        long now = System.nanoTime();
        float dt = lastNs == 0L ? 0.0F : Math.min(0.25F, (now - lastNs) / 1.0e9F);
        lastNs = now;

        double theta = (double) world.getCelestialAngle(pt) * (Math.PI * 2.0D);
        float rawX = (float) -Math.sin(theta);
        float rawY = (float) Math.cos(theta);
        float sz1 = rawY * ShadowRenderer.SUN_SIN_TILT;
        sunX = rawX * ShadowRenderer.SUN_COS_YAW - sz1 * ShadowRenderer.SUN_SIN_YAW;
        sunY = rawY * ShadowRenderer.SUN_COS_TILT;
        sunZ = rawX * ShadowRenderer.SUN_SIN_YAW + sz1 * ShadowRenderer.SUN_COS_YAW;

        float meFade = sunY < 0.18F ? 0.37F + 1.2F * Math.max(0.0F, -sunY) : 1.7F;
        float meWeight = clamp01(1.0F - meFade * Math.abs(sunY - 0.18F));
        meWeight *= meWeight;
        boolean morning = rawX > 0.0F;
        wSunrise = morning ? meWeight : 0.0F;
        wSunset = morning ? 0.0F : meWeight;
        wNoon = sunY > 0.0F ? 1.0F - meWeight : 0.0F;
        wMidnight = sunY < 0.0F ? 1.0F - meWeight : 0.0F;

        worldAge = ((float) (world.getWorldTime() % (128L * 24000L)) + pt) / 20.0F;
        rain = world.getRainStrength(pt);
        wetness = approach(wetness, rain, dt, rain > wetness ? 30.0F : 10.0F);
        lightning = world.lastLightningBolt > 0 ? 1.0F : Math.max(0.0F, lightning - dt / 0.75F);

        int ex = MathHelper.floor_double(viewer.posX);
        int ey = MathHelper.floor_double(viewer.posY);
        int ez = MathHelper.floor_double(viewer.posZ);
        float sky = ey > 255 ? 1.0F : ey < 0 ? 0.0F : world.getSavedLightValue(EnumSkyBlock.Sky, ex, ey, ez) / 15.0F;
        underwater = viewer.isInsideOfMaterial(Material.water);
        skyless = world.provider == null || world.provider.hasNoSky;
        if (underwater && ey >= 0 && ey < 255) {
            // Agua do 1.5.2 apaga 3 niveis por bloco; como no Photon (1 por bloco): luz da superficie - profundidade.
            int d = 0;
            while (d < 16 && ey + d < 255 && world.getBlockMaterial(ex, ey + d, ez) == Material.water) d++;
            sky = Math.max(0.0F, world.getSavedLightValue(EnumSkyBlock.Sky, ex, ey + d, ez) - d) / 15.0F;
        }
        eyeSky = approach(eyeSky, sky, dt, 0.7F);
        BiomeGenBase biome = world.getBiomeGenForCoords(ex, ez);
        if (biome != null) {
            biomeT = approach(biomeT, biome.temperature * 2.0F - 1.0F, dt, 20.0F);
            biomeH = approach(biomeH, biome.rainfall * 2.0F - 1.0F, dt, 20.0F);
        }
        moonPhase = (float) world.getMoonPhase();
        farDist = LodRenderer.isActive()
                ? Math.max(256.0F, HyperionConfig.lodDistanceChunks * 16.0F)
                : Math.max(2, 16 >> mc.gameSettings.renderDistance) * 16.0F;
    }

    public static void applyUniforms(ShaderProgram sh, int lutUnit, int noiseUnit) {
        sh.setUniform3f("u_SunDir", sunX, sunY, sunZ);
        sh.setUniform3f("u_OrbitAxis", AXIS_X, AXIS_Y, AXIS_Z);
        sh.setUniform4f("u_TimeW", wSunrise, wNoon, wSunset, wMidnight);
        sh.setUniform1f("u_MoonPhase", moonPhase);
        sh.setUniform1f("u_WorldAge", worldAge);
        sh.setUniform1f("u_Rain", rain);
        sh.setUniform1f("u_Wetness", wetness);
        sh.setUniform1f("u_Lightning", lightning);
        sh.setUniform1f("u_EyeSkylight", eyeSky);
        sh.setUniform1i("u_Underwater", underwater ? 1 : 0);
        sh.setUniform1f("u_FrameTime", TerrainRenderer.getTimeSec());
        sh.setUniform2f("u_Biome", biomeT, biomeH);
        sh.setUniform1i("u_ScatterLut", lutUnit);
        sh.setUniform1i("u_NoiseTex", noiseUnit);
    }

    /** Liga as texturas nas unidades pedidas (unidade < 0 = nao liga). */
    public static void bindTextures(int lutUnit, int bubblyUnit, int swirleyUnit, int noiseUnit) {
        bind(lutUnit, GL12.GL_TEXTURE_3D, lutTex);
        bind(bubblyUnit, GL12.GL_TEXTURE_3D, bubblyTex);
        bind(swirleyUnit, GL12.GL_TEXTURE_3D, swirleyTex);
        bind(noiseUnit, GL11.GL_TEXTURE_2D, noiseTex);
    }

    public static void unbindTextures(int firstUnit, int lastUnit) {
        for (int u = firstUnit; u <= lastUnit; u++) {
            GL13.glActiveTexture(GL13.GL_TEXTURE0 + u);
            GL11.glBindTexture(GL12.GL_TEXTURE_3D, 0);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        }
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
    }

    /** Limpa a cor da cena para preto antes do terreno: o ceu e desenhado no composite. */
    public static void clearSceneColor() {
        if (!active) return;
        CLEAR_BUF.clear();
        GL11.glGetFloat(GL11.GL_COLOR_CLEAR_VALUE, CLEAR_BUF);
        GL11.glClearColor(0.0F, 0.0F, 0.0F, 0.0F);
        GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
        GL11.glClearColor(CLEAR_BUF.get(0), CLEAR_BUF.get(1), CLEAR_BUF.get(2), CLEAR_BUF.get(3));
    }

    /** Chuva/neve sem escrita de profundidade: viram sobreposicao do ceu no composite. */
    public static void setRainDepthWrite(boolean begin) {
        if (active) GL11.glDepthMask(!begin);
    }

    private static void bind(int unit, int target, int tex) {
        if (unit < 0) return;
        GL13.glActiveTexture(GL13.GL_TEXTURE0 + unit);
        GL11.glBindTexture(target, tex);
    }

    private static boolean ensureTextures() {
        if (texTried) return texValid;
        texTried = true;
        int prevAlign = GL11.glGetInteger(GL11.GL_UNPACK_ALIGNMENT);
        try {
            GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 1);
            lutTex = create3D(readAll(BASE + "scattering.dat", 32 * 64 * 32 * 6), 32, 64, 32,
                    GL30.GL_RGB16F, GL11.GL_RGB, GL30.GL_HALF_FLOAT, GL12.GL_CLAMP_TO_EDGE);
            bubblyTex = create3D(readAll(BASE + "worley_bubbly.dat", 64 * 64 * 64), 64, 64, 64,
                    GL30.GL_R8, GL11.GL_RED, GL11.GL_UNSIGNED_BYTE, GL11.GL_REPEAT);
            swirleyTex = create3D(readAll(BASE + "worley_swirley.dat", 64 * 64 * 64), 64, 64, 64,
                    GL30.GL_R8, GL11.GL_RED, GL11.GL_UNSIGNED_BYTE, GL11.GL_REPEAT);
            noiseTex = createNoise(BASE + "noise.png");
            texValid = true;
        } catch (Throwable t) {
            LOG.log(Level.SEVERE, "[HyperionGL] Falha ao carregar texturas do ceu (Photon)", t);
            texValid = false;
        } finally {
            GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, prevAlign);
            GL11.glBindTexture(GL12.GL_TEXTURE_3D, 0);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        }
        return texValid;
    }

    private static int create3D(ByteBuffer data, int w, int h, int d, int intFmt, int fmt, int type, int wrap) {
        int id = GL11.glGenTextures();
        GL11.glBindTexture(GL12.GL_TEXTURE_3D, id);
        GL11.glTexParameteri(GL12.GL_TEXTURE_3D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL12.GL_TEXTURE_3D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL12.GL_TEXTURE_3D, GL11.GL_TEXTURE_WRAP_S, wrap);
        GL11.glTexParameteri(GL12.GL_TEXTURE_3D, GL11.GL_TEXTURE_WRAP_T, wrap);
        GL11.glTexParameteri(GL12.GL_TEXTURE_3D, GL12.GL_TEXTURE_WRAP_R, wrap);
        GL12.glTexImage3D(GL12.GL_TEXTURE_3D, 0, intFmt, w, h, d, 0, fmt, type, data);
        return id;
    }

    private static int createNoise(String path) throws IOException {
        InputStream in = PhotonAtmosphere.class.getResourceAsStream(path);
        if (in == null) throw new IOException("Recurso nao encontrado: " + path);
        BufferedImage img;
        try { img = ImageIO.read(in); } finally { in.close(); }
        int w = img.getWidth(), h = img.getHeight();
        int[] argb = img.getRGB(0, 0, w, h, null, 0, w);
        ByteBuffer buf = BufferUtils.createByteBuffer(w * h * 4);
        for (int i = 0; i < argb.length; i++) {
            int p = argb[i];
            buf.put((byte) (p >> 16)).put((byte) (p >> 8)).put((byte) p).put((byte) (p >>> 24));
        }
        buf.flip();
        int id = GL11.glGenTextures();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, id);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL11.GL_REPEAT);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL11.GL_REPEAT);
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, w, h, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, buf);
        return id;
    }

    private static ByteBuffer readAll(String path, int expected) throws IOException {
        InputStream in = PhotonAtmosphere.class.getResourceAsStream(path);
        if (in == null) throw new IOException("Recurso nao encontrado: " + path);
        byte[] data = new byte[expected];
        try {
            int off = 0;
            while (off < expected) {
                int n = in.read(data, off, expected - off);
                if (n < 0) break;
                off += n;
            }
            if (off != expected) throw new IOException("Tamanho inesperado em " + path + ": " + off);
        } finally {
            in.close();
        }
        ByteBuffer buf = BufferUtils.createByteBuffer(expected);
        buf.put(data).flip();
        return buf;
    }

    private static float approach(float cur, float target, float dt, float halfLife) {
        float k = dt <= 0.0F ? 1.0F : 1.0F - (float) Math.pow(0.5D, dt / halfLife);
        return cur + (target - cur) * k;
    }

    private static float clamp01(float v) {
        return v < 0.0F ? 0.0F : (v > 1.0F ? 1.0F : v);
    }
}
