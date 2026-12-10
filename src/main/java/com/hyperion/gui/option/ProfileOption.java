package com.hyperion.gui.option;

import com.hyperion.gui.Lang;

/**
 * Perfil de qualidade: ao clicar, preenche os valores pendentes das opcoes-membro com o proximo preset.
 * Nao guarda nada proprio: o perfil exibido e derivado dos valores pendentes ("Personalizado" se nenhum bate).
 */
public class ProfileOption extends Option {

    private final String[] names;
    private final Option[] members;
    private final int[][] presets;

    /** {@code presets[p][m]} = valor do membro m no preset p. */
    public ProfileOption(String label, String[] names, Option[] members, int[][] presets, String... tooltip) {
        super(label, null, tooltip);
        this.names = names;
        this.members = members;
        this.presets = presets;
    }

    private int current() {
        for (int p = 0; p < presets.length; p++) {
            boolean match = true;
            for (int m = 0; m < members.length && match; m++) match = members[m].pending() == presets[p][m];
            if (match) return p;
        }
        return -1;
    }

    @Override
    protected String formatValue(int v) {
        int c = current();
        return c < 0 ? Lang.t("§ePersonalizado", "§eCustom") : names[c];
    }

    @Override
    public boolean click(int button, float rel) {
        int n = presets.length;
        int c = current();
        int next = c < 0 ? (button == 1 ? n - 1 : 0) : ((c + (button == 1 ? -1 : 1)) % n + n) % n;
        for (int m = 0; m < members.length; m++) members[m].setPending(presets[next][m]);
        return false;
    }
}
