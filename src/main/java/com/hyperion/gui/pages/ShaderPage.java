package com.hyperion.gui.pages;

import com.hyperion.gui.Lang;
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

    private static String[] quality() { return new String[] { Lang.t("Baixa", "Low"), Lang.t("Média", "Medium"), Lang.t("Alta", "High"), "Ultra" }; }
    private static String reload() { return Lang.t("Recompila os shaders ao aplicar.", "Recompiles shaders when applied."); }

    private ShaderPage() {
    }

    public static OptionPage build(Option shaders) {
        OptionPage p = new OptionPage("Shaders");

        // Sombras
        Option shadowDist = new SliderOption(Lang.t("Distância das sombras", "Shadow distance"), IntValue.config("shadowDistance"), 24, 256, 8,
                SliderOption.suffix(Lang.t(" blocos", " blocks")),
                Lang.t("Até onde as sombras do sol e da lua são desenhadas.", "How far sun and moon shadows are drawn."), Lang.t("Impacto no desempenho: alto.", "Performance impact: high."))
                .requires(shaders);
        Option shadowRes = new SliderOption(Lang.t("Resolução das sombras", "Shadow resolution"), IntValue.config("shadowResolution"), 512, 2048, 512,
                SliderOption.suffix(" px"),
                Lang.t("Nitidez das sombras. Valores maiores usam mais memória de vídeo.", "Shadow sharpness. Higher values use more video memory."))
                .requires(shaders);
        Option shadowSamples = new SliderOption(Lang.t("Qualidade do filtro", "Filter quality"), IntValue.config("shadowSamples"), 6, 24, 2,
                samples(), Lang.t("Amostras usadas para suavizar as bordas das sombras.", "Samples used to soften shadow edges."),
                Lang.t("Mais amostras: bordas mais limpas, com custo maior.", "More samples: cleaner edges, at a higher cost."), reload())
                .requires(shaders);

        // Iluminacao
        Option vl = CycleOption.toggle(Lang.t("Luz volumétrica", "Volumetric light"), IntValue.config("enableVolumetricLight"),
                Lang.t("Raios de luz visíveis no ar (sol entre árvores, neblina iluminada).", "Visible light rays in the air (sun through trees, lit fog)."),
                Lang.t("Impacto no desempenho: médio.", "Performance impact: medium."))
                .requires(shaders);
        Option vlSteps = new SliderOption(Lang.t("Qualidade da luz volumétrica", "Volumetric light quality"), IntValue.config("vlSteps"), 6, 24, 2,
                samples(), Lang.t("Amostras ao longo de cada raio de luz. Menos amostras: mais ruído.", "Samples along each light ray. Fewer samples: more noise."), reload())
                .requires(vl);
        Option gtao = CycleOption.toggle(Lang.t("Oclusão de ambiente", "Ambient occlusion"), IntValue.config("enableGtao"),
                Lang.t("Escurece cantos, frestas e a base de objetos (GTAO), dando profundidade à cena.", "Darkens corners, crevices and the base of objects (GTAO), adding depth to the scene."),
                Lang.t("Impacto no desempenho: médio.", "Performance impact: medium."), reload())
                .requires(shaders);
        Option gtaoSlices = new SliderOption(Lang.t("Qualidade da oclusão", "Occlusion quality"), IntValue.config("gtaoSlices"), 1, 4, 1,
                new SliderOption.Format() {
                    public String format(int v) { return quality()[v - 1]; }
                }, Lang.t("Direções analisadas por pixel na oclusão de ambiente.", "Directions sampled per pixel for ambient occlusion."), reload())
                .requires(gtao);

        // Ceu e agua
        Option clouds = new CycleOption(Lang.t("Qualidade das nuvens", "Cloud quality"), IntValue.config("cloudQuality"), quality(),
                Lang.t("Passos de cálculo das nuvens volumétricas. Mais passos: nuvens mais definidas.", "Volumetric cloud ray-march steps. More steps: more defined clouds."),
                Lang.t("Para ligar ou desligar as nuvens use Geral > Nuvens.", "To turn clouds on or off use General > Clouds."), reload())
                .requires(shaders);
        Option ssr = CycleOption.toggle(Lang.t("Reflexos na água", "Water reflections"), IntValue.config("enableSsr"),
                Lang.t("Reflete o terreno e os objetos visíveis na tela (SSR).", "Reflects terrain and objects visible on screen (SSR)."),
                Lang.t("Desligado: a água reflete só o céu.", "Off: water reflects only the sky."), reload())
                .requires(shaders);
        Option ssrSteps = new SliderOption(Lang.t("Qualidade dos reflexos", "Reflection quality"), IntValue.config("ssrSteps"), 8, 48, 4,
                samples(), Lang.t("Passos de busca de cada reflexo. Mais passos: menos falhas nos reflexos.", "Search steps per reflection. More steps: fewer reflection artifacts."), reload())
                .requires(ssr);
        Option waves = new SliderOption(Lang.t("Detalhe das ondas", "Wave detail"), IntValue.config("waveDetail"), 1, 6, 1,
                new SliderOption.Format() {
                    public String format(int v) { return v + (v == 1 ? Lang.t(" camada", " layer") : Lang.t(" camadas", " layers")); }
                }, Lang.t("Camadas de ondas sobrepostas na superfície da água (também no terreno distante).", "Overlapping wave layers on the water surface (also in distant terrain)."), reload())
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
        p.add(new ProfileOption(Lang.t("Perfil de qualidade", "Quality profile"), new String[] { Lang.t("Baixo", "Low"), Lang.t("Médio", "Medium"), Lang.t("Alto", "High"), "Ultra" },
                members, presets,
                Lang.t("Ajusta de uma vez sombras, luz volumétrica, oclusão, nuvens, reflexos e ondas.", "Sets shadows, volumetric light, occlusion, clouds, reflections and waves at once."),
                Lang.t("Alto é o visual padrão. Mudar qualquer opção dessas torna o perfil Personalizado.", "High is the default look. Changing any of these options makes the profile Custom."))
                .requires(shaders));

        p.group(Lang.t("Sombras", "Shadows"));
        p.add(shadowDist);
        p.add(shadowRes);
        p.add(shadowSamples);
        p.add(new SliderOption(Lang.t("Suavidade das sombras", "Shadow softness"), IntValue.config("shadowSoftness"), 0, 300, 10,
                SliderOption.suffix("%"),
                Lang.t("Tamanho da penumbra: quanto a sombra se espalha longe do objeto que a projeta.", "Penumbra size: how much the shadow spreads away from the object casting it."), reload())
                .requires(shaders));
        p.add(new SliderOption(Lang.t("Sombra das nuvens", "Cloud shadows"), IntValue.config("cloudShadowStrength"), 0, 100, 5,
                new SliderOption.Format() {
                    public String format(int v) { return v == 0 ? Lang.t("Desligada", "OFF") : v + "%"; }
                }, Lang.t("Intensidade das sombras que as nuvens projetam no terreno.", "Strength of the shadows clouds cast on the terrain."), reload())
                .requires(shaders));
        p.add(CycleOption.toggle(Lang.t("Sombras de entidades", "Entity shadows"), IntValue.config("enableEntityShadows"),
                Lang.t("Jogadores, mobs e itens projetam sombras do sol e da lua.", "Players, mobs and items cast sun and moon shadows."))
                .requires(shaders));

        p.group(Lang.t("Iluminação", "Lighting"));
        p.add(gtao);
        p.add(gtaoSlices);
        p.add(vl);
        p.add(vlSteps);
        p.add(new SliderOption(Lang.t("Luz de blocos", "Block light"), IntValue.config("blockLightIntensity"), 25, 200, 5,
                SliderOption.suffix("%"),
                Lang.t("Intensidade da luz de tochas, lâmpadas e outras fontes de luz.", "Brightness of torches, lamps and other light sources."), reload())
                .requires(shaders));
        p.add(new SliderOption(Lang.t("Blocos emissivos", "Emissive blocks"), IntValue.config("emissionIntensity"), 0, 200, 10,
                SliderOption.suffix("%"),
                Lang.t("Brilho próprio de blocos que emitem luz, como lava e glowstone.", "Self-glow of light-emitting blocks such as lava and glowstone."), reload())
                .requires(shaders));
        p.add(CycleOption.toggle(Lang.t("Luz colorida", "Colored light"), IntValue.config("enableColoredLight"),
                Lang.t("Fontes de luz tingem o ambiente com a própria cor (a lava ilumina em laranja, por exemplo).", "Light sources tint their surroundings with their own color (lava glows orange, for example)."),
                Lang.t("Desligada: luz de blocos com cor única, um pouco mais leve.", "Off: single-color block light, slightly lighter."))
                .requires(shaders));
        p.add(new CycleOption(Lang.t("Luz dinâmica na mão", "Dynamic handheld light"), IntValue.config("handheldLight"),
                new String[] { Lang.t("Desligada", "OFF"), Lang.t("Só jogador", "Player only"), Lang.t("Todas as entidades", "All entities") },
                Lang.t("Tochas, glowstone, balde de lava e outros itens luminosos iluminam o ambiente em tempo real.", "Torches, glowstone, lava buckets and other light-emitting items light up their surroundings in real time."),
                Lang.t("Funciona também sem shaders (sem cor). Todas as entidades: mobs, jogadores e itens dropados.", "Also works without shaders (no color). All entities: mobs, players and dropped items.")));
        p.add(new SliderOption(Lang.t("Alcance da luz colorida", "Colored light range"), IntValue.config("coloredLightRange"), 8, 64, 8,
                SliderOption.suffix(Lang.t(" blocos", " blocks")),
                Lang.t("Distância da câmera até onde a cor das fontes de luz é calculada. Mais alto pesa mais na CPU.", "Distance from the camera up to which light source colors are computed. Higher costs more CPU."), reload())
                .requires(shaders));

        p.group(Lang.t("Céu e nuvens", "Sky and clouds"));
        p.add(clouds);
        Option extras = CycleOption.toggle(Lang.t("Céu extra", "Sky extras"), IntValue.config("enableSkyExtras"),
                Lang.t("Ativa os efeitos de céu abaixo.", "Enables the sky effects below."))
                .requires(shaders);
        p.add(extras);
        p.add(CycleOption.toggle(Lang.t("Cirros", "Cirrus"), IntValue.config("enableCirrus"),
                Lang.t("Nuvens altas e finas acima das nuvens principais.", "High, thin clouds above the main clouds."), reload()).requires(extras));
        p.add(CycleOption.toggle("Aurora", IntValue.config("enableAurora"),
                Lang.t("Aurora no céu noturno em algumas noites.", "Aurora in the night sky on some nights."), reload()).requires(extras));
        p.add(CycleOption.toggle(Lang.t("Arco-íris", "Rainbow"), IntValue.config("enableRainbow"),
                Lang.t("Arco-íris depois da chuva.", "Rainbow after rain."), reload()).requires(extras));

        p.group(Lang.t("Água", "Water"));
        p.add(ssr);
        p.add(ssrSteps);
        p.add(new SliderOption(Lang.t("Refração", "Refraction"), IntValue.config("refractionStrength"), 0, 200, 10,
                SliderOption.suffix("%"),
                Lang.t("Quanto a água distorce o que está embaixo dela.", "How much water distorts what is beneath it."), reload())
                .requires(shaders));
        p.add(new SliderOption(Lang.t("Turbidez da água", "Water turbidity"), IntValue.config("waterTurbidity"), 0, 200, 10,
                SliderOption.suffix("%"),
                Lang.t("Quanto o fundo se mistura à cor da água conforme a profundidade, vista de fora.", "How much the bottom blends into the water color with depth, seen from above."),
                Lang.t("0%: água cristalina. Não muda a visão debaixo d'água.", "0%: crystal-clear water. Does not affect underwater view."), reload())
                .requires(shaders));
        p.add(waves);
        p.add(new SliderOption(Lang.t("Força das ondas", "Wave strength"), IntValue.config("waveStrength"), 0, 200, 10,
                SliderOption.suffix("%"),
                Lang.t("Altura das ondas na superfície vista de fora (também no terreno distante).", "Height of surface waves seen from above (also in distant terrain)."), reload())
                .requires(shaders));

        p.group(Lang.t("Pós-processamento", "Post-processing"));
        p.add(new ActionOption(Lang.t("Exposição", "Exposure"), Lang.t("Em Geral > Brilho", "In General > Brightness"), null,
                Lang.t("Com os shaders ativos, a opção Brilho da aba Geral ajusta a compensação de exposição do Photon.", "With shaders on, the Brightness option in the General tab adjusts Photon's exposure compensation.")));
        p.add(CycleOption.toggle(Lang.t("Suavização de bordas", "Anti-aliasing"), IntValue.config("enableFxaa"),
                Lang.t("Suaviza bordas serrilhadas (FXAA), somado ao anti-serrilhado temporal sempre ativo.", "Smooths jagged edges (FXAA), on top of the always-on temporal anti-aliasing."), reload())
                .requires(shaders));
        Option bloom = CycleOption.toggle("Bloom", IntValue.config("enableBloom"),
                Lang.t("Brilho difuso em volta de luzes e áreas muito claras.", "Soft glow around lights and very bright areas."), reload())
                .requires(shaders);
        p.add(bloom);
        p.add(new SliderOption(Lang.t("Intensidade do bloom", "Bloom intensity"), IntValue.config("bloomIntensity"), 0, 300, 10,
                SliderOption.suffix("%"), Lang.t("Força do brilho difuso.", "Strength of the soft glow."), reload())
                .requires(bloom));
        p.add(new SliderOption(Lang.t("Saturação", "Saturation"), IntValue.config("saturation"), 0, 200, 5,
                SliderOption.suffix("%"), Lang.t("Intensidade das cores. 0% deixa a imagem em preto e branco.", "Color intensity. 0% makes the image black and white."), reload())
                .requires(shaders));
        p.add(new SliderOption(Lang.t("Contraste", "Contrast"), IntValue.config("contrast"), 80, 150, 1,
                new SliderOption.Format() {
                    public String format(int v) { return v == 105 ? Lang.t("Padrão", "Default") : (v > 105 ? "+" : "") + (v - 105); }
                }, Lang.t("Diferença entre áreas claras e escuras.", "Difference between light and dark areas."), reload())
                .requires(shaders));
        Option dof = CycleOption.toggle(Lang.t("Profundidade de campo", "Depth of field"), IntValue.config("enableDof"),
                Lang.t("Desfoca o que está fora de foco, como uma câmera real.", "Blurs what is out of focus, like a real camera."))
                .requires(shaders);
        p.add(dof);
        p.add(new SliderOption(Lang.t("Intensidade do desfoque", "Blur strength"), IntValue.config("dofStrength"), 1, 10, 1, null,
                Lang.t("Quanto a profundidade de campo desfoca.", "How much depth of field blurs.")).requires(dof));
        Option blur = CycleOption.toggle(Lang.t("Desfoque de movimento", "Motion blur"), IntValue.config("enableMotionBlur"),
                Lang.t("Rastro de desfoque ao mover a câmera rapidamente.", "Blur trail when moving the camera quickly."))
                .requires(shaders);
        p.add(blur);
        p.add(new SliderOption(Lang.t("Intensidade do movimento", "Motion blur strength"), IntValue.config("motionBlurStrength"), 10, 100, 10,
                SliderOption.suffix("%"), Lang.t("Quanto o desfoque de movimento borra a imagem.", "How much motion blur smears the image.")).requires(blur));
        return p;
    }

    private static SliderOption.Format samples() {
        return SliderOption.suffix(Lang.t(" amostras", " samples"));
    }
}
