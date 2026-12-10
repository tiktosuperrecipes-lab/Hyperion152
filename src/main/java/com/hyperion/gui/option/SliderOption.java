package com.hyperion.gui.option;

/** Opcao numerica com barra deslizante (clique e arraste). */
public class SliderOption extends Option {

    public interface Format {
        String format(int v);
    }

    private final int min;
    private final int max;
    private final int step;
    private final Format format;

    public SliderOption(String label, IntValue value, int min, int max, int step, Format format, String... tooltip) {
        super(label, value, tooltip);
        this.min = min;
        this.max = max;
        this.step = step;
        this.format = format;
    }

    public static Format suffix(final String s) {
        return new Format() {
            public String format(int v) {
                return v + s;
            }
        };
    }

    @Override
    protected String formatValue(int v) {
        return format != null ? format.format(v) : String.valueOf(v);
    }

    @Override
    public boolean click(int button, float rel) {
        if (button != 0) return false;
        drag(rel);
        return true;
    }

    @Override
    public void drag(float rel) {
        if (rel < 0.0F) rel = 0.0F;
        if (rel > 1.0F) rel = 1.0F;
        int raw = Math.round(rel * (max - min));
        int v = min + Math.round((float) raw / (float) step) * step;
        pending = v > max ? max : v;
    }

    @Override
    public boolean isSlider() {
        return true;
    }

    @Override
    public float sliderPos() {
        float p = (float) (pending - min) / (float) Math.max(1, max - min);
        return p < 0.0F ? 0.0F : (p > 1.0F ? 1.0F : p);
    }
}
