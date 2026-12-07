package com.hyperion.render.gl;

import java.util.Collections;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import com.hyperion.core.HyperionConfig;
import net.minecraft.util.Icon;

public final class AnimatedTexTracker {

    private static final Set<Icon> VISIBLE_ICONS =
            Collections.newSetFromMap(new ConcurrentHashMap<Icon, Boolean>());

    private static long worldStartMs = System.currentTimeMillis();

    private AnimatedTexTracker() {
    }

    public static void markVisible(Icon icon) {
        if (icon != null) {
            VISIBLE_ICONS.add(icon);
        }
    }

    public static boolean shouldAnimate(Object sprite) {
        if (!HyperionConfig.enableSmartAnimations) {
            return true;
        }
        // Janela inicial de 3 segundos apos carregar mundo para garantir atlas inicializado
        if (System.currentTimeMillis() - worldStartMs < 3000L) {
            return true;
        }
        if (sprite instanceof Icon) {
            return VISIBLE_ICONS.contains(sprite);
        }
        return true;
    }

    public static void reset() {
        VISIBLE_ICONS.clear();
        worldStartMs = System.currentTimeMillis();
    }
}