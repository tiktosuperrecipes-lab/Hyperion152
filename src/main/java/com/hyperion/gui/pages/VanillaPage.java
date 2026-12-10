package com.hyperion.gui.pages;

import com.hyperion.gui.option.CycleOption;
import com.hyperion.gui.option.IntValue;
import com.hyperion.gui.option.Option;
import com.hyperion.gui.option.OptionPage;
import com.hyperion.gui.option.SliderOption;
import net.minecraft.client.Minecraft;
import net.minecraft.client.settings.EnumOptions;
import net.minecraft.client.settings.GameSettings;

/**
 * Aba "Geral": opcoes nativas do Minecraft compativeis com o Hyperion.
 * Anaglifo 3D e OpenGL avancado nao aparecem: ficam travados em
 * {@link com.hyperion.core.VanillaLock}.
 */
public final class VanillaPage {

    private static final String[] DISTANCES = {
            "2 chunks (Mínima)", "4 chunks (Curta)", "8 chunks (Normal)", "16 chunks (Longa)" };

    private VanillaPage() {
    }

    /** Quartos de EV em texto: 1 -> "0,25", 4 -> "1", 6 -> "1,5". */
    private static String ev(int quarters) {
        String frac = new String[] { "", ",25", ",5", ",75" }[quarters % 4];
        return (quarters / 4) + frac;
    }

    public static OptionPage build(Minecraft mc, Option.Condition photonActive) {
        final GameSettings s = mc.gameSettings;
        OptionPage p = new OptionPage("Geral");

        p.group("Tela");
        // Slider da menor para a maior distancia; no GameSettings 0 = Longa e 3 = Minima.
        p.add(new SliderOption("Distância de renderização", new IntValue() {
            public int get() { return 3 - s.renderDistance; }
            public void set(int v) { s.setOptionValue(EnumOptions.RENDER_DISTANCE, (3 - v) - s.renderDistance); }
        }, 0, 3, 1, new SliderOption.Format() {
            public String format(int v) { return DISTANCES[v]; }
        }, "Raio de chunks desenhados com detalhe total.",
                "Além desse raio o Hyperion desenha o terreno distante (LOD), bem mais leve.",
                "Impacto no desempenho: alto."));
        p.add(new CycleOption("Escala da interface", new IntValue() {
            public int get() { return s.guiScale; }
            public void set(int v) { s.setOptionValue(EnumOptions.GUI_SCALE, v - s.guiScale); }
        }, new String[] { "Automática", "Pequena", "Normal", "Grande" },
                "Tamanho dos menus, textos e da barra de itens."));
        p.add(CycleOption.toggle("Tela cheia", new IntValue() {
            public int get() { return s.fullScreen ? 1 : 0; }
            public void set(int v) { if ((v != 0) != s.fullScreen) s.setOptionValue(EnumOptions.USE_FULLSCREEN, 1); }
        }, "Usa a tela inteira em vez de uma janela."));
        p.add(CycleOption.toggle("Sincronização vertical", new IntValue() {
            public int get() { return s.enableVsync ? 1 : 0; }
            public void set(int v) { if ((v != 0) != s.enableVsync) s.setOptionValue(EnumOptions.ENABLE_VSYNC, 1); }
        }, "Sincroniza os quadros com a taxa de atualização do monitor (VSync).",
                "Elimina cortes na imagem, mas limita o FPS e pode aumentar a latência."));
        p.add(new CycleOption("Limite de FPS", new IntValue() {
            public int get() { return s.limitFramerate; }
            public void set(int v) { s.setOptionValue(EnumOptions.FRAMERATE_LIMIT, v - s.limitFramerate); }
        }, new String[] { "Máximo", "Equilibrado", "Economia de energia" },
                "Máximo: sem limite.", "Equilibrado: limita a cerca de 120 FPS.",
                "Economia de energia: limita a cerca de 35 FPS."));

        p.group("Qualidade");
        p.add(new CycleOption("Gráficos", new IntValue() {
            public int get() { return s.fancyGraphics ? 1 : 0; }
            public void set(int v) { if ((v != 0) != s.fancyGraphics) s.setOptionValue(EnumOptions.GRAPHICS, 1); }
        }, new String[] { "Rápido", "Detalhado" },
                "Detalhado: folhas transparentes e sombras de entidades no chão.",
                "Rápido: folhas opacas, um pouco mais leve.", "Recarrega os chunks ao aplicar."));
        p.add(new CycleOption("Iluminação suave", new IntValue() {
            public int get() { return s.ambientOcclusion; }
            public void set(int v) { s.setOptionValue(EnumOptions.AMBIENT_OCCLUSION, v - s.ambientOcclusion); }
        }, new String[] { "§cDesligada", "Mínima", "Máxima" },
                "Suaviza a luz entre blocos e escurece cantos (oclusão de ambiente).",
                "Recarrega os chunks ao aplicar."));
        p.add(CycleOption.toggle("Nuvens", new IntValue() {
            public int get() { return s.clouds ? 1 : 0; }
            public void set(int v) { if ((v != 0) != s.clouds) s.setOptionValue(EnumOptions.RENDER_CLOUDS, 1); }
        }, "Com shaders: nuvens volumétricas do Photon e suas sombras no terreno.",
                "Sem shaders: nuvens normais do Minecraft."));
        p.add(new CycleOption("Partículas", new IntValue() {
            public int get() { return s.particleSetting; }
            public void set(int v) { s.setOptionValue(EnumOptions.PARTICLES, v - s.particleSetting); }
        }, new String[] { "Todas", "Reduzidas", "Mínimas" },
                "Quantidade de partículas (fumaça, explosões, chuva no chão)."));
        p.add(new SliderOption("Brilho", new IntValue() {
            public int get() { return Math.round(s.gammaSetting * 100.0F); }
            public void set(int v) { s.setOptionFloatValue(EnumOptions.GAMMA, v / 100.0F); }
        }, 0, 100, 1, new SliderOption.Format() {
            public String format(int v) { return v == 0 ? "Escuro" : (v == 100 ? "Claro" : "+" + v + "%"); }
        }, "Clareia as áreas escuras.",
                "Com os shaders ativos esta opção vira a compensação de exposição do Photon.")
                .visibleIf(Option.not(photonActive)));
        // Mesmo lugar, com shaders ativos: compensacao da exposicao automatica do Photon (em 1/4 de EV).
        p.add(new SliderOption("Brilho", IntValue.config("exposureBias"), -8, 8, 1, new SliderOption.Format() {
            public String format(int v) { return v == 0 ? "Padrão" : (v > 0 ? "+" : "-") + ev(Math.abs(v)) + " EV"; }
        }, "Compensação da exposição automática dos shaders.",
                "A exposição continua se adaptando sozinha à luz; este ajuste clareia ou escurece o resultado.",
                "Recompila os shaders ao aplicar.")
                .visibleIf(photonActive));

        p.group("Outros");
        p.add(CycleOption.toggle("Balanço da câmera", new IntValue() {
            public int get() { return s.viewBobbing ? 1 : 0; }
            public void set(int v) { if ((v != 0) != s.viewBobbing) s.setOptionValue(EnumOptions.VIEW_BOBBING, 1); }
        }, "Balança a câmera enquanto o jogador anda."));
        p.add(CycleOption.toggle("Texturas do servidor", new IntValue() {
            public int get() { return s.serverTextures ? 1 : 0; }
            public void set(int v) { if ((v != 0) != s.serverTextures) s.setOptionValue(EnumOptions.USE_SERVER_TEXTURES, 1); }
        }, "Permite que servidores enviem o próprio pacote de texturas."));
        return p;
    }
}
