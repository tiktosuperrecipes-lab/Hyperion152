package com.hyperion.gui.option;

/** Linha do menu de video: guarda um valor pendente ate "Aplicar", com descricao, dependencias e travas. */
public abstract class Option {

    public interface Condition {
        boolean test();
    }

    public final String label;
    private final String[] tooltip;
    protected final IntValue value;
    protected int pending;
    private boolean restart;
    private Condition enabledIf;
    private Condition lockedIf;
    private String lockedText;
    private Condition visibleIf;

    protected Option(String label, IntValue value, String[] tooltip) {
        this.label = label;
        this.value = value;
        this.tooltip = tooltip;
        revert();
    }

    /** Marca a opcao como "so tem efeito completo depois de reiniciar o jogo". */
    public Option restart() {
        this.restart = true;
        return this;
    }

    /** Fica desabilitada enquanto {@code parent} estiver desligada (valor pendente 0) ou desabilitada. */
    public Option requires(final Option parent) {
        final Condition prev = enabledIf;
        this.enabledIf = new Condition() {
            public boolean test() {
                return (prev == null || prev.test()) && parent.isActive() && parent.pending != 0;
            }
        };
        return this;
    }

    /** Enquanto {@code c} valer, a opcao nao e editavel e mostra {@code text} no lugar do valor. */
    public Option lockedIf(Condition c, String text) {
        this.lockedIf = c;
        this.lockedText = text;
        return this;
    }

    /** So aparece na lista enquanto {@code c} valer (ex.: brilho vanilla x exposicao do Photon). */
    public Option visibleIf(Condition c) {
        this.visibleIf = c;
        return this;
    }

    public boolean isVisible() {
        return visibleIf == null || visibleIf.test();
    }

    public static Condition not(final Condition c) {
        return new Condition() {
            public boolean test() {
                return !c.test();
            }
        };
    }

    public boolean isActive() {
        return enabledIf == null || enabledIf.test();
    }

    public boolean isLocked() {
        return lockedIf != null && lockedIf.test();
    }

    public boolean isEditable() {
        return isActive() && !isLocked();
    }

    public boolean needsRestart() {
        return restart;
    }

    public String[] tooltip() {
        return tooltip;
    }

    public int pending() {
        return pending;
    }

    public void setPending(int v) {
        if (value != null) pending = v;
    }

    public boolean isDirty() {
        return value != null && pending != value.get();
    }

    public void apply() {
        if (isDirty()) value.set(pending);
    }

    public void revert() {
        if (value != null) pending = value.get();
    }

    public String displayValue() {
        return isLocked() ? lockedText : formatValue(pending);
    }

    protected abstract String formatValue(int v);

    /** Clique na linha; {@code rel} = posicao 0..1 na area de controle. Retorna true para iniciar arrasto. */
    public abstract boolean click(int button, float rel);

    public void drag(float rel) {
    }

    public boolean isSlider() {
        return false;
    }

    public float sliderPos() {
        return 0.0F;
    }

    public boolean isClickable() {
        return true;
    }
}
