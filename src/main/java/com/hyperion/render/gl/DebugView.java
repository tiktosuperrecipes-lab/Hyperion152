package com.hyperion.render.gl;

import net.minecraft.client.Minecraft;
import org.lwjgl.input.Keyboard;

/** Diagnostico: F7 alterna qual efeito do pipeline fica desligado (para isolar artefatos no jogo). */
public final class DebugView {

    private static final String[] NAMES = {
        "normal", "sem AO", "sem sombras do sol", "sem sombra das nuvens", "sem TAA", "sem nevoa/nuvens no terreno",
        "luz do sol crua do terreno (branco = sol)", "sem agua/vidro (pos-processo)",
        "diagnostico da agua (R=fresnel G=espessura B=luz do ceu, magenta=NaN)"
    };
    private static int mode = 0;
    private static boolean wasDown = false;

    private DebugView() {
    }

    public static int mode() { return mode; }

    static void poll(Minecraft mc) {
        boolean down = Keyboard.isKeyDown(Keyboard.KEY_F7);
        if (down && !wasDown && mc.currentScreen == null) {
            mode = (mode + 1) % NAMES.length;
            if (mc.ingameGUI != null) {
                mc.ingameGUI.getChatGUI().printChatMessage("§e[Hyperion] debug " + mode + ": " + NAMES[mode]);
            }
        }
        wasDown = down;
    }
}
