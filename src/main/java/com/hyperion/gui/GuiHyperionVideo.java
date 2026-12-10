package com.hyperion.gui;

import java.util.ArrayList;
import java.util.List;
import com.hyperion.core.HyperionConfig;
import com.hyperion.gui.option.Option;
import com.hyperion.gui.option.OptionPage;
import com.hyperion.gui.pages.HyperionPages;
import com.hyperion.gui.pages.ShaderPage;
import com.hyperion.gui.pages.VanillaPage;
import com.hyperion.render.gl.ShaderDefines;
import com.hyperion.render.gl.ShaderProgram;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.ScaledResolution;
import org.lwjgl.input.Mouse;

/**
 * Menu de video unificado (substitui o GuiVideoSettings vanilla): abas, lista rolavel,
 * descricoes ao passar o mouse e alteracoes pendentes ate "Aplicar".
 */
public class GuiHyperionVideo extends GuiScreen {

    private static final int ID_UNDO = 1;
    private static final int ID_APPLY = 2;
    private static final int ID_DONE = 3;
    private static final int TAB_Y = 20;
    private static final int TAB_H = 16;
    private static final int LIST_W = 320;
    private static final int TOOLTIP_SPACE = 200;

    private static int lastTab = 0;

    private final GuiScreen parent;
    private final List<OptionPage> pages = new ArrayList<OptionPage>();
    private final List<Option> options = new ArrayList<Option>();
    private final OptionList list;
    private GuiButton btnUndo;
    private GuiButton btnApply;
    private String status;

    public GuiHyperionVideo(GuiScreen parent) {
        this.parent = parent;
        Minecraft mc = Minecraft.getMinecraft();
        HyperionPages hp = new HyperionPages();
        pages.add(VanillaPage.build(mc, hp.photonActive()));
        pages.add(hp.performance());
        pages.add(hp.lod());
        pages.add(ShaderPage.build(hp.shaders));
        pages.add(hp.advanced());
        for (int i = 0; i < pages.size(); i++) {
            List<Object> entries = pages.get(i).entries();
            for (int j = 0; j < entries.size(); j++) {
                Object e = entries.get(j);
                if (e instanceof Option && !options.contains(e)) options.add((Option) e);
            }
        }
        if (lastTab >= pages.size()) lastTab = 0;
        list = new OptionList(mc);
        list.setPage(pages.get(lastTab));
    }

    @Override
    @SuppressWarnings("unchecked")
    public void initGui() {
        this.buttonList.clear();
        int bw = Math.min(100, (this.width - 16) / 3);
        int x = this.width / 2 - (bw * 3 + 8) / 2;
        int y = this.height - 26;
        btnUndo = new GuiButton(ID_UNDO, x, y, bw, 20, Lang.t("Desfazer", "Undo"));
        btnApply = new GuiButton(ID_APPLY, x + bw + 4, y, bw, 20, Lang.t("Aplicar", "Apply"));
        this.buttonList.add(btnUndo);
        this.buttonList.add(btnApply);
        this.buttonList.add(new GuiButton(ID_DONE, x + (bw + 4) * 2, y, bw, 20, Lang.t("Concluído", "Done")));

        // Com espaco sobrando a lista vai para a esquerda e a descricao fica fixa a direita (como no Sodium).
        int listW = Math.min(LIST_W, this.width - 24);
        int left = this.width >= LIST_W + TOOLTIP_SPACE + 40
                ? (this.width - LIST_W - TOOLTIP_SPACE) / 2
                : (this.width - listW) / 2;
        list.setBounds(left, TAB_Y + TAB_H + 6, left + listW, this.height - 40);
    }

    @Override
    protected void actionPerformed(GuiButton btn) {
        if (!btn.enabled) return;
        if (btn.id == ID_UNDO) {
            for (int i = 0; i < options.size(); i++) options.get(i).revert();
            status = null;
        } else if (btn.id == ID_APPLY) {
            applyAll();
        } else if (btn.id == ID_DONE) {
            close();
        }
    }

    private void close() {
        applyAll();
        this.mc.displayGuiScreen(parent);
    }

    private void applyAll() {
        String definesBefore = ShaderDefines.build();
        boolean any = false;
        boolean restart = false;
        for (int i = 0; i < options.size(); i++) {
            Option o = options.get(i);
            if (!o.isDirty()) continue;
            any = true;
            restart |= o.needsRestart();
            o.apply();
        }
        if (!any) return;
        HyperionConfig.save();
        this.mc.gameSettings.saveOptions();
        // Recompila os shaders so aqui (Aplicar/Concluido), e so se algum #define mudou.
        if (!definesBefore.equals(ShaderDefines.build())) ShaderProgram.reloadAll();
        for (int i = 0; i < options.size(); i++) options.get(i).revert();
        status = restart ? Lang.t("§6Algumas alterações só terão efeito depois de reiniciar o jogo.", "§6Some changes will only take effect after restarting the game.") : Lang.t("§aAlterações aplicadas.", "§aChanges applied.");

        // Escala da interface ou tela cheia mudam a resolucao da GUI.
        ScaledResolution sr = new ScaledResolution(this.mc.gameSettings, this.mc.displayWidth, this.mc.displayHeight);
        if (sr.getScaledWidth() != this.width || sr.getScaledHeight() != this.height) {
            this.setWorldAndResolution(this.mc, sr.getScaledWidth(), sr.getScaledHeight());
        }
    }

    @Override
    protected void keyTyped(char c, int key) {
        if (key == 1) close();
    }

    @Override
    protected void mouseClicked(int mouseX, int mouseY, int button) {
        super.mouseClicked(mouseX, mouseY, button);
        int tab = tabAt(mouseX, mouseY);
        if (tab >= 0) {
            if (tab != lastTab) {
                lastTab = tab;
                list.setPage(pages.get(tab));
                this.mc.sndManager.playSoundFX("random.click", 1.0F, 1.0F);
            }
            return;
        }
        if (list.mouseClicked(mouseX, mouseY, button)) status = null;
    }

    @Override
    protected void mouseMovedOrUp(int mouseX, int mouseY, int which) {
        super.mouseMovedOrUp(mouseX, mouseY, which);
        if (which == 0) list.release();
    }

    @Override
    public void handleMouseInput() {
        super.handleMouseInput();
        int wheel = Mouse.getEventDWheel();
        if (wheel != 0) list.scroll(wheel);
    }

    private int tabPadding() {
        int total = 0;
        for (int i = 0; i < pages.size(); i++) total += this.fontRenderer.getStringWidth(pages.get(i).title) + 18;
        return total <= this.width - 8 ? 16 : 6;
    }

    private int tabsStartX(int pad) {
        int total = 0;
        for (int i = 0; i < pages.size(); i++) total += this.fontRenderer.getStringWidth(pages.get(i).title) + pad + 2;
        return (this.width - total + 2) / 2;
    }

    private int tabAt(int mouseX, int mouseY) {
        if (mouseY < TAB_Y || mouseY >= TAB_Y + TAB_H) return -1;
        int pad = tabPadding();
        int x = tabsStartX(pad);
        for (int i = 0; i < pages.size(); i++) {
            int w = this.fontRenderer.getStringWidth(pages.get(i).title) + pad;
            if (mouseX >= x && mouseX < x + w) return i;
            x += w + 2;
        }
        return -1;
    }

    private void drawTabs(int mouseX, int mouseY) {
        int pad = tabPadding();
        int x = tabsStartX(pad);
        int hover = tabAt(mouseX, mouseY);
        for (int i = 0; i < pages.size(); i++) {
            OptionPage p = pages.get(i);
            int w = this.fontRenderer.getStringWidth(p.title) + pad;
            boolean active = i == lastTab;
            drawRect(x, TAB_Y, x + w, TAB_Y + TAB_H, active ? 0xC0000000 : (hover == i ? 0x90303030 : 0x60000000));
            if (active) drawRect(x, TAB_Y + TAB_H - 2, x + w, TAB_Y + TAB_H, 0xFF55AAFF);
            int color = p.isDirty() ? 0xFFDD55 : (active ? 0xFFFFFF : 0xA0A0A0);
            this.drawCenteredString(this.fontRenderer, p.title, x + w / 2, TAB_Y + 4, color);
            x += w + 2;
        }
    }

    @Override
    public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        this.drawDefaultBackground();
        this.drawCenteredString(this.fontRenderer, Lang.t("Configurações de Vídeo", "Video Settings"), this.width / 2, 7, 0xFFFFFF);
        drawTabs(mouseX, mouseY);

        int dirty = 0;
        for (int i = 0; i < options.size(); i++) if (options.get(i).isDirty()) dirty++;
        btnUndo.enabled = dirty > 0;
        btnApply.enabled = dirty > 0;
        btnApply.displayString = dirty > 0 ? Lang.t("Aplicar (", "Apply (") + dirty + ")" : Lang.t("Aplicar", "Apply");

        list.draw(this.fontRenderer, mouseX, mouseY);
        if (status != null) this.drawCenteredString(this.fontRenderer, status, this.width / 2, this.height - 37, 0xFFFFFF);
        super.drawScreen(mouseX, mouseY, partialTicks);
        list.drawTooltip(this.fontRenderer, mouseX, mouseY, this.width, this.height);
    }
}
