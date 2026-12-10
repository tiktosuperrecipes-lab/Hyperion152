package com.hyperion.asm.patch;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import com.hyperion.core.CpuTimers;
import com.hyperion.core.HyperionConfig;
import com.hyperion.gui.GuiHyperionVideo;
import com.hyperion.render.gl.AnimatedTexTracker;
import com.hyperion.render.gl.GlCapabilities;
import com.hyperion.render.gl.PhotonAtmosphere;
import com.hyperion.render.gl.EntityShading;
import com.hyperion.render.gl.FrameState;
import com.hyperion.render.gl.GpuTimers;
import com.hyperion.render.gl.PostProcessRenderer;
import com.hyperion.render.gl.TerrainRenderer;
import com.hyperion.render.gl.VisibilityCuller;
import com.hyperion.render.lod.LodRenderer;
import net.minecraft.block.Block;
import net.minecraft.block.BlockContainer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.client.renderer.tileentity.TileEntityRenderer;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.boss.IBossDisplayData;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.MathHelper;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.NibbleArray;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

public final class RenderHooks {

    private static final int BTN_CLEAR_LOD_ID = 901;
    private static final int MAX_TE_SEED_PER_SYNC = 4;
    private static final long TE_SEED_BUDGET_NS = 400000L;

    public static volatile boolean asmUpdateRenderersPatched = false;
    public static volatile int hookUpdateCalls = 0;
    public static volatile int loadRenderersHooked = 0;
    public static volatile String rgTeStatus = "pending";

    private static volatile Field guiButtonListField;
    private static volatile Field textureMapTypeField;
    private static volatile Field rgTileEntitiesField;
    private static volatile boolean texTypeChecked = false;
    private static volatile boolean rgTileEntitiesChecked = false;
    private static volatile boolean animatingTerrainAtlas = false;

    private static int teSyncCounter = 0;
    private static int lastTeViewerCx = Integer.MIN_VALUE;
    private static int lastTeViewerCz = Integer.MIN_VALUE;
    private static volatile boolean teForceResync = true;
    private static final Map<Long, Chunk> teSeeded = new HashMap<Long, Chunk>();
    private static final byte[] BLOCK_TE_CAP = new byte[4096];
    private static volatile RenderGlobal lastRenderGlobal;

    private RenderHooks() {
    }

    public static void hookRenderWorldHead() {
        GlCapabilities.init();
        PostProcessRenderer.beginWorldRender();
    }

    /** Antes do glClear de profundidade da mao: guarda o mundo e desenha a mao no pipeline. */
    public static void hookRenderWorldComposite(float partialTicks) {
        EntityShading.end();
        GpuTimers.mark(GpuTimers.MISC);
        PostProcessRenderer.beforeHand();
        EntityShading.begin(true);
    }

    public static void hookRenderWorldTail(float partialTicks) {
        EntityShading.end();
        PostProcessRenderer.endWorldRender(partialTicks);
    }

    public static boolean hookSkipGlErrorCheck(Object mc) {
        return !HyperionConfig.debugGlErrors;
    }

    public static boolean hookShouldHideVanillaClouds() {
        return HyperionConfig.enableGlRenderer && HyperionConfig.enableShaders && PostProcessRenderer.isReady();
    }

    public static boolean hookShouldSkipVanillaSky() {
        return PhotonAtmosphere.isActive();
    }

    public static void hookRainBegin() {
        EntityShading.end();
        PhotonAtmosphere.setRainDepthWrite(true);
    }

    public static boolean hookSkipWaterOverlay() {
        return HyperionConfig.enableShaders && PostProcessRenderer.isReady();
    }

    public static void hookRainEnd() {
        PhotonAtmosphere.setRainDepthWrite(false);
    }

    public static int hookSortAndRender(EntityLiving viewer, int pass, double partialTicks) {
        GlCapabilities.init();
        if (pass == 0) {
            FrameState.beginFrame();
            PhotonAtmosphere.clearSceneColor();
        }
        if (pass == 0) GpuTimers.mark(GpuTimers.SKY);
        if (pass == 0 && HyperionConfig.enableLodRenderer) {
            LodRenderer.render(viewer, partialTicks);
            GpuTimers.mark(GpuTimers.LOD);
        }
        if (pass != 0) EntityShading.end();
        if (HyperionConfig.enableGlRenderer) {
            int res = TerrainRenderer.renderPass(viewer, pass, partialTicks);
            // Entidades, tile entities e particulas (ate o passe translucido) com a iluminacao do Photon.
            if (pass == 0 && res >= 0) EntityShading.begin(false);
            if (res >= 0) return res;
        }
        return -1;
    }

    /** Sem a sombra redonda vanilla quando as entidades ja projetam sombra real no shadow map. */
    public static boolean hookSkipVanillaShadow() {
        return HyperionConfig.enableEntityShadows && TerrainRenderer.isActive()
                && TerrainRenderer.isShadowReadyThisFrame();
    }

    public static boolean hookShouldSkipEntity(Entity entity) {
        if (entity == null || !HyperionConfig.enableGlRenderer || !HyperionConfig.enableCaveCulling
                || !TerrainRenderer.isActive()) {
            return false;
        }
        Minecraft mc = Minecraft.getMinecraft();
        if (mc == null || entity == mc.thePlayer || entity == mc.renderViewEntity) return false;
        if (entity.ignoreFrustumCheck || entity.riddenByEntity != null || entity.ridingEntity != null) return false;
        if (entity instanceof IBossDisplayData) return false;
        EntityLiving viewer = mc.renderViewEntity;
        if (viewer != null) {
            double dx = entity.posX - viewer.posX, dy = entity.posY - viewer.posY, dz = entity.posZ - viewer.posZ;
            if (dx * dx + dy * dy + dz * dz <= 36.0D) return false;
        }
        AxisAlignedBB bb = entity.boundingBox;
        return bb != null && !VisibilityCuller.isBoxVisible(bb);
    }

    public static boolean hookShouldSkipTileEntity(TileEntity te) {
        if (te == null || !HyperionConfig.enableGlRenderer || !HyperionConfig.enableCaveCulling
                || !TerrainRenderer.isActive()) {
            return false;
        }
        return !VisibilityCuller.isTileEntityVisible(te);
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    public static boolean hookUpdateRenderers(RenderGlobal rg, EntityLiving viewer, boolean flag) {
        long t0 = System.nanoTime();
        boolean res = updateRenderersImpl(rg, viewer);
        CpuTimers.add(CpuTimers.TE, System.nanoTime() - t0);
        return res;
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    private static boolean updateRenderersImpl(RenderGlobal rg, EntityLiving viewer) {
        hookUpdateCalls++;
        if (!HyperionConfig.enableGlRenderer || !TerrainRenderer.isActive() || rg == null) return false;
        Minecraft mc = Minecraft.getMinecraft();
        World world = mc != null ? mc.theWorld : null;
        if (world == null || viewer == null) return true;
        List rgTes = getRgTileEntities(rg);
        if (rgTes == null) return true;

        int vcx = MathHelper.floor_double(viewer.posX) >> 4;
        int vcz = MathHelper.floor_double(viewer.posZ) >> 4;
        boolean moved = (vcx != lastTeViewerCx || vcz != lastTeViewerCz);
        if (!teForceResync && !moved && (++teSyncCounter & 7) != 0) return true;

        teForceResync = false;
        lastTeViewerCx = vcx; lastTeViewerCz = vcz; lastRenderGlobal = rg;
        rgTes.clear();

        int radius = Math.min((16 >> mc.gameSettings.renderDistance) + 1, 8);
        int scanned = 0, seeded = 0;
        long seedStart = System.nanoTime();

        for (int r = 0; r <= radius; r++) {
            if (r == 0) {
                int s = syncChunkAt(world, rgTes, vcx, vcz, seeded < MAX_TE_SEED_PER_SYNC
                        && (System.nanoTime() - seedStart) < TE_SEED_BUDGET_NS);
                if (s >= 0) { scanned++; if (s > 0) seeded++; }
                continue;
            }
            for (int dx = -r; dx <= r; dx++) {
                boolean allow = seeded < MAX_TE_SEED_PER_SYNC && (System.nanoTime() - seedStart) < TE_SEED_BUDGET_NS;
                int s1 = syncChunkAt(world, rgTes, vcx + dx, vcz - r, allow);
                if (s1 >= 0) { scanned++; if (s1 > 0) seeded++; }
                allow = seeded < MAX_TE_SEED_PER_SYNC && (System.nanoTime() - seedStart) < TE_SEED_BUDGET_NS;
                int s2 = syncChunkAt(world, rgTes, vcx + dx, vcz + r, allow);
                if (s2 >= 0) { scanned++; if (s2 > 0) seeded++; }
            }
            for (int dz = -r + 1; dz <= r - 1; dz++) {
                boolean allow = seeded < MAX_TE_SEED_PER_SYNC && (System.nanoTime() - seedStart) < TE_SEED_BUDGET_NS;
                int s1 = syncChunkAt(world, rgTes, vcx - r, vcz + dz, allow);
                if (s1 >= 0) { scanned++; if (s1 > 0) seeded++; }
                allow = seeded < MAX_TE_SEED_PER_SYNC && (System.nanoTime() - seedStart) < TE_SEED_BUDGET_NS;
                int s2 = syncChunkAt(world, rgTes, vcx + r, vcz + dz, allow);
                if (s2 >= 0) { scanned++; if (s2 > 0) seeded++; }
            }
        }

        int maxKeep = (radius * 2 + 5) * (radius * 2 + 5);
        if (teSeeded.size() > maxKeep) {
            int limit = radius + 2;
            Iterator<Long> it = teSeeded.keySet().iterator();
            while (it.hasNext()) {
                long k = it.next().longValue();
                int cx = (int) (k >> 32), cz = (int) k;
                if (Math.abs(cx - vcx) > limit || Math.abs(cz - vcz) > limit) it.remove();
            }
        }
        rgTeStatus = "ok:" + rgTes.size() + "/c" + scanned + "+s" + seeded;
        return true;
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    private static int syncChunkAt(World world, List rgTes, int cx, int cz, boolean allowSeed) {
        if (!world.blockExists(cx << 4, 64, cz << 4)) return -1;
        Chunk chunk = world.getChunkFromChunkCoords(cx, cz);
        if (chunk == null) return -1;
        int didSeed = 0;
        if (allowSeed) {
            Long key = Long.valueOf(packChunkKey(cx, cz));
            if (teSeeded.get(key) != chunk) {
                seedChunkTEs(world, chunk);
                teSeeded.put(key, chunk);
                didSeed = 1;
            }
        }
        Map teMap = chunk.chunkTileEntityMap;
        if (teMap != null && !teMap.isEmpty()) {
            for (Object obj : teMap.values()) {
                if (obj instanceof TileEntity) {
                    TileEntity te = (TileEntity) obj;
                    if (TileEntityRenderer.instance.hasSpecialRenderer(te)) rgTes.add(te);
                }
            }
        }
        return didSeed;
    }

    private static void seedChunkTEs(World world, Chunk chunk) {
        ExtendedBlockStorage[] arr;
        try { arr = chunk.getBlockStorageArray(); } catch (Throwable ignored) { return; }
        if (arr == null) return;
        int bx = chunk.xPosition << 4, bz = chunk.zPosition << 4;
        for (int sy = 0; sy < arr.length; sy++) {
            ExtendedBlockStorage ebs = arr[sy];
            if (ebs == null || ebs.isEmpty()) continue;
            byte[] lsb = ebs.getBlockLSBArray();
            if (lsb == null) continue;
            NibbleArray msb = ebs.getBlockMSBArray();
            int by = sy << 4;
            for (int i = 0; i < 4096; i++) {
                int id = lsb[i] & 0xFF;
                if (msb != null) id |= (msb.get(i & 15, (i >> 8) & 15, (i >> 4) & 15) << 8);
                if (id <= 0 || id >= Block.blocksList.length) continue;
                if (id < BLOCK_TE_CAP.length && BLOCK_TE_CAP[id] == 1) continue;
                Block b = Block.blocksList[id];
                if (!mayHaveTileEntity(id, b)) continue;
                int lx = i & 15, lz = (i >> 4) & 15, ly = (i >> 8) & 15;
                if (!b.hasTileEntity(ebs.getExtBlockMetadata(lx, ly, lz))) continue;
                try { world.getBlockTileEntity(bx + lx, by + ly, bz + lz); } catch (Throwable ignored) {}
            }
        }
    }

    private static boolean mayHaveTileEntity(int id, Block b) {
        if (b == null) return false;
        if (id < BLOCK_TE_CAP.length) {
            byte cap = BLOCK_TE_CAP[id];
            if (cap != 0) return cap == 2;
        }
        boolean may = (b instanceof BlockContainer);
        if (!may) {
            Class<?> cls = b.getClass();
            while (cls != null && cls != Block.class && cls != Object.class) {
                try { cls.getDeclaredMethod("hasTileEntity", int.class); may = true; break; }
                catch (NoSuchMethodException e) {
                    try { cls.getDeclaredMethod("hasTileEntity"); may = true; break; }
                    catch (NoSuchMethodException ignored) {}
                }
                cls = cls.getSuperclass();
            }
        }
        if (id < BLOCK_TE_CAP.length) BLOCK_TE_CAP[id] = may ? (byte) 2 : (byte) 1;
        return may;
    }

    private static long packChunkKey(int cx, int cz) { return (((long) cx) << 32) | (cz & 0xFFFFFFFFL); }

    @SuppressWarnings("rawtypes")
    public static String teInstanceInfo(World world, int x, int y, int z) {
        TileEntity te;
        try { te = world.getBlockTileEntity(x, y, z); } catch (Throwable t) { return "inst=err"; }
        if (te == null) return "inst=0";
        boolean special = TileEntityRenderer.instance.hasSpecialRenderer(te);
        boolean inList = false;
        RenderGlobal rg = lastRenderGlobal;
        if (rg != null) {
            List rgTes = getRgTileEntities(rg);
            if (rgTes != null) inList = rgTes.contains(te);
        }
        return "inst=1,special=" + special + ",inList=" + inList;
    }

    public static boolean hookRenderAllRenderers(int pass, double partialTicks) {
        if (!HyperionConfig.enableGlRenderer || pass != 1) return false;
        Minecraft mc = Minecraft.getMinecraft();
        if (mc == null || mc.renderViewEntity == null) return false;
        return TerrainRenderer.renderPass(mc.renderViewEntity, pass, partialTicks) >= 0;
    }

    public static void hookResetRenderers() {
        loadRenderersHooked++;
        TerrainRenderer.reset();
        LodRenderer.reset();
        teForceResync = true;
        teSeeded.clear();
    }

    @SuppressWarnings("rawtypes")
    private static List getRgTileEntities(RenderGlobal rg) {
        if (!rgTileEntitiesChecked) {
            synchronized (RenderHooks.class) {
                if (!rgTileEntitiesChecked) {
                    try { Field f = RenderGlobal.class.getDeclaredField("tileEntities"); f.setAccessible(true); rgTileEntitiesField = f; }
                    catch (Throwable ignored) {}
                    if (rgTileEntitiesField == null) {
                        Field[] fields = RenderGlobal.class.getDeclaredFields();
                        for (int i = 0; i < fields.length; i++) {
                            if (List.class.isAssignableFrom(fields[i].getType()) && Modifier.isPublic(fields[i].getModifiers())) {
                                fields[i].setAccessible(true);
                                rgTileEntitiesField = fields[i];
                                break;
                            }
                        }
                    }
                    rgTeStatus = rgTileEntitiesField != null ? "found" : "missing";
                    rgTileEntitiesChecked = true;
                }
            }
        }
        if (rgTileEntitiesField != null) {
            try { return (List) rgTileEntitiesField.get(rg); } catch (Throwable ignored) {}
        }
        return null;
    }

    public static void hookBeginAtlasUpdate(Object textureMap) {
        if (!texTypeChecked && textureMap != null) {
            try {
                Field[] fields = textureMap.getClass().getDeclaredFields();
                for (int i = 0; i < fields.length; i++) {
                    if (fields[i].getType() == int.class) {
                        fields[i].setAccessible(true);
                        textureMapTypeField = fields[i];
                        break;
                    }
                }
            } catch (Throwable ignored) {}
            texTypeChecked = true;
        }
        animatingTerrainAtlas = false;
        if (textureMapTypeField != null && textureMap != null) {
            try { animatingTerrainAtlas = textureMapTypeField.getInt(textureMap) == 0; } catch (Throwable ignored) {}
        }
    }

    public static void hookEndAtlasUpdate() { animatingTerrainAtlas = false; }

    public static boolean hookShouldSkipSprite(Object sprite) {
        return animatingTerrainAtlas && HyperionConfig.enableGlRenderer && !AnimatedTexTracker.shouldAnimate(sprite);
    }

    /** Substitui a tela de video vanilla pelo menu unificado, voltando para a tela que a abriu. */
    public static void hookVideoGuiInit(GuiScreen screen) {
        GuiScreen parent = null;
        Field[] fields = screen.getClass().getDeclaredFields();
        for (int i = 0; i < fields.length; i++) {
            if (GuiScreen.class.isAssignableFrom(fields[i].getType())) {
                try {
                    fields[i].setAccessible(true);
                    parent = (GuiScreen) fields[i].get(screen);
                } catch (Throwable ignored) {}
                break;
            }
        }
        Minecraft.getMinecraft().displayGuiScreen(new GuiHyperionVideo(parent));
    }

    public static boolean hookVideoGuiAction(GuiScreen screen, GuiButton button) {
        return false;
    }

    public static void hookIngameMenuInit(GuiScreen screen) {
        addScreenButton(screen, new GuiButton(BTN_CLEAR_LOD_ID, screen.width - 118, 6, 112, 20, "Apagar Cache LOD"));
    }

    public static boolean hookIngameMenuAction(GuiScreen screen, GuiButton button) {
        if (button != null && button.id == BTN_CLEAR_LOD_ID) {
            int deleted = LodRenderer.clearCache();
            button.displayString = "\u00a7aCache apagado (" + deleted + ")";
            return true;
        }
        return false;
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    private static void addScreenButton(GuiScreen screen, GuiButton button) {
        try {
            if (guiButtonListField == null) {
                Field[] fields = GuiScreen.class.getDeclaredFields();
                for (int i = 0; i < fields.length; i++) {
                    if (List.class.isAssignableFrom(fields[i].getType())) {
                        fields[i].setAccessible(true);
                        guiButtonListField = fields[i];
                        break;
                    }
                }
            }
            if (guiButtonListField == null) return;
            List buttons = (List) guiButtonListField.get(screen);
            if (buttons != null) buttons.add(button);
        } catch (Throwable ignored) {}
    }
}