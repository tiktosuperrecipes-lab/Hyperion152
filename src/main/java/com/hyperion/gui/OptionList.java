package com.hyperion.gui;

import java.util.ArrayList;
import java.util.List;
import com.hyperion.gui.option.Option;
import com.hyperion.gui.option.OptionPage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.ScaledResolution;
import org.lwjgl.input.Mouse;
import org.lwjgl.opengl.GL11;

/** Lista rolavel de opcoes de uma aba: linhas, sliders, recorte e descricao ao passar o mouse. */
final class OptionList extends Gui {

    private static final int ROW_H = 18;
    private static final int ROW_GAP = 2;
    private static final int HEADER_H = 16;
    private static final int CONTROL_W = 124;
    private static final int TOOLTIP_W = 180;
    private static final int ACCENT = 0xFF55AAFF;

    private final Minecraft mc;
    private OptionPage page;
    private int left, top, right, bottom;
    private int scroll;
    private Option dragging;
    private Option hovered;

    OptionList(Minecraft mc) {
        this.mc = mc;
    }

    void setBounds(int left, int top, int right, int bottom) {
        this.left = left;
        this.top = top;
        this.right = right;
        this.bottom = bottom;
        clampScroll();
    }

    void setPage(OptionPage page) {
        this.page = page;
        this.scroll = 0;
        this.dragging = null;
    }

    void scroll(int wheel) {
        scroll += wheel > 0 ? -(ROW_H + ROW_GAP) : (ROW_H + ROW_GAP);
        clampScroll();
    }

    void release() {
        dragging = null;
    }

    private int contentHeight() {
        int h = 0;
        List<Object> entries = page.entries();
        for (int i = 0; i < entries.size(); i++) {
            Object e = entries.get(i);
            if (e instanceof Option) {
                if (((Option) e).isVisible()) h += ROW_H + ROW_GAP;
            } else {
                h += HEADER_H;
            }
        }
        return h;
    }

    private void clampScroll() {
        if (page == null) return;
        int max = Math.max(0, contentHeight() - (bottom - top));
        scroll = scroll < 0 ? 0 : (scroll > max ? max : scroll);
    }

    private int controlX() {
        return right - CONTROL_W - 4;
    }

    private float relX(int mouseX) {
        return (float) (mouseX - controlX()) / (float) CONTROL_W;
    }

    private Option optionAt(int mouseY) {
        if (mouseY < top || mouseY >= bottom) return null;
        int y = top - scroll;
        List<Object> entries = page.entries();
        for (int i = 0; i < entries.size(); i++) {
            Object e = entries.get(i);
            if (e instanceof Option) {
                if (!((Option) e).isVisible()) continue;
                if (mouseY >= y && mouseY < y + ROW_H) return (Option) e;
                y += ROW_H + ROW_GAP;
            } else {
                y += HEADER_H;
            }
        }
        return null;
    }

    /** Retorna true se o clique caiu na lista. */
    boolean mouseClicked(int mouseX, int mouseY, int button) {
        if (mouseX < left || mouseX >= right || mouseY < top || mouseY >= bottom) return false;
        Option o = optionAt(mouseY);
        if (o == null || !o.isEditable() || !o.isClickable()) return true;
        if (o.isSlider() && mouseX < controlX()) return true;
        if (o.click(button, relX(mouseX))) dragging = o;
        mc.sndManager.playSoundFX("random.click", 1.0F, 1.0F);
        return true;
    }

    void draw(FontRenderer fr, int mouseX, int mouseY) {
        if (dragging != null) {
            if (Mouse.isButtonDown(0) && dragging.isEditable()) dragging.drag(relX(mouseX));
            else dragging = null;
        }
        boolean inList = mouseX >= left && mouseX < right;
        hovered = inList ? optionAt(mouseY) : null;

        ScaledResolution sr = new ScaledResolution(mc.gameSettings, mc.displayWidth, mc.displayHeight);
        int f = sr.getScaleFactor();
        GL11.glEnable(GL11.GL_SCISSOR_TEST);
        GL11.glScissor(left * f, mc.displayHeight - bottom * f, (right - left + 8) * f, (bottom - top) * f);

        int y = top - scroll;
        List<Object> entries = page.entries();
        for (int i = 0; i < entries.size(); i++) {
            Object e = entries.get(i);
            if (e instanceof Option) {
                if (!((Option) e).isVisible()) continue;
                if (y + ROW_H > top && y < bottom) drawRow(fr, (Option) e, y);
                y += ROW_H + ROW_GAP;
            } else {
                if (y + HEADER_H > top && y < bottom) {
                    fr.drawStringWithShadow("§l" + e, left + 2, y + 5, 0x7FC4FF);
                    drawRect(left, y + HEADER_H - 3, right, y + HEADER_H - 2, 0x3055AAFF);
                }
                y += HEADER_H;
            }
        }
        drawScrollbar();
        GL11.glDisable(GL11.GL_SCISSOR_TEST);
    }

    private void drawRow(FontRenderer fr, Option o, int y) {
        boolean active = o.isActive();
        boolean editable = o.isEditable() && o.isClickable();
        boolean hover = o == hovered || o == dragging;
        drawRect(left, y, right, y + ROW_H, hover && editable ? 0xA0283848 : 0x90000000);
        if (o.isDirty()) drawRect(left, y, left + 2, y + ROW_H, 0xFFFFCC33);

        int labelColor = !active ? 0x606060 : (o.isDirty() ? 0xFFDD55 : 0xFFFFFF);
        String label = fr.trimStringToWidth(o.label, controlX() - left - 10);
        fr.drawStringWithShadow(label, left + 6, y + 5, labelColor);

        int cx = controlX();
        String val = o.displayValue();
        if (!active) val = strip(val);
        int valColor = active ? 0xFFFFFF : 0x606060;
        val = fr.trimStringToWidth(val, CONTROL_W - 4);
        int tx = cx + (CONTROL_W - fr.getStringWidth(val)) / 2;

        if (o.isSlider() && o.isEditable()) {
            int ty = y + ROW_H - 4;
            int knob = cx + (int) (o.sliderPos() * (CONTROL_W - 2));
            drawRect(cx, ty, cx + CONTROL_W, ty + 2, 0xFF3A3A3A);
            drawRect(cx, ty, knob, ty + 2, ACCENT);
            drawRect(knob - 1, ty - 2, knob + 2, ty + 4, 0xFFFFFFFF);
            fr.drawStringWithShadow(val, tx, y + 3, valColor);
        } else {
            if (editable) drawRect(cx, y + 2, cx + CONTROL_W, y + ROW_H - 2, hover ? 0x40FFFFFF : 0x20FFFFFF);
            fr.drawStringWithShadow(val, tx, y + 5, valColor);
        }
    }

    private void drawScrollbar() {
        int content = contentHeight();
        int view = bottom - top;
        if (content <= view) return;
        int x = right + 3;
        int barH = Math.max(16, view * view / content);
        int barY = top + (view - barH) * scroll / (content - view);
        drawRect(x, top, x + 3, bottom, 0x40000000);
        drawRect(x, barY, x + 3, barY + barH, 0xC0A0A0A0);
    }

    void drawTooltip(FontRenderer fr, int mouseX, int mouseY, int screenW, int screenH) {
        if (hovered == null || dragging != null) return;
        List<String> lines = new ArrayList<String>();
        lines.add("§e" + hovered.label);
        String[] tips = hovered.tooltip();
        for (int i = 0; i < tips.length; i++) addWrapped(fr, lines, "§7" + tips[i]);
        if (hovered.needsRestart()) addWrapped(fr, lines, Lang.t("§6Requer reiniciar o jogo para ter efeito completo.", "§6Requires restarting the game to take full effect."));
        if (!hovered.isActive()) addWrapped(fr, lines, Lang.t("§cIndisponível: depende de uma opção que está desligada.", "§cUnavailable: depends on an option that is turned off."));

        int w = 0;
        for (int i = 0; i < lines.size(); i++) w = Math.max(w, fr.getStringWidth(lines.get(i)));
        w += 8;
        int h = lines.size() * 10 + 6;
        int x = right + 10;
        int y = mouseY - 4;
        if (x + w > screenW - 4) {
            x = Math.min(mouseX + 12, screenW - w - 4);
            y = mouseY + 12;
        }
        if (y + h > screenH - 4) y = screenH - h - 4;
        if (y < 4) y = 4;

        GL11.glDisable(GL11.GL_DEPTH_TEST);
        drawRect(x - 1, y - 1, x + w + 1, y + h + 1, 0xFF3A6EA5);
        drawRect(x, y, x + w, y + h, 0xF0101018);
        for (int i = 0; i < lines.size(); i++) fr.drawStringWithShadow(lines.get(i), x + 4, y + 4 + i * 10, 0xFFFFFF);
        GL11.glEnable(GL11.GL_DEPTH_TEST);
    }

    @SuppressWarnings("unchecked")
    private static void addWrapped(FontRenderer fr, List<String> out, String text) {
        List<String> wrapped = fr.listFormattedStringToWidth(text, TOOLTIP_W);
        String color = text.startsWith("§") ? text.substring(0, 2) : "";
        for (int i = 0; i < wrapped.size(); i++) {
            String s = wrapped.get(i);
            out.add(i == 0 || s.startsWith("§") ? s : color + s);
        }
    }

    private static String strip(String s) {
        return s.replaceAll("§.", "");
    }
}
