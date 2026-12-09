package com.hyperion.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import org.lwjgl.opengl.GL11;

public final class GuiOptionWidgets {

    private GuiOptionWidgets() {
    }

    public static final class ToggleButton extends GuiButton {
        private final String label;
        private boolean state;

        public ToggleButton(int id, int x, int y, int width, int height, String label, boolean initial) {
            super(id, x, y, width, height, "");
            this.label = label;
            this.state = initial;
            refreshText();
        }

        public boolean toggle() {
            this.state = !this.state;
            refreshText();
            return this.state;
        }

        public boolean getState() {
            return state;
        }

        private void refreshText() {
            this.displayString = label + ": " + (state ? "\u00a7aON" : "\u00a7cOFF");
        }
    }

    public static final class IntSliderButton extends GuiButton {
        private final String label;
        private final String suffix;
        private final int minVal;
        private final int maxVal;
        private final int step;
        private int value;
        private String zeroText;
        public boolean dragging = false;

        public IntSliderButton(int id, int x, int y, int width, int height,
                String label, String suffix, int minVal, int maxVal, int step, int initial) {
            super(id, x, y, width, height, "");
            this.label = label;
            this.suffix = suffix;
            this.minVal = minVal;
            this.maxVal = maxVal;
            this.step = step;
            this.value = clamp(initial);
            refreshText();
        }

        public int getValue() {
            return value;
        }

        /** Texto mostrado quando o valor e 0 (ex.: "Auto"). */
        public IntSliderButton withZeroText(String text) {
            this.zeroText = text;
            refreshText();
            return this;
        }

        @Override
        protected int getHoverState(boolean hovered) {
            return 0;
        }

        @Override
        protected void mouseDragged(Minecraft mc, int mouseX, int mouseY) {
            if (!this.drawButton) {
                return;
            }
            if (this.dragging) {
                updateFromMouse(mouseX);
            }
            GL11.glColor4f(1.0F, 1.0F, 1.0F, 1.0F);
            float norm = (float) (value - minVal) / (float) Math.max(1, maxVal - minVal);
            int knobX = this.xPosition + (int) (norm * (this.width - 8));
            this.drawTexturedModalRect(knobX, this.yPosition, 0, 66, 4, 20);
            this.drawTexturedModalRect(knobX + 4, this.yPosition, 196, 66, 4, 20);
        }

        @Override
        public boolean mousePressed(Minecraft mc, int mouseX, int mouseY) {
            if (super.mousePressed(mc, mouseX, mouseY)) {
                updateFromMouse(mouseX);
                this.dragging = true;
                return true;
            }
            return false;
        }

        @Override
        public void mouseReleased(int mouseX, int mouseY) {
            this.dragging = false;
        }

        private void updateFromMouse(int mouseX) {
            float norm = (float) (mouseX - (this.xPosition + 4)) / (float) Math.max(1, this.width - 8);
            if (norm < 0.0F) norm = 0.0F;
            if (norm > 1.0F) norm = 1.0F;
            int raw = minVal + Math.round(norm * (maxVal - minVal));
            int snapped = minVal + (Math.round((float) (raw - minVal) / (float) step) * step);
            this.value = clamp(snapped);
            refreshText();
        }

        private int clamp(int v) {
            if (v < minVal) return minVal;
            if (v > maxVal) return maxVal;
            return v;
        }

        private void refreshText() {
            this.displayString = label + ": \u00a7e" + (value == 0 && zeroText != null ? zeroText : value + suffix);
        }
    }
}