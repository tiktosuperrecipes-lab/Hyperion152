package com.hyperion.gui.option;

/** Linha que executa uma acao imediata (ex.: apagar cache) ou, sem acao, so exibe informacao. */
public class ActionOption extends Option {

    public interface Action {
        /** Retorna o novo texto do botao, ou null para manter. */
        String run();
    }

    private final Action action;
    private String text;

    public ActionOption(String label, String text, Action action, String... tooltip) {
        super(label, null, tooltip);
        this.text = text;
        this.action = action;
    }

    @Override
    protected String formatValue(int v) {
        return text;
    }

    @Override
    public boolean click(int button, float rel) {
        if (button == 0 && action != null) {
            String r = action.run();
            if (r != null) text = r;
        }
        return false;
    }

    @Override
    public boolean isClickable() {
        return action != null;
    }
}
