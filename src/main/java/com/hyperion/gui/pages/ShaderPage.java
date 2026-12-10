package com.hyperion.gui.pages;

import com.hyperion.gui.option.ActionOption;
import com.hyperion.gui.option.CycleOption;
import com.hyperion.gui.option.IntValue;
import com.hyperion.gui.option.Option;
import com.hyperion.gui.option.OptionPage;
import com.hyperion.gui.option.ProfileOption;
import com.hyperion.gui.option.SliderOption;

/**
 * Aba "Shaders": opcoes do Photon. As que viram #define (ShaderDefines) recompilam os shaders
 * so ao Aplicar/Concluir; nunca durante o arraste das barras.
 */
public final class ShaderPage {

    private static final String[] QUALITY = { "Baixa", "Média", "Alta", "Ultra" };
    private static final String RELOAD = "Recompila os shaders ao aplicar.";

    private ShaderPage() {
    }

    public static OptionPage build(Option shaders) {
        OptionPage p = new OptionPage("Shaders");

        // Sombras
        Option shadowDist = new SliderOption("Distância das sombras", IntValue.config("shadowDistance"), 24, 128, 8,
                SliderOption.suffix(" blocos"),
                "Até onde as sombras do sol e da lua são desenhadas.", "Impacto no desempenho: alto.")
                .requires(shaders);
        Option shadowRes = new SliderOption("Resolução das sombras", IntValue.config("shadowResolution"), 512, 2048, 512,
                SliderOption.suffix(" px"),
                "Nitidez das sombras. Valores maiores usam mais memória de vídeo.")
                .requires(shaders);
        Option shadowSamples = new SliderOption("Qualidade do filtro", IntValue.config("shadowSamples"), 6, 24, 2,
                samples(), "Amostras usadas para suavizar as bordas das sombras.",
                "Mais amostras: bordas mais limpas, com custo maior.", RELOAD)
                .requires(shaders);

        // Iluminacao
        Option vl = CycleOption.toggle("Luz volumétrica", IntValue.config("enableVolumetricLight"),
                "Raios de luz visíveis no ar (sol entre árvores, neblina iluminada).",
                "Impacto no desempenho: médio.")
                .requires(shaders);
        Option vlSteps = new SliderOption("Qualidade da luz volumétrica", IntValue.config("vlSteps"), 6, 24, 2,
                samples(), "Amostras ao longo de cada raio de luz. Menos amostras: mais ruído.", RELOAD)
                .requires(vl);
        Option gtao = CycleOption.toggle("Oclusão de ambiente", IntValue.config("enableGtao"),
                "Escurece cantos, frestas e a base de objetos (GTAO), dando profundidade à cena.",
                "Impacto no desempenho: médio.", RELOAD)
                .requires(shaders);
        Option gtaoSlices = new SliderOption("Qualidade da oclusão", IntValue.config("gtaoSlices"), 1, 4, 1,
                new SliderOption.Format() {
                    public String format(int v) { return QUALITY[v - 1]; }
                }, "Direções analisadas por pixel na oclusão de ambiente.", RELOAD)
                .requires(gtao);

        // Ceu e agua
        Option clouds = new CycleOption("Qualidade das nuvens", IntValue.config("cloudQuality"), QUALITY,
                "Passos de cálculo das nuvens volumétricas. Mais passos: nuvens mais definidas.",
                "Para ligar ou desligar as nuvens use Geral > Nuvens.", RELOAD)
                .requires(shaders);
        Option ssr = CycleOption.toggle("Reflexos na água", IntValue.config("enableSsr"),
                "Reflete o terreno e os objetos visíveis na tela (SSR).",
                "Desligado: a água reflete só o céu.", RELOAD)
                .requires(shaders);
        Option ssrSteps = new SliderOption("Qualidade dos reflexos", IntValue.config("ssrSteps"), 8, 48, 4,
                samples(), "Passos de busca de cada reflexo. Mais passos: menos falhas nos reflexos.", RELOAD)
                .requires(ssr);
        Option waves = new SliderOption("Detalhe das ondas", IntValue.config("waveDetail"), 1, 6, 1,
                new SliderOption.Format() {
                    public String format(int v) { return v + (v == 1 ? " camada" : " camadas"); }
                }, "Camadas de ondas sobrepostas na superfície da água (também no terreno distante).", RELOAD)
                .requires(shaders);

        // Baixo, Medio, Alto (= padrao da 1.1.0), Ultra
        Option[] members = { shadowDist, shadowRes, shadowSamples, vl, vlSteps, gtao, gtaoSlices, clouds, ssr, ssrSteps, waves };
        int[][] presets = {
                { 32, 512, 6, 0, 6, 0, 1, 0, 0, 12, 2 },
                { 48, 1024, 8, 1, 8, 1, 1, 1, 1, 16, 3 },
                { 56, 1024, 12, 1, 12, 1, 2, 2, 1, 24, 3 },
                { 96, 2048, 16, 1, 16, 1, 3, 3, 1, 32, 4 } };

        p.group("Photon");
        p.add(shaders);
        p.add(new ProfileOption("Perfil de qualidade", new String[] { "Baixo", "Médio", "Alto", "Ultra" },
                members, presets,
                "Ajusta de uma vez sombras, luz volumétrica, oclusão, nuvens, reflexos e ondas.",
                "Alto é o visual padrão. Mudar qualquer opção dessas torna o perfil Personalizado.")
                .requires(shaders));

        p.group("Sombras");
        p.add(shadowDist);
        p.add(shadowRes);
        p.add(shadowSamples);
        p.add(new SliderOption("Suavidade das sombras", IntValue.config("shadowSoftness"), 0, 300, 10,
                SliderOption.suffix("%"),
                "Tamanho da penumbra: quanto a sombra se espalha longe do objeto que a projeta.", RELOAD)
                .requires(shaders));
        p.add(new SliderOption("Sombra das nuvens", IntValue.config("cloudShadowStrength"), 0, 100, 5,
                new SliderOption.Format() {
                    public String format(int v) { return v == 0 ? "Desligada" : v + "%"; }
                }, "Intensidade das sombras que as nuvens projetam no terreno.", RELOAD)
                .requires(shaders));
        p.add(CycleOption.toggle("Sombras de entidades", IntValue.config("enableEntityShadows"),
                "Jogadores, mobs e itens projetam sombras do sol e da lua.")
                .requires(shaders));

        p.group("Iluminação");
        p.add(gtao);
        p.add(gtaoSlices);
        p.add(vl);
        p.add(vlSteps);
        p.add(new SliderOption("Luz de blocos", IntValue.config("blockLightIntensity"), 25, 200, 5,
                SliderOption.suffix("%"),
                "Intensidade da luz de tochas, lâmpadas e outras fontes de luz.", RELOAD)
                .requires(shaders));
        p.add(new SliderOption("Blocos emissivos", IntValue.config("emissionIntensity"), 0, 200, 10,
                SliderOption.suffix("%"),
                "Brilho próprio de blocos que emitem luz, como lava e glowstone.", RELOAD)
                .requires(shaders));
        p.add(CycleOption.toggle("Luz colorida", IntValue.config("enableColoredLight"),
                "Fontes de luz tingem o ambiente com a própria cor (a lava ilumina em laranja, por exemplo).",
                "Desligada: luz de blocos com cor única, um pouco mais leve.")
                .requires(shaders));
        p.add(new SliderOption("Alcance da luz colorida", IntValue.config("coloredLightRange"), 8, 64, 8,
                SliderOption.suffix(" blocos"),
                "Distância da câmera até onde a cor das fontes de luz é calculada. Mais alto pesa mais na CPU.", RELOAD)
                .requires(shaders));

        p.group("Céu e nuvens");
        p.add(clouds);
        Option extras = CycleOption.toggle("Céu extra", IntValue.config("enableSkyExtras"),
                "Ativa os efeitos de céu abaixo.")
                .requires(shaders);
        p.add(extras);
        p.add(CycleOption.toggle("Cirros", IntValue.config("enableCirrus"),
                "Nuvens altas e finas acima das nuvens principais.", RELOAD).requires(extras));
        p.add(CycleOption.toggle("Aurora", IntValue.config("enableAurora"),
                "Aurora no céu noturno em algumas noites.", RELOAD).requires(extras));
        p.add(CycleOption.toggle("Arco-íris", IntValue.config("enableRainbow"),
                "Arco-íris depois da chuva.", RELOAD).requires(extras));

        p.group("Água");
        p.add(ssr);
        p.add(ssrSteps);
        p.add(new SliderOption("Refração", IntValue.config("refractionStrength"), 0, 200, 10,
                SliderOption.suffix("%"),
                "Quanto a água distorce o que está embaixo dela.", RELOAD)
                .requires(shaders));
        p.add(new SliderOption("Turbidez da água", IntValue.config("waterTurbidity"), 0, 200, 10,
                SliderOption.suffix("%"),
                "Quanto o fundo se mistura à cor da água conforme a profundidade, vista de fora.",
                "0%: água cristalina. Não muda a visão debaixo d'água.", RELOAD)
                .requires(shaders));
        p.add(waves);
        p.add(new SliderOption("Força das ondas", IntValue.config("waveStrength"), 0, 200, 10,
                SliderOption.suffix("%"),
                "Altura das ondas na superfície vista de fora (também no terreno distante).", RELOAD)
                .requires(shaders));

        p.group("Pós-processamento");
        p.add(new ActionOption("Exposição", "Em Geral > Brilho", null,
                "Com os shaders ativos, a opção Brilho da aba Geral ajusta a compensação de exposição do Photon."));
        p.add(CycleOption.toggle("Suavização de bordas", IntValue.config("enableFxaa"),
                "Suaviza bordas serrilhadas (FXAA), somado ao anti-serrilhado temporal sempre ativo.", RELOAD)
                .requires(shaders));
        Option bloom = CycleOption.toggle("Bloom", IntValue.config("enableBloom"),
                "Brilho difuso em volta de luzes e áreas muito claras.", RELOAD)
                .requires(shaders);
        p.add(bloom);
        p.add(new SliderOption("Intensidade do bloom", IntValue.config("bloomIntensity"), 0, 300, 10,
                SliderOption.suffix("%"), "Força do brilho difuso.", RELOAD)
                .requires(bloom));
        p.add(new SliderOption("Saturação", IntValue.config("saturation"), 0, 200, 5,
                SliderOption.suffix("%"), "Intensidade das cores. 0% deixa a imagem em preto e branco.", RELOAD)
                .requires(shaders));
        p.add(new SliderOption("Contraste", IntValue.config("contrast"), 80, 150, 1,
                new SliderOption.Format() {
                    public String format(int v) { return v == 105 ? "Padrão" : (v > 105 ? "+" : "") + (v - 105); }
                }, "Diferença entre áreas claras e escuras.", RELOAD)
                .requires(shaders));
        Option dof = CycleOption.toggle("Profundidade de campo", IntValue.config("enableDof"),
                "Desfoca o que está fora de foco, como uma câmera real.")
                .requires(shaders);
        p.add(dof);
        p.add(new SliderOption("Intensidade do desfoque", IntValue.config("dofStrength"), 1, 10, 1, null,
                "Quanto a profundidade de campo desfoca.").requires(dof));
        Option blur = CycleOption.toggle("Desfoque de movimento", IntValue.config("enableMotionBlur"),
                "Rastro de desfoque ao mover a câmera rapidamente.")
                .requires(shaders);
        p.add(blur);
        p.add(new SliderOption("Intensidade do movimento", IntValue.config("motionBlurStrength"), 10, 100, 10,
                SliderOption.suffix("%"), "Quanto o desfoque de movimento borra a imagem.").requires(blur));
        return p;
    }

    private static SliderOption.Format samples() {
        return SliderOption.suffix(" amostras");
    }
}
