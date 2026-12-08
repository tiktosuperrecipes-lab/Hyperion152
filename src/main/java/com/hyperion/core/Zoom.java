package com.hyperion.core;

import java.util.EnumSet;
import cpw.mods.fml.client.registry.KeyBindingRegistry;
import cpw.mods.fml.common.TickType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.settings.KeyBinding;
import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;

/**
 * Zoom segurando a tecla (padrao Z, configuravel em Controles): aproximacao suave, scroll ajusta o nivel,
 * sensibilidade do mouse acompanha o zoom. Chamado pelos hooks de ZoomPatches (so no cliente).
 */
public final class Zoom {

    private static final float DEFAULT_LEVEL = 4.0F, MIN_LEVEL = 1.5F, MAX_LEVEL = 50.0F;
    private static final float SCROLL_STEP = 1.25F;
    /** Taxa da animacao (1/s): ~95% do caminho em ~150 ms. */
    private static final float SPEED = 20.0F;

    private static KeyBinding key;
    private static float level = DEFAULT_LEVEL, current = 1.0F;
    private static boolean held = false;
    private static long lastNs = 0L;

    private Zoom() {
    }

    public static void register() {
        key = new KeyBinding("Zoom", Keyboard.KEY_Z);
        KeyBindingRegistry.registerKeyBinding(new KeyBindingRegistry.KeyHandler(new KeyBinding[] { key }, new boolean[] { false }) {
            @Override
            public void keyDown(EnumSet<TickType> types, KeyBinding kb, boolean tickEnd, boolean isRepeat) {
            }

            @Override
            public void keyUp(EnumSet<TickType> types, KeyBinding kb, boolean tickEnd) {
            }

            @Override
            public EnumSet<TickType> ticks() {
                return EnumSet.of(TickType.CLIENT);
            }

            @Override
            public String getLabel() {
                return "Hyperion152Zoom";
            }
        });
    }

    private static boolean keyDown() {
        if (key == null) return false;
        int code = key.keyCode;
        if (code == 0) return false;
        return code < 0 ? Mouse.isButtonDown(code + 100) : Keyboard.isKeyDown(code);
    }

    /** Avanca a animacao (suavizacao exponencial em escala log: entrar e sair com o mesmo ritmo). */
    private static void update() {
        long now = System.nanoTime();
        float dt = lastNs == 0L ? 0.0F : Math.min(0.1F, (now - lastNs) / 1.0e9F);
        lastNs = now;
        Minecraft mc = Minecraft.getMinecraft();
        boolean down = mc != null && mc.currentScreen == null && mc.theWorld != null && keyDown();
        if (down && !held) level = DEFAULT_LEVEL;
        held = down;

        float target = held ? level : 1.0F;
        double lc = Math.log(current), lt = Math.log(target);
        lc += (lt - lc) * (1.0D - Math.exp(-SPEED * dt));
        current = (float) Math.exp(lc);
        if (Math.abs(current - target) < 0.001F * target) current = target;
    }

    /** Hook no retorno de EntityRenderer.getFOVModifier: so a camera (useFovSetting), nao a mao. */
    public static float hookFov(float fov, boolean useFovSetting) {
        if (!useFovSetting) return fov;
        update();
        if (current <= 1.0F) return fov;
        double half = Math.toRadians(Math.min(fov, 170.0F) * 0.5D);
        return (float) Math.toDegrees(2.0D * Math.atan(Math.tan(half) / current));
    }

    /** Hook na leitura de mouseSensitivity no EntityRenderer: giro angular dividido pelo zoom (o vanilla usa f^3). */
    public static float hookMouseSensitivity(float sens) {
        if (current <= 1.0F) return sens;
        float f = sens * 0.6F + 0.2F;
        f /= (float) Math.cbrt(current);
        return (f - 0.2F) / 0.6F;
    }

    /** Hook em InventoryPlayer.changeCurrentItem: com o zoom ativo o scroll ajusta o nivel. true = consumido. */
    public static boolean hookScroll(int delta) {
        if (!held || delta == 0) return false;
        level *= delta > 0 ? SCROLL_STEP : 1.0F / SCROLL_STEP;
        if (level < MIN_LEVEL) level = MIN_LEVEL;
        if (level > MAX_LEVEL) level = MAX_LEVEL;
        return true;
    }
}
