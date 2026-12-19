package com.hyperion.gui.pages;

import com.hyperion.gui.Lang;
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
        glRenderer = CycleOption.toggle(Lang.t("Renderizador OpenGL 3.3+", "OpenGL 3.3+ Renderer"),
                IntValue.config("enableGlRenderer", new Runnable() {
                    public void run() { TerrainRenderer.reset(); }
                }),
                Lang.t("Pipeline de renderização do Hyperion (malhas em paralelo, regiões em VBO).", "Hyperion's rendering pipeline (parallel meshing, VBO regions)."),
                Lang.t("É a base dos shaders e das otimizações de terreno.", "It is the foundation for shaders and terrain optimizations."),
                Lang.t("Desligado: usa o renderizador original do Minecraft.", "Off: uses Minecraft's original renderer."));
        shaders = CycleOption.toggle("Shaders (Photon)",
                IntValue.config("enableShaders", new Runnable() {
                    public void run() { if (!HyperionConfig.enableShaders) ShadowRenderer.reset(); }
                }),
                Lang.t("Iluminação, sombras, céu, nuvens, água e pós-processamento do Photon.", "Photon lighting, shadows, sky, clouds, water and post-processing."),
                Lang.t("Requer o renderizador OpenGL 3.3+.", "Requires the OpenGL 3.3+ renderer."), Lang.t("Impacto no desempenho: alto.", "Performance impact: high."))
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
        OptionPage p = new OptionPage(Lang.t("Desempenho", "Performance"));
        p.group(Lang.t("Renderização", "Rendering"));
        p.add(glRenderer);
        p.add(new SliderOption(Lang.t("Processos de malha", "Meshing threads"), IntValue.config("meshingThreads"), 0, 8, 1,
                new SliderOption.Format() {
                    public String format(int v) {
                        return v == 0 ? Lang.t("Automático (", "Automatic (") + HyperionConfig.autoMeshingThreads() + ")" : plural(v, Lang.t("processo", "thread"));
                    }
                }, Lang.t("Processos em paralelo que montam as malhas dos chunks.", "Parallel threads that build chunk meshes."),
                Lang.t("Automático: núcleos do processador menos 3 (entre 2 e 6).", "Automatic: CPU cores minus 3 (between 2 and 6)."))
                .restart().requires(glRenderer));
        p.add(CycleOption.toggle(Lang.t("Ocultar cavernas", "Cave culling"), IntValue.config("enableCaveCulling"),
                Lang.t("Não desenha cavernas e áreas fechadas que a câmera não consegue ver.", "Skips caves and enclosed areas the camera cannot see."))
                .requires(glRenderer));
        p.add(CycleOption.toggle(Lang.t("Animações inteligentes", "Smart animations"), IntValue.config("enableSmartAnimations"),
                Lang.t("Só atualiza texturas animadas (água, lava, fogo) visíveis na tela.", "Only updates animated textures (water, lava, fire) visible on screen."))
                .requires(glRenderer));
        p.add(CycleOption.toggle(Lang.t("Ocultar partículas", "Particle culling"), IntValue.config("enableParticleCulling"),
                Lang.t("Não desenha partículas fora da visão da câmera ou atrás de paredes.", "Skips particles outside the camera view or behind walls."))
                .requires(glRenderer));

        p.group(Lang.t("Processador e entidades", "CPU and entities"));
        Option cpu = CycleOption.toggle(Lang.t("Otimizações de processador", "CPU optimizations"), IntValue.config("enableCpuOpts"),
                Lang.t("Ativa as otimizações de entidades e inteligência artificial abaixo.", "Enables the entity and AI optimizations below.")).restart();
        p.add(cpu);
        Option activation = CycleOption.toggle(Lang.t("Ativação de entidades", "Entity activation"), IntValue.config("enableEntityActivation"),
                Lang.t("Entidades longe do jogador são atualizadas com menos frequência.", "Entities far from the player are updated less often."))
                .restart().requires(cpu);
        p.add(activation);
        p.add(new SliderOption(Lang.t("Alcance de ativação", "Activation range"), IntValue.config("entityActivationRange"), 12, 128, 4,
                SliderOption.suffix(Lang.t(" blocos", " blocks")),
                Lang.t("Dentro deste raio as entidades são sempre atualizadas normalmente.", "Within this radius entities are always updated normally."))
                .requires(activation));
        p.add(CycleOption.toggle(Lang.t("Inteligência artificial otimizada", "Optimized AI"), IntValue.config("enableAiThrottling"),
                Lang.t("Reduz a frequência de busca de caminhos e alvos dos mobs distantes.", "Reduces how often distant mobs search for paths and targets."))
                .restart().requires(cpu));
        p.add(CycleOption.toggle(Lang.t("Listas rápidas de entidades", "Fast entity lists"), IntValue.config("enableFastEntityLists"),
                Lang.t("Remoção de entidades mais rápida em mundos com muitos mobs e itens.", "Faster entity removal in worlds with many mobs and items."))
                .restart().requires(cpu));

        p.group("Chunks");
        Option chunks = CycleOption.toggle(Lang.t("Otimizações de chunks", "Chunk optimizations"), IntValue.config("enableChunkOpts"),
                Lang.t("Ativa a leitura antecipada e o envio controlado de chunks.", "Enables chunk prefetching and throttled chunk sending.")).restart();
        p.add(chunks);
        Option asyncIo = CycleOption.toggle(Lang.t("Leitura assíncrona", "Async chunk I/O"), IntValue.config("enableAsyncChunkIO"),
                Lang.t("Lê e grava chunks do disco em segundo plano, evitando travadas ao explorar.", "Reads and writes chunks to disk in the background, avoiding stutters while exploring."))
                .requires(chunks);
        p.add(asyncIo);
        p.add(new SliderOption(Lang.t("Processos de disco", "Disk threads"), IntValue.config("ioThreads"), 1, 8, 1,
                new SliderOption.Format() {
                    public String format(int v) { return plural(v, Lang.t("processo", "thread")); }
                }, Lang.t("Processos dedicados à leitura e gravação de chunks.", "Threads dedicated to reading and writing chunks."))
                .restart().requires(asyncIo));
        p.add(new SliderOption(Lang.t("Tempo de envio por tick", "Send time per tick"), IntValue.config("chunkSendBudgetMs"), 1, 20, 1,
                SliderOption.suffix(" ms"),
                Lang.t("Tempo máximo por tick gasto enviando chunks ao jogador.", "Maximum time per tick spent sending chunks to the player."),
                Lang.t("Valores maiores carregam o mundo mais rápido, mas podem causar travadas.", "Higher values load the world faster but may cause stutters."))
                .requires(chunks));
        return p;
    }

    public OptionPage lod() {
        OptionPage p = new OptionPage(Lang.t("Terreno distante", "Distant Terrain"));
        p.group(Lang.t("Terreno distante (LOD)", "Distant terrain (LOD)"));
        Option lod = CycleOption.toggle(Lang.t("Terreno distante", "Distant Terrain"),
                IntValue.config("enableLodRenderer", new Runnable() {
                    public void run() { if (!HyperionConfig.enableLodRenderer) LodRenderer.reset(); }
                }),
                Lang.t("Desenha versões simplificadas do terreno além da distância de renderização.", "Draws simplified terrain beyond the render distance."));
        p.add(lod);
        p.add(new SliderOption(Lang.t("Distância do terreno distante", "Distant terrain distance"), IntValue.config("lodDistanceChunks"), 16, 192, 8,
                SliderOption.suffix(" chunks"),
                Lang.t("Até onde o terreno distante é desenhado.", "How far distant terrain is drawn."), Lang.t("Impacto no desempenho: médio.", "Performance impact: medium."))
                .requires(lod));
        p.add(new CycleOption(Lang.t("Qualidade do detalhe", "Detail quality"), IntValue.config("lodQuality"),
                new String[] { Lang.t("Baixo", "Low"), Lang.t("Médio", "Medium"), Lang.t("Alto", "High"), "Ultra" },
                Lang.t("Até onde o terreno distante mantém o detalhe máximo antes de simplificar.", "How far distant terrain keeps full detail before simplifying."),
                Lang.t("Baixo: detalhe curto, o mais leve. Médio: equilibrado (padrão).", "Low: short detail, the lightest. Medium: balanced (default)."),
                Lang.t("Alto e Ultra: detalhe bem mais longe; usam mais memória de vídeo e podem reduzir o FPS.", "High and Ultra: detail much farther; use more video memory and may lower FPS."),
                Lang.t("Ultra também gera o terreno inexplorado com mais detalhe (mais CPU e cache).", "Ultra also generates unexplored terrain in more detail (more CPU and cache)."))
                .requires(lod));
        p.add(CycleOption.toggle(Lang.t("Ocultar terreno tapado", "Occlusion culling"), IntValue.config("enableLodOcclusion"),
                Lang.t("Não desenha o terreno distante escondido atrás de paredes, morros e cavernas.", "Skips distant terrain hidden behind walls, hills and caves."),
                Lang.t("Vidro, água e folhas com furos continuam mostrando o que há atrás.", "Glass, water and leaves with gaps still show what is behind them."),
                Lang.t("Desligue se o terreno distante piscar ao sair de trás de algo.", "Turn off if distant terrain flickers when coming out from behind something."))
                .requires(lod));
        p.add(CycleOption.toggle(Lang.t("Depurar oclusão", "Debug occlusion"), IntValue.config("enableLodOcclusionDebug"),
                Lang.t("Mostra a caixa de cada grupo do terreno distante através das paredes.", "Shows the box of each distant terrain group through walls."),
                Lang.t("Verde: desenhado. Amarelo: tapado há pouco. Vermelho: oculto.", "Green: drawn. Yellow: recently occluded. Red: hidden."))
                .requires(lod));
        final Option gen = new CycleOption(Lang.t("Geração distante", "Distant generation"), IntValue.config("lodGenMode", new Runnable() {
                    public void run() { LodRenderer.reset(); }
                }), new String[] { Lang.t("§cDesligada", "§cOFF"), "Surface", "Features" },
                Lang.t("Preenche o terreno distante que ainda não foi explorado, em segundo plano.", "Fills in unexplored distant terrain in the background."),
                Lang.t("Desligada: mostra só os chunks que já existem no mundo.", "Off: shows only chunks that already exist in the world."),
                Lang.t("Surface: só relevo, biomas e água; não grava chunks no mundo. O mais leve.", "Surface: terrain shape, biomes and water only; does not save chunks to the world. The lightest."),
                Lang.t("Features: o mesmo, mais árvores até o alcance escolhido abaixo.", "Features: the same, plus trees up to the range chosen below."),
                Lang.t("Só funciona em mundos locais (um jogador).", "Only works in local worlds (singleplayer)."))
                .requires(lod);
        p.add(gen);
        p.add(new SliderOption(Lang.t("Alcance das árvores", "Tree range"), IntValue.config("lodFeaturesRange", new Runnable() {
                    public void run() { LodRenderer.reset(); }
                }), 16, 96, 8, SliderOption.suffix(" chunks"),
                Lang.t("Features: até onde as árvores são geradas; além disso, só o relevo.", "Features: how far trees are generated; beyond that, terrain only."),
                Lang.t("48 cobre a área em que o terreno distante ainda mostra árvores com nitidez.", "48 covers the area where distant terrain still shows trees clearly."),
                Lang.t("As posições são aproximadas até o chunk real carregar.", "Positions are approximate until the real chunk loads."))
                .requires(gen).visibleIf(new Option.Condition() {
                    public boolean test() { return gen.pending() == 2; }
                }));
        p.add(new ActionOption(Lang.t("Cache do terreno distante", "Distant terrain cache"), Lang.t("Apagar", "Clear"), new ActionOption.Action() {
            public String run() { return Lang.t("§aApagado (", "§aCleared (") + LodRenderer.clearCache() + Lang.t(" arq.)", " files)"); }
        }, Lang.t("Apaga os dados salvos do terreno distante; eles são gerados de novo ao explorar.", "Deletes saved distant terrain data; it is regenerated while exploring."),
                Lang.t("Use se o terreno distante estiver desatualizado ou com falhas.", "Use if distant terrain is outdated or glitched.")));
        return p;
    }

    public OptionPage advanced() {
        OptionPage p = new OptionPage(Lang.t("Avançado", "Advanced"));
        p.group(Lang.t("Depuração", "Debugging"));
        p.add(CycleOption.toggle(Lang.t("Verificar erros do OpenGL", "Check OpenGL errors"), IntValue.config("debugGlErrors"),
                Lang.t("Checa erros do OpenGL a cada quadro e os registra no log.", "Checks for OpenGL errors every frame and writes them to the log."),
                Lang.t("Só para diagnóstico: reduz o desempenho.", "For diagnostics only: reduces performance.")));
        p.add(CycleOption.toggle(Lang.t("Registro das modificações", "Log patches"), IntValue.config("debugAsm"),
                Lang.t("Registra no log cada classe do jogo modificada pelo Hyperion.", "Logs every game class patched by Hyperion."))
                .restart());

        p.group(Lang.t("Sistema", "System"));
        p.add(new ActionOption(Lang.t("Placa de vídeo", "Graphics card"), null, null, Lang.t("Placa de vídeo informada pelo driver.", "Graphics card reported by the driver.")) {
            @Override
            protected String formatValue(int v) { return GlCapabilities.getGlRenderer(); }
        });
        p.add(new ActionOption(Lang.t("Versão do OpenGL", "OpenGL version"), null, null,
                Lang.t("Versão do OpenGL do driver. O Hyperion precisa da 3.3 ou superior.", "Driver OpenGL version. Hyperion requires 3.3 or higher.")) {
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
