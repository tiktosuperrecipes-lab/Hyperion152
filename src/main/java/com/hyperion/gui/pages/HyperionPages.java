package com.hyperion.gui.pages;

import com.hyperion.core.HyperionConfig;
import com.hyperion.gui.option.ActionOption;
import com.hyperion.gui.option.CycleOption;
import com.hyperion.gui.option.IntValue;
import com.hyperion.gui.option.Option;
import com.hyperion.gui.option.OptionPage;
import com.hyperion.gui.option.SliderOption;
import com.hyperion.render.gl.GlCapabilities;
import com.hyperion.render.gl.ShadowRenderer;
import com.hyperion.render.gl.TerrainRenderer;
import com.hyperion.render.lod.LodRenderer;

/** Abas das configuracoes proprias do Hyperion. */
public final class HyperionPages {

    public final Option glRenderer;
    public final Option shaders;

    public HyperionPages() {
        glRenderer = CycleOption.toggle("Renderizador OpenGL 3.3+",
                IntValue.config("enableGlRenderer", new Runnable() {
                    public void run() { TerrainRenderer.reset(); }
                }),
                "Pipeline de renderização do Hyperion (malhas em paralelo, regiões em VBO).",
                "É a base dos shaders e das otimizações de terreno.",
                "Desligado: usa o renderizador original do Minecraft.");
        shaders = CycleOption.toggle("Shaders (Photon)",
                IntValue.config("enableShaders", new Runnable() {
                    public void run() { if (!HyperionConfig.enableShaders) ShadowRenderer.reset(); }
                }),
                "Iluminação, sombras, céu, nuvens, água e pós-processamento do Photon.",
                "Requer o renderizador OpenGL 3.3+.", "Impacto no desempenho: alto.")
                .requires(glRenderer);
    }

    /** Verdadeiro quando o Photon estara ativo com os valores pendentes (controla o brilho vanilla). */
    public Option.Condition photonActive() {
        return new Option.Condition() {
            public boolean test() {
                return shaders.isActive() && shaders.pending() != 0 && GlCapabilities.isGl33Supported();
            }
        };
    }

    public OptionPage performance() {
        OptionPage p = new OptionPage("Desempenho");
        p.group("Renderização");
        p.add(glRenderer);
        p.add(new SliderOption("Processos de malha", IntValue.config("meshingThreads"), 0, 8, 1,
                new SliderOption.Format() {
                    public String format(int v) {
                        return v == 0 ? "Automático (" + HyperionConfig.autoMeshingThreads() + ")" : plural(v, "processo");
                    }
                }, "Processos em paralelo que montam as malhas dos chunks.",
                "Automático: núcleos do processador menos 3 (entre 2 e 6).")
                .restart().requires(glRenderer));
        p.add(CycleOption.toggle("Ocultar cavernas", IntValue.config("enableCaveCulling"),
                "Não desenha cavernas e áreas fechadas que a câmera não consegue ver.")
                .requires(glRenderer));
        p.add(CycleOption.toggle("Animações inteligentes", IntValue.config("enableSmartAnimations"),
                "Só atualiza texturas animadas (água, lava, fogo) visíveis na tela.")
                .requires(glRenderer));
        p.add(CycleOption.toggle("Ocultar partículas", IntValue.config("enableParticleCulling"),
                "Não desenha partículas fora da visão da câmera ou atrás de paredes.")
                .requires(glRenderer));

        p.group("Processador e entidades");
        Option cpu = CycleOption.toggle("Otimizações de processador", IntValue.config("enableCpuOpts"),
                "Ativa as otimizações de entidades e inteligência artificial abaixo.").restart();
        p.add(cpu);
        Option activation = CycleOption.toggle("Ativação de entidades", IntValue.config("enableEntityActivation"),
                "Entidades longe do jogador são atualizadas com menos frequência.")
                .restart().requires(cpu);
        p.add(activation);
        p.add(new SliderOption("Alcance de ativação", IntValue.config("entityActivationRange"), 12, 128, 4,
                SliderOption.suffix(" blocos"),
                "Dentro deste raio as entidades são sempre atualizadas normalmente.")
                .requires(activation));
        p.add(CycleOption.toggle("Inteligência artificial otimizada", IntValue.config("enableAiThrottling"),
                "Reduz a frequência de busca de caminhos e alvos dos mobs distantes.")
                .restart().requires(cpu));
        p.add(CycleOption.toggle("Listas rápidas de entidades", IntValue.config("enableFastEntityLists"),
                "Remoção de entidades mais rápida em mundos com muitos mobs e itens.")
                .restart().requires(cpu));

        p.group("Chunks");
        Option chunks = CycleOption.toggle("Otimizações de chunks", IntValue.config("enableChunkOpts"),
                "Ativa a leitura antecipada e o envio controlado de chunks.").restart();
        p.add(chunks);
        Option asyncIo = CycleOption.toggle("Leitura assíncrona", IntValue.config("enableAsyncChunkIO"),
                "Lê e grava chunks do disco em segundo plano, evitando travadas ao explorar.")
                .requires(chunks);
        p.add(asyncIo);
        p.add(new SliderOption("Processos de disco", IntValue.config("ioThreads"), 1, 8, 1,
                new SliderOption.Format() {
                    public String format(int v) { return plural(v, "processo"); }
                }, "Processos dedicados à leitura e gravação de chunks.")
                .restart().requires(asyncIo));
        p.add(new SliderOption("Tempo de envio por tick", IntValue.config("chunkSendBudgetMs"), 1, 20, 1,
                SliderOption.suffix(" ms"),
                "Tempo máximo por tick gasto enviando chunks ao jogador.",
                "Valores maiores carregam o mundo mais rápido, mas podem causar travadas.")
                .requires(chunks));
        return p;
    }

    public OptionPage lod() {
        OptionPage p = new OptionPage("Terreno distante");
        p.group("Terreno distante (LOD)");
        Option lod = CycleOption.toggle("Terreno distante",
                IntValue.config("enableLodRenderer", new Runnable() {
                    public void run() { if (!HyperionConfig.enableLodRenderer) LodRenderer.reset(); }
                }),
                "Desenha versões simplificadas do terreno além da distância de renderização.");
        p.add(lod);
        p.add(new SliderOption("Distância do terreno distante", IntValue.config("lodDistanceChunks"), 16, 192, 8,
                SliderOption.suffix(" chunks"),
                "Até onde o terreno distante é desenhado.", "Impacto no desempenho: médio.")
                .requires(lod));
        p.add(CycleOption.toggle("Ocultar terreno tapado", IntValue.config("enableLodOcclusion"),
                "Não desenha o terreno distante escondido atrás de paredes, morros e cavernas.",
                "Vidro, água e folhas com furos continuam mostrando o que há atrás.",
                "Desligue se o terreno distante piscar ao sair de trás de algo.")
                .requires(lod));
        p.add(CycleOption.toggle("Depurar oclusão", IntValue.config("enableLodOcclusionDebug"),
                "Mostra a caixa de cada grupo do terreno distante através das paredes.",
                "Verde: desenhado. Amarelo: tapado há pouco. Vermelho: oculto.")
                .requires(lod));
        final Option gen = new CycleOption("Geração distante", IntValue.config("lodGenMode", new Runnable() {
                    public void run() { LodRenderer.reset(); }
                }), new String[] { "§cDesligada", "Surface", "Features" },
                "Preenche o terreno distante que ainda não foi explorado, em segundo plano.",
                "Desligada: mostra só os chunks que já existem no mundo.",
                "Surface: só relevo, biomas e água; não grava chunks no mundo. O mais leve.",
                "Features: o mesmo, mais árvores até o alcance escolhido abaixo.",
                "Só funciona em mundos locais (um jogador).")
                .requires(lod);
        p.add(gen);
        p.add(new SliderOption("Alcance das árvores", IntValue.config("lodFeaturesRange", new Runnable() {
                    public void run() { LodRenderer.reset(); }
                }), 16, 96, 8, SliderOption.suffix(" chunks"),
                "Features: até onde as árvores são geradas; além disso, só o relevo.",
                "48 cobre a área em que o terreno distante ainda mostra árvores com nitidez.",
                "As posições são aproximadas até o chunk real carregar.")
                .requires(gen).visibleIf(new Option.Condition() {
                    public boolean test() { return gen.pending() == 2; }
                }));
        p.add(new ActionOption("Cache do terreno distante", "Apagar", new ActionOption.Action() {
            public String run() { return "§aApagado (" + LodRenderer.clearCache() + " arq.)"; }
        }, "Apaga os dados salvos do terreno distante; eles são gerados de novo ao explorar.",
                "Use se o terreno distante estiver desatualizado ou com falhas."));
        return p;
    }

    public OptionPage advanced() {
        OptionPage p = new OptionPage("Avançado");
        p.group("Depuração");
        p.add(CycleOption.toggle("Verificar erros do OpenGL", IntValue.config("debugGlErrors"),
                "Checa erros do OpenGL a cada quadro e os registra no log.",
                "Só para diagnóstico: reduz o desempenho."));
        p.add(CycleOption.toggle("Registro das modificações", IntValue.config("debugAsm"),
                "Registra no log cada classe do jogo modificada pelo Hyperion.")
                .restart());

        p.group("Sistema");
        p.add(new ActionOption("Placa de vídeo", null, null, "Placa de vídeo informada pelo driver.") {
            @Override
            protected String formatValue(int v) { return GlCapabilities.getGlRenderer(); }
        });
        p.add(new ActionOption("Versão do OpenGL", null, null,
                "Versão do OpenGL do driver. O Hyperion precisa da 3.3 ou superior.") {
            @Override
            protected String formatValue(int v) {
                return (GlCapabilities.isGl33Supported() ? "§a" : "§c") + GlCapabilities.getGlVersion();
            }
        });
        return p;
    }

    private static String plural(int v, String word) {
        return v + " " + word + (v == 1 ? "" : "s");
    }
}
