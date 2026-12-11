package com.hyperion.gui.pages;

import com.hyperion.gui.Lang;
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

    private static String[] distances() { return new String[] {
            Lang.t("2 chunks (Mínima)", "2 chunks (Tiny)"), Lang.t("4 chunks (Curta)", "4 chunks (Short)"), "8 chunks (Normal)", Lang.t("16 chunks (Longa)", "16 chunks (Far)") }; }

    private VanillaPage() {
    }

    /** Quartos de EV em texto: 1 -> "0,25", 4 -> "1", 6 -> "1,5". */
    private static String ev(int quarters) {
        String frac = new String[] { "", ",25", ",5", ",75" }[quarters % 4];
        return (quarters / 4) + (Lang.isPt() ? frac : frac.replace(',', '.'));
    }

    public static OptionPage build(Minecraft mc, Option.Condition photonActive) {
        final GameSettings s = mc.gameSettings;
        OptionPage p = new OptionPage(Lang.t("Geral", "General"));

        p.group(Lang.t("Tela", "Display"));
        // Slider da menor para a maior distancia; no GameSettings 0 = Longa e 3 = Minima.
        p.add(new SliderOption(Lang.t("Distância de renderização", "Render distance"), new IntValue() {
            public int get() { return 3 - s.renderDistance; }
            public void set(int v) { s.setOptionValue(EnumOptions.RENDER_DISTANCE, (3 - v) - s.renderDistance); }
        }, 0, 2, 1, new SliderOption.Format() {
            public String format(int v) { return distances()[v]; }
        }, Lang.t("Raio de chunks desenhados com detalhe total.", "Radius of chunks drawn in full detail."),
                Lang.t("Além desse raio o Hyperion desenha o terreno distante (LOD), bem mais leve.", "Beyond this radius Hyperion draws distant terrain (LOD), much lighter."),
                Lang.t("Impacto no desempenho: alto.", "Performance impact: high.")));
        p.add(new CycleOption(Lang.t("Escala da interface", "GUI scale"), new IntValue() {
            public int get() { return s.guiScale; }
            public void set(int v) { s.setOptionValue(EnumOptions.GUI_SCALE, v - s.guiScale); }
        }, new String[] { Lang.t("Automática", "Auto"), Lang.t("Pequena", "Small"), "Normal", Lang.t("Grande", "Large") },
                Lang.t("Tamanho dos menus, textos e da barra de itens.", "Size of menus, text and the hotbar.")));
        p.add(CycleOption.toggle(Lang.t("Tela cheia", "Fullscreen"), new IntValue() {
            public int get() { return s.fullScreen ? 1 : 0; }
            public void set(int v) { if ((v != 0) != s.fullScreen) s.setOptionValue(EnumOptions.USE_FULLSCREEN, 1); }
        }, Lang.t("Usa a tela inteira em vez de uma janela.", "Uses the whole screen instead of a window.")));
        p.add(CycleOption.toggle(Lang.t("Sincronização vertical", "VSync"), new IntValue() {
            public int get() { return s.enableVsync ? 1 : 0; }
            public void set(int v) { if ((v != 0) != s.enableVsync) s.setOptionValue(EnumOptions.ENABLE_VSYNC, 1); }
        }, Lang.t("Sincroniza os quadros com a taxa de atualização do monitor (VSync).", "Syncs frames to the monitor refresh rate (VSync)."),
                Lang.t("Elimina cortes na imagem, mas limita o FPS e pode aumentar a latência.", "Removes screen tearing, but caps FPS and may increase latency.")));
        p.add(new CycleOption(Lang.t("Limite de FPS", "FPS limit"), new IntValue() {
            public int get() { return s.limitFramerate; }
            public void set(int v) { s.setOptionValue(EnumOptions.FRAMERATE_LIMIT, v - s.limitFramerate); }
        }, new String[] { Lang.t("Máximo", "Max FPS"), Lang.t("Equilibrado", "Balanced"), Lang.t("Economia de energia", "Power saver") },
                Lang.t("Máximo: sem limite.", "Max FPS: no limit."), Lang.t("Equilibrado: limita a cerca de 120 FPS.", "Balanced: caps at about 120 FPS."),
                Lang.t("Economia de energia: limita a cerca de 35 FPS.", "Power saver: caps at about 35 FPS.")));

        p.group(Lang.t("Qualidade", "Quality"));
        p.add(new CycleOption(Lang.t("Gráficos", "Graphics"), new IntValue() {
            public int get() { return s.fancyGraphics ? 1 : 0; }
            public void set(int v) { if ((v != 0) != s.fancyGraphics) s.setOptionValue(EnumOptions.GRAPHICS, 1); }
        }, new String[] { Lang.t("Rápido", "Fast"), Lang.t("Detalhado", "Fancy") },
                Lang.t("Detalhado: folhas transparentes e sombras de entidades no chão.", "Fancy: transparent leaves and entity shadows on the ground."),
                Lang.t("Rápido: folhas opacas, um pouco mais leve.", "Fast: opaque leaves, slightly lighter."), Lang.t("Recarrega os chunks ao aplicar.", "Reloads chunks when applied.")));
        p.add(new CycleOption(Lang.t("Iluminação suave", "Smooth lighting"), new IntValue() {
            public int get() { return s.ambientOcclusion; }
            public void set(int v) { s.setOptionValue(EnumOptions.AMBIENT_OCCLUSION, v - s.ambientOcclusion); }
        }, new String[] { Lang.t("§cDesligada", "§cOFF"), Lang.t("Mínima", "Minimum"), Lang.t("Máxima", "Maximum") },
                Lang.t("Suaviza a luz entre blocos e escurece cantos (oclusão de ambiente).", "Smooths light between blocks and darkens corners (ambient occlusion)."),
                Lang.t("Recarrega os chunks ao aplicar.", "Reloads chunks when applied.")));
        p.add(CycleOption.toggle(Lang.t("Nuvens", "Clouds"), new IntValue() {
            public int get() { return s.clouds ? 1 : 0; }
            public void set(int v) { if ((v != 0) != s.clouds) s.setOptionValue(EnumOptions.RENDER_CLOUDS, 1); }
        }, Lang.t("Com shaders: nuvens volumétricas do Photon e suas sombras no terreno.", "With shaders: Photon volumetric clouds and their shadows on the terrain."),
                Lang.t("Sem shaders: nuvens normais do Minecraft.", "Without shaders: regular Minecraft clouds.")));
        p.add(new CycleOption(Lang.t("Partículas", "Particles"), new IntValue() {
            public int get() { return s.particleSetting; }
            public void set(int v) { s.setOptionValue(EnumOptions.PARTICLES, v - s.particleSetting); }
        }, new String[] { Lang.t("Todas", "All"), Lang.t("Reduzidas", "Decreased"), Lang.t("Mínimas", "Minimal") },
                Lang.t("Quantidade de partículas (fumaça, explosões, chuva no chão).", "Amount of particles (smoke, explosions, rain splashes).")));
        p.add(new SliderOption(Lang.t("Brilho", "Brightness"), new IntValue() {
            public int get() { return Math.round(s.gammaSetting * 100.0F); }
            public void set(int v) { s.setOptionFloatValue(EnumOptions.GAMMA, v / 100.0F); }
        }, 0, 100, 1, new SliderOption.Format() {
            public String format(int v) { return v == 0 ? Lang.t("Escuro", "Moody") : (v == 100 ? Lang.t("Claro", "Bright") : "+" + v + "%"); }
        }, Lang.t("Clareia as áreas escuras.", "Brightens dark areas."),
                Lang.t("Com os shaders ativos esta opção vira a compensação de exposição do Photon.", "With shaders on this option becomes Photon's exposure compensation."))
                .visibleIf(Option.not(photonActive)));
        // Mesmo lugar, com shaders ativos: compensacao da exposicao automatica do Photon (em 1/4 de EV).
        p.add(new SliderOption(Lang.t("Brilho", "Brightness"), IntValue.config("exposureBias"), -8, 8, 1, new SliderOption.Format() {
            public String format(int v) { return v == 0 ? Lang.t("Padrão", "Default") : (v > 0 ? "+" : "-") + ev(Math.abs(v)) + " EV"; }
        }, Lang.t("Compensação da exposição automática dos shaders.", "Compensation for the shaders' auto exposure."),
                Lang.t("A exposição continua se adaptando sozinha à luz; este ajuste clareia ou escurece o resultado.", "Exposure still adapts to the light on its own; this setting brightens or darkens the result."),
                Lang.t("Recompila os shaders ao aplicar.", "Recompiles shaders when applied."))
                .visibleIf(photonActive));

        p.group(Lang.t("Outros", "Other"));
        p.add(CycleOption.toggle(Lang.t("Balanço da câmera", "View bobbing"), new IntValue() {
            public int get() { return s.viewBobbing ? 1 : 0; }
            public void set(int v) { if ((v != 0) != s.viewBobbing) s.setOptionValue(EnumOptions.VIEW_BOBBING, 1); }
        }, Lang.t("Balança a câmera enquanto o jogador anda.", "Bobs the camera while the player walks.")));
        p.add(CycleOption.toggle(Lang.t("Texturas do servidor", "Server textures"), new IntValue() {
            public int get() { return s.serverTextures ? 1 : 0; }
            public void set(int v) { if ((v != 0) != s.serverTextures) s.setOptionValue(EnumOptions.USE_SERVER_TEXTURES, 1); }
        }, Lang.t("Permite que servidores enviem o próprio pacote de texturas.", "Allows servers to send their own texture pack.")));
        return p;
    }
}
