package com.hyperion.core;

import net.minecraft.client.Minecraft;
import net.minecraft.client.settings.GameSettings;

/**
 * Mantem desligadas as opcoes vanilla incompativeis com o pipeline do Hyperion, mesmo se
 * forem ativadas pelo options.txt ou por outro mod:
 * - Anaglifo 3D: renderiza o mundo duas vezes por quadro com mascara de cor (quebra TAA, bloom e o historico temporal);
 * - OpenGL avancado: occlusion queries vanilla, inuteis com o renderizador do Hyperion e instaveis no modo vanilla.
 */
public final class VanillaLock {

    private VanillaLock() {
    }

    /** Chamado a cada quadro do cliente; barato quando nada precisa mudar. */
    public static void enforce() {
        Minecraft mc = Minecraft.getMinecraft();
        GameSettings s = mc != null ? mc.gameSettings : null;
        if (s == null || (!s.anaglyph && !s.advancedOpengl)) return;
        if (s.anaglyph) {
            s.anaglyph = false;
            if (mc.renderEngine != null) mc.renderEngine.refreshTextures();
        }
        if (s.advancedOpengl) {
            s.advancedOpengl = false;
            if (mc.renderGlobal != null) mc.renderGlobal.loadRenderers();
        }
        s.saveOptions();
    }
}
