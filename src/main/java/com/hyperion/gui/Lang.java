package com.hyperion.gui;

import net.minecraft.util.StringTranslate;

/** Texto do menu de video: portugues se o idioma do jogo for pt_BR/pt_PT, ingles em qualquer outro. */
public final class Lang {
    private Lang() {}

    public static boolean isPt() {
        String l = StringTranslate.getInstance().getCurrentLanguage();
        return l != null && l.toLowerCase().startsWith("pt");
    }

    public static String t(String pt, String en) {
        return isPt() ? pt : en;
    }
}
