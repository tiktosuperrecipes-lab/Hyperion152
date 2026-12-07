package com.hyperion.gui;

import com.hyperion.core.HyperionConfig;
import com.hyperion.core.HyperionStats;
import com.hyperion.render.gl.ShadowRenderer;
import com.hyperion.render.gl.TerrainRenderer;
import com.hyperion.render.lod.LodRenderer;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;

public class GuiHyperionVideo extends GuiScreen {

    private static final int TAB_RENDER = 0;
    private static final int TAB_CPU_CHUNK = 1;
    private static final int TAB_LOD = 2;

    private final GuiScreen parent;
    private int activeTab = TAB_RENDER;

    private GuiOptionWidgets.ToggleButton btnGlRenderer;
    private GuiOptionWidgets.ToggleButton btnSmartAnim;
    private GuiOptionWidgets.ToggleButton btnCaveCull;
    private GuiOptionWidgets.IntSliderButton sldMeshThreads;
    private GuiOptionWidgets.ToggleButton btnShaders;
    private GuiOptionWidgets.IntSliderButton sldShadowDist;
    private GuiOptionWidgets.IntSliderButton sldShadowRes;

    private GuiOptionWidgets.ToggleButton btnCpuOpts;
    private GuiOptionWidgets.ToggleButton btnEntityAct;
    private GuiOptionWidgets.IntSliderButton sldActRange;
    private GuiOptionWidgets.ToggleButton btnAsyncChunk;

    private GuiOptionWidgets.ToggleButton btnLodEnabled;
    private GuiOptionWidgets.IntSliderButton sldLodDist;
    private GuiButton btnClearLodCache;

    public GuiHyperionVideo(GuiScreen parent) {
        this.parent = parent;
    }

    @Override
    @SuppressWarnings("unchecked")
    public void initGui() {
        this.buttonList.clear();

        int tabW = 100;
        int startX = this.width / 2 - 154;
        this.buttonList.add(new GuiButton(10, startX, 28, tabW, 20, "Render & GL"));
        this.buttonList.add(new GuiButton(11, startX + 104, 28, tabW, 20, "CPU & Chunks"));
        this.buttonList.add(new GuiButton(12, startX + 208, 28, tabW, 20, "LODs (DH)"));

        int colLeft = this.width / 2 - 155;
        int colRight = this.width / 2 + 5;
        int y0 = 64;

        if (activeTab == TAB_RENDER) {
            btnGlRenderer = new GuiOptionWidgets.ToggleButton(100, colLeft, y0, 150, 20, "OpenGL 3.3+", HyperionConfig.enableGlRenderer);
            btnSmartAnim = new GuiOptionWidgets.ToggleButton(101, colRight, y0, 150, 20, "Smart Anim", HyperionConfig.enableSmartAnimations);
            btnCaveCull = new GuiOptionWidgets.ToggleButton(102, colLeft, y0 + 28, 150, 20, "Cave Culling", HyperionConfig.enableCaveCulling);
            sldMeshThreads = new GuiOptionWidgets.IntSliderButton(103, colRight, y0 + 28, 150, 20, "Mesh Threads", "", 1, 8, 1, HyperionConfig.meshingThreads);
            btnShaders = new GuiOptionWidgets.ToggleButton(104, colLeft, y0 + 56, 150, 20, "Shaders", HyperionConfig.enableShaders);
            sldShadowDist = new GuiOptionWidgets.IntSliderButton(105, colRight, y0 + 56, 150, 20, "Dist Sombras", "m", 24, 128, 8, HyperionConfig.shadowDistance);
            sldShadowRes = new GuiOptionWidgets.IntSliderButton(106, colLeft, y0 + 84, 310, 20, "Qual. Sombras", "px", 512, 2048, 512, HyperionConfig.shadowResolution);

            this.buttonList.add(btnGlRenderer);
            this.buttonList.add(btnSmartAnim);
            this.buttonList.add(btnCaveCull);
            this.buttonList.add(sldMeshThreads);
            this.buttonList.add(btnShaders);
            this.buttonList.add(sldShadowDist);
            this.buttonList.add(sldShadowRes);
        } else if (activeTab == TAB_CPU_CHUNK) {
            btnCpuOpts = new GuiOptionWidgets.ToggleButton(200, colLeft, y0, 150, 20, "CPU / AI Opts", HyperionConfig.enableCpuOpts);
            btnEntityAct = new GuiOptionWidgets.ToggleButton(201, colRight, y0, 150, 20, "Entity Range", HyperionConfig.enableEntityActivation);
            sldActRange = new GuiOptionWidgets.IntSliderButton(202, colLeft, y0 + 28, 150, 20, "AI Range", "m", 12, 96, 4, HyperionConfig.entityActivationRange);
            btnAsyncChunk = new GuiOptionWidgets.ToggleButton(203, colRight, y0 + 28, 150, 20, "Async Chunks", HyperionConfig.enableAsyncChunkIO);

            this.buttonList.add(btnCpuOpts);
            this.buttonList.add(btnEntityAct);
            this.buttonList.add(sldActRange);
            this.buttonList.add(btnAsyncChunk);
        } else {
            btnLodEnabled = new GuiOptionWidgets.ToggleButton(300, colLeft, y0, 150, 20, "LODs Ativos", HyperionConfig.enableLodRenderer);
            sldLodDist = new GuiOptionWidgets.IntSliderButton(301, colRight, y0, 150, 20, "Dist LOD", " ch", 16, 192, 8, HyperionConfig.lodDistanceChunks);
            btnClearLodCache = new GuiButton(302, colLeft, y0 + 28, 310, 20, "Apagar Cache LOD");

            this.buttonList.add(btnLodEnabled);
            this.buttonList.add(sldLodDist);
            this.buttonList.add(btnClearLodCache);
        }

        this.buttonList.add(new GuiButton(2000, this.width / 2 - 100, this.height - 28, 200, 20, "Concluido"));
    }

    @Override
    protected void actionPerformed(GuiButton btn) {
        if (!btn.enabled) return;
        if (btn.id == 10) { applySliders(); activeTab = TAB_RENDER; initGui(); return; }
        if (btn.id == 11) { applySliders(); activeTab = TAB_CPU_CHUNK; initGui(); return; }
        if (btn.id == 12) { applySliders(); activeTab = TAB_LOD; initGui(); return; }
        if (btn.id == 2000) { applySliders(); HyperionConfig.save(); this.mc.displayGuiScreen(parent); return; }

        if (btn == btnClearLodCache) {
            int deleted = LodRenderer.clearCache();
            btnClearLodCache.displayString = "\u00a7aCache LOD apagado (" + deleted + " arq.)";
            return;
        }

        if (btn == btnGlRenderer) {
            HyperionConfig.enableGlRenderer = btnGlRenderer.toggle();
            TerrainRenderer.reset();
        } else if (btn == btnSmartAnim) {
            HyperionConfig.enableSmartAnimations = btnSmartAnim.toggle();
        } else if (btn == btnCaveCull) {
            HyperionConfig.enableCaveCulling = btnCaveCull.toggle();
        } else if (btn == btnShaders) {
            HyperionConfig.enableShaders = btnShaders.toggle();
            if (!HyperionConfig.enableShaders) ShadowRenderer.reset();
        } else if (btn == btnCpuOpts) {
            HyperionConfig.enableCpuOpts = btnCpuOpts.toggle();
        } else if (btn == btnEntityAct) {
            HyperionConfig.enableEntityActivation = btnEntityAct.toggle();
        } else if (btn == btnAsyncChunk) {
            HyperionConfig.enableAsyncChunkIO = btnAsyncChunk.toggle();
        } else if (btn == btnLodEnabled) {
            HyperionConfig.enableLodRenderer = btnLodEnabled.toggle();
            if (!HyperionConfig.enableLodRenderer) LodRenderer.reset();
        }
        HyperionConfig.save();
    }

    @Override
    protected void mouseMovedOrUp(int mouseX, int mouseY, int which) {
        super.mouseMovedOrUp(mouseX, mouseY, which);
        if (which == 0) { applySliders(); HyperionConfig.save(); }
    }

    private void applySliders() {
        if (sldMeshThreads != null) HyperionConfig.meshingThreads = sldMeshThreads.getValue();
        if (sldShadowDist != null) HyperionConfig.shadowDistance = sldShadowDist.getValue();
        if (sldShadowRes != null) HyperionConfig.shadowResolution = sldShadowRes.getValue();
        if (sldActRange != null) HyperionConfig.entityActivationRange = sldActRange.getValue();
        if (sldLodDist != null) HyperionConfig.lodDistanceChunks = sldLodDist.getValue();
    }

    @Override
    public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        this.drawDefaultBackground();
        this.drawCenteredString(this.fontRenderer, "\u00a7bHyperion 1.5.2 \u00a7f- Configuracoes Avancadas", this.width / 2, 10, 0xFFFFFF);
        this.drawCenteredString(this.fontRenderer, "\u00a77GL: " + HyperionStats.glTierInfo, this.width / 2, this.height - 46, 0xAAAAAA);
        super.drawScreen(mouseX, mouseY, partialTicks);
    }
}