package com.hyperion.gui.option;

import com.hyperion.gui.Lang;

/** Opcao de valores discretos 0..n-1: clique esquerdo avanca, direito volta. */
public class CycleOption extends Option {

    private static String[] onOff() { return new String[] { Lang.t("§cDesligado", "§cOFF"), Lang.t("§aLigado", "§aON") }; }

    private final String[] names;

    public CycleOption(String label, IntValue value, String[] names, String... tooltip) {
        super(label, value, tooltip);
        this.names = names;
    }

    public static CycleOption toggle(String label, IntValue value, String... tooltip) {
        return new CycleOption(label, value, onOff(), tooltip);
    }

    @Override
    protected String formatValue(int v) {
        return v >= 0 && v < names.length ? names[v] : String.valueOf(v);
    }

    @Override
    public boolean click(int button, float rel) {
        int n = names.length;
        pending = ((pending + (button == 1 ? -1 : 1)) % n + n) % n;
        return false;
    }
}
