package com.hyperion.gui.option;

/** Opcao de valores discretos 0..n-1: clique esquerdo avanca, direito volta. */
public class CycleOption extends Option {

    private static final String[] ON_OFF = { "§cDesligado", "§aLigado" };

    private final String[] names;

    public CycleOption(String label, IntValue value, String[] names, String... tooltip) {
        super(label, value, tooltip);
        this.names = names;
    }

    public static CycleOption toggle(String label, IntValue value, String... tooltip) {
        return new CycleOption(label, value, ON_OFF, tooltip);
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
