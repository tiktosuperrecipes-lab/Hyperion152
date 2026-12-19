# Hyperion152

*[English](#english) | [Português](#português)*

## English

A modern OpenGL 4.3+ rendering engine and visual overhaul for **Minecraft 1.5.2** (Forge 7.8.1.738) — **written from scratch** with asynchronous chunk meshing, cascaded colored lighting, 128+ chunk procedural LODs, a redesigned settings menu, and natively integrated Photon shaders.

> **100% Built From Scratch:** Hyperion152 is **not** a backport or fork of Sodium, Iris, or Distant Horizons. The renderer, chunk/LOD pipeline, lighting engine, occlusion system, and GUI were all written from the ground up specifically for 1.5.2. Only the GLSL shader passes and assets from [Photon Shaders](#credits-photon-shaders) were ported and adapted to run natively on Hyperion's custom G-buffer pipeline — **no Iris, OptiFine, or external shaderpack folder required.**

| Vanilla 1.5.2 (548 FPS avg) | Hyperion152 — Performance (1158 FPS avg) |
| :---: | :---: |
| ![Vanilla 1.5.2](docs/vanilla.jpg) | ![Hyperion152 Performance](docs/hyperion-perf.jpg) |

<p align="center">
  <img src="docs/hyperion-shaders.jpg" width="900" alt="Hyperion152 with Photon Shaders and LODs">
  <br>
  <em>Hyperion152 with native Photon shaders, volumetric clouds, and distant LODs (~175–234 FPS on R5 5500 + RX 6700 XT)</em>
</p>

### Features

- **Custom modern chunk renderer:** subchunks grouped into regions, GPU buffers managed via VAO and Multi-Draw Indirect (MDI), drastically reducing draw calls per frame.
- **Asynchronous chunk rendering:** mesh building runs on a background thread pool, and the main thread only uploads the compiled result to the GPU.
- **Asynchronous chunk loading:** disk reads and writes on separate threads, with chunks preloaded ahead of the player.
- **Advanced culling:** cave culling, per-region frustum culling, conservative LOD occlusion, and entity/particle culling.
- **Dynamic colored block light:** dual-resolution cascaded 3D volume with configurable range (8 to 64 blocks) and time-sliced scanning.
- **Natively integrated Photon shaders:** ported directly into Hyperion's custom pipeline (plug-and-play) — approximate global illumination (GTAO), volumetric clouds, physical atmosphere, fog, bloom, TAA, auto exposure, water reflections/refraction (SSR), and soft-penumbra shadows.
- **Entity shadows:** mobs and entities cast real directional shadows on the ground, with shadow bias correction for large models and automatic removal of the vanilla circular shadow when shaders are active.
- **128+ chunk LODs with background generation:** long-distance horizon rendering (*Surface* and *Features* modes) with real-time syncing of player changes and a lightweight disk cache (`.hlod`).
- **Modern settings menu:** fully rewritten video screen (inspired by modern performance mods) with 5 tabs, scrolling, detailed descriptions, and live Photon parameter control via `#define` injection.
- **Zoom:** hold `Z` (configurable in Controls), adjustable with the mouse wheel.

#### Asynchronous chunk rendering

When a subchunk changes (block placed, broken or lighting updated), the pipeline works like this:

1. The main thread copies a snapshot of the subchunk and its neighbors. The copy is made once, and buffers are recycled through a pool.
2. The snapshot is queued and processed by a meshing thread pool (`render.meshingThreads`, default 2).
3. Each result gets a version number. If the subchunk changed again while the mesh was being built, the old version is discarded, so an outdated mesh never shows up.
4. The main thread collects finished meshes and uploads them to the GPU in batches grouped by region, with time and upload limits to avoid frametime spikes. Only it makes OpenGL calls, so there is no concurrent context access.

As a result, mesh building does not stall the frame, and the workload is spread across CPU cores. For chunk reads and writes, the I/O pool (`chunk.ioThreads`, default 2) does the same on disk, without blocking the game.

#### Distant generation and LOD syncing

The distant terrain system renders the horizon far beyond the normal view distance without overloading memory or corrupting saves:

- **Thread isolation:** distant generation uses separate generator instances and an isolation patch on Minecraft's `IntCache`, guaranteeing zero biome corruption in the real world.
- **Generation modes:**
  - **Surface:** computes terrain, biomes and water in memory extremely fast (~10 s for 128 chunks), without writing `.mca` files.
  - **Features:** places approximate trees and vegetation for each biome in temporary memory, with configurable range (default 48 chunks) and *Surface* mode filling the horizon beyond that.
- **Real-time syncing:** when the player approaches and the real chunk loads, real data permanently replaces the *Features* approximation. Builds, block breaks and terrain changes are detected and update the LOD mesh automatically when the chunk unloads or after short editing pauses.
- **LOD occlusion culling:** LOD sectors fully hidden behind mountains or solid real-terrain builds are no longer drawn by the GPU (*"Hide occluded terrain"* option), respecting transparency such as glass, water and foliage. Mesh uploads are limited to 1 MB per frame.

#### Cascaded colored light (Block Light Volume)

Light propagation from emissive blocks (torches, redstone, lava and modded blocks) was optimized to avoid stutters during fast movement:

- **Frame-split scanning:** block scanning runs in time slices (max ~1 ms per frame).
- **Dual-resolution volume:** up to 32 blocks from the camera, light is computed on a fine per-block grid (1×1). Beyond that, a secondary volume with 2-block cells cuts memory usage from ~100 MB to just ~22 MB at max range (64 blocks), with a smooth transition in the shader.

#### Video menu and native options

The vanilla video settings menu was replaced by a modern interface with 5 tabs (*General*, *Performance*, *Distant terrain*, *Shaders* and *Advanced*):

- **Safety lock:** incompatible legacy 1.5.2 options (*Advanced OpenGL* and *3D Anaglyph*) are locked off and hidden, even against manual edits to `options.txt`.
- **Photon settings:** control of quality profiles, shadow parameters, lighting, volumetric clouds, water turbidity/waves and post-processing, recompiling only when clicking Apply or Done.
- **F3 diagnostics:** GPU time metrics per render pass and monitoring of CPU times, worst frame, server tick and GC pauses (no impact when F3 is closed).

#### Incompatibilities

**Not compatible with OptiFine or FPS Plus.** Both replace the same terrain and chunk rendering pipeline that Hyperion rewrites. Using more than one together causes bytecode patch conflicts, loading failures or incorrect rendering. Remove those mods from your instance before using Hyperion.

### What's new in 2.1.0

#### New

- **Handheld dynamic light.** Holding a torch, lava, glowstone or other light sources lights up the surroundings. Works with shaders (colored light) and without (vanilla light). Light-emitting blocks from mods are recognized. A weak handheld light never overrides the color of a stronger placed light.
- **New menu option, "Handheld dynamic light":** Off, Player only (default) or All entities.
- **Water diagnostic mode (F7, mode 8).** Shows Fresnel, thickness and sky light of the water; magenta means NaN. Debug tool only.
- Limitations: light passes through walls, and entities and the first-person hand get no dynamic light when shaders are off.

#### Fixes

- **White blowout and bloom on bright pixels (fence, sandstone, grate).** Blocks without their own light were treated as emissive. Now only blocks that really emit light do (including mod lamps). Handheld light also has a cap to avoid blowout.
- **"Ghost torch".** Breaking a torch left a yellowish glow on the ground, caused by a light propagation bug in LightOptimizer. Areas already saved with the leftover are only cleaned by placing and breaking a torch in the same spot.
- **1×1 checkered light on the water surface.** Water now has smooth per-vertex lighting (average of the 4 corners, ignoring opaque blocks), and the water G-buffer stores block light with higher precision.
- **Black LODs seen through water.** Thickness was computed up to the LOD, possibly hundreds of blocks away, and absorption zeroed the color. Thickness is now limited by the water's exit face.
- **Black dots on the edges of vertical water ripples.** Strips without a valid exit face produced huge thickness. On side faces, a thickness above 6 blocks now becomes 1.5. Side-wave slope is capped at about 31° and the normal never turns away from the camera. NaN or infinite results show the background instead of black.
  - Side effect: a truly thick (6+ blocks) side wall of water looks like a thin sheet.

#### Notes

- **Already loaded chunks:** the water fix only shows in rebuilt chunks. Re-entering the world applies it everywhere.
- **Mod blocks that write their own normals:** if a mod writes its own normals in the fallback pass, the block goes back to the old emission heuristic.
- **Validation:** all shaders passed glslang (44 of 44) and `./gradlew build` passed. The fixes were not tested in-game by the author.
- The black dots on vertical water were fixed by the effect, not the root cause; why some strips lack an exit face is unconfirmed.

### Requirements

- Minecraft 1.5.2 with **Forge 7.8.1.738**.
- GPU with OpenGL 3.3 or higher (OpenGL 4.3+ recommended for full VAO+MDI).
- **Java 8** (recommended for Forge 1.5.2 and the JVM flags below; make sure your instance is not running on Java 6/7).
- **Updated LWJGL 2 (Highly Recommended):** In modern launchers like Prism Launcher or MultiMC, update the instance's **LWJGL 2** component to the latest available version (e.g., `2.9.4-nightly`) to ensure proper OpenGL 4.3+ context creation and window/input stability.

#### Recommended memory and JVM arguments

To reduce garbage collector (GC) stutters when loading chunks quickly with shaders and LODs enabled, set your launcher memory allocation as shown below and add these JVM arguments:

- **Minimum Memory Usage (`-Xms`):** `2048 MiB`
- **Maximum Memory Usage (`-Xmx`):** `4096 MiB`
- **JVM arguments:**

```bash
-Djava.security.properties=java.security -Djava.util.Arrays.useLegacyMergeSort=true -XX:+UnlockExperimentalVMOptions -XX:+UseG1GC -XX:G1NewSizePercent=20 -XX:G1ReservePercent=20 -XX:MaxGCPauseMillis=25 -XX:G1HeapRegionSize=32M -XX:+AggressiveOpts -XX:+OptimizeStringConcat
```

### Installation

1. Set up a Minecraft 1.5.2 instance with **Forge 7.8.1.738** and **Java 8** (recommended: Prism Launcher / MultiMC).
2. In the instance's *Version* tab, select **LWJGL 2** and update it to the newest available build (`2.9.4-nightly`).
3. Set memory allocation to **2048 MiB (min) / 4096 MiB (max)** and paste the recommended JVM arguments.
4. Remove **OptiFine** or **FPS Plus** if installed.
5. Download `hyperion152-2.1.0-mc1.5.2.jar` from the [Releases](../../releases) page.
6. Put the file in your instance's **`coremods`** folder (not `mods`).
7. Launch the game — shaders and LODs work out of the box!

### Commands

- `/hyperion stats`: performance, generation and LOD/chunk telemetry statistics.
- `/hyperion toggle <cpu|fastmath|ai|chunk|gl|lod>`: turns a module on or off at runtime.
- `/hyperion debug`: detailed pipeline debug information.

### Building

```bash
./gradlew build
```

The compiled jar is output to `build/libs/`.

### Structure

- `src/main/java/com/hyperion/asm/`: bytecode patches (ASM) on Minecraft classes.
- `src/main/java/com/hyperion/render/`: custom terrain renderer, G-buffers, LOD pipeline, occlusion and GL.
- `src/main/java/com/hyperion/gui/`: video menu interface and settings components.
- `src/main/java/com/hyperion/core/`: initialization, commands, zoom and CPU/GPU telemetry.
- `src/main/resources/hyperion/shaders/`: GLSL shaders (terrain, water, composite, post-processing and LOD passes).

### License

Hyperion152 code is licensed under MIT. See [LICENSE](LICENSE).

#### Credits: Photon Shaders

The shaders and data in `src/main/resources/hyperion/photon/` and the `ph_*.glsl` files are ported from [Photon Shaders](https://github.com/sixthsurge/photon), by Benjamin Stott ("SixthSurge") and contributors. These parts follow the [Photon Shaders License](src/main/resources/hyperion/photon/LICENSE.txt), not MIT. In short: they may not be redistributed on platforms that pay the creator (such as Modrinth and CurseForge) nor sold without the author's written permission.

---

## Português

Engine gráfica moderna em OpenGL 4.3+ e reformulação visual para **Minecraft 1.5.2** (Forge 7.8.1.738) — **escrita do zero** com malhas assíncronas, luz colorida em cascata, LODs procedurais de 128+ chunks, novo menu de configurações e shaders Photon integrados nativamente.

> **100% Feito do Zero:** O Hyperion152 **não** é um backport nem um fork de Sodium, Iris ou Distant Horizons. Todo o renderizador, pipeline de chunks/LODs, sistema de iluminação, oclusão e interface foram escritos do zero especificamente para a 1.5.2. Apenas os passes GLSL e assets do [Photon Shaders](#créditos-photon-shaders) foram portados e adaptados para rodar nativamente na pipeline de G-buffers própria do Hyperion — **sem precisar de Iris, OptiFine nem pasta de shaderpacks.**

| Vanilla 1.5.2 (548 FPS média) | Hyperion152 — Desempenho (1158 FPS média) |
| :---: | :---: |
| ![Vanilla 1.5.2](docs/vanilla.jpg) | ![Hyperion152 Desempenho](docs/hyperion-perf.jpg) |

<p align="center">
  <img src="docs/hyperion-shaders.jpg" width="900" alt="Hyperion152 com Shaders Photon e LODs">
  <br>
  <em>Hyperion152 com shaders Photon nativos, nuvens volumétricas e LODs distantes (~175–234 FPS em R5 5500 + RX 6700 XT)</em>
</p>

### Recursos

- **Renderizador moderno próprio:** agrupamento de subchunks em regiões, buffers de GPU gerenciados via VAO e Multi-Draw Indirect (MDI), reduzindo drasticamente as chamadas de desenho (*draw calls*) por frame.
- **Renderização assíncrona de chunks:** a geração das malhas roda em um pool de threads de fundo, e a thread principal apenas envia o resultado compilado para a GPU.
- **Carregamento assíncrono de chunks:** leitura e gravação em disco em threads separadas, com pré-carregamento de chunks à frente do jogador.
- **Culling avançado:** culling de cavernas, frustum por região, oclusão conservadora de LODs e culling de entidades e partículas.
- **Luz de blocos dinâmica e colorida:** volume 3D em cascata de dupla resolução com alcance configurável (8 a 64 blocos) e varredura fatiada no tempo (*time-sliced*).
- **Shaders Photon integrados nativamente:** portados direto para a pipeline do Hyperion (*plug-and-play*) — iluminação global aproximada (GTAO), nuvens volumétricas, atmosfera física, névoa, bloom, TAA, exposição automática, reflexos/refração de água (SSR) e sombras com penumbra suave.
- **Sombras em entidades:** mobs e entidades projetam sombras direcionais reais no chão, com correção de *shadow bias* para modelos grandes e remoção automática da sombra circular vanilla quando os shaders estão ativos.
- **LODs de 128+ chunks com geração distante:** renderização de horizontes em segundo plano (modos *Surface* e *Features*) com sincronização em tempo real das alterações do jogador e cache leve em disco (`.hlod`).
- **Menu de configurações moderno:** tela de vídeo totalmente reescrita (inspirada em interfaces de mods modernos de desempenho) com 5 abas, rolagem, descrições detalhadas e controle de parâmetros do Photon via injeção de `#define`.
- **Zoom:** segurando `Z` (configurável em Controles), ajustável pelo scroll do mouse.

#### Renderização assíncrona de chunks

Quando um subchunk muda (bloco colocado, quebrado ou iluminação atualizada), o pipeline funciona assim:

1. A thread principal copia um snapshot do subchunk e de seus vizinhos. A cópia é feita uma vez, e os buffers são reciclados por um pool.
2. O snapshot entra em uma fila e é processado por um pool de threads de malha (`render.meshingThreads`, padrão 2).
3. Cada resultado recebe um número de versão. Se o subchunk mudou de novo enquanto a malha era calculada, a versão antiga é descartada, então nunca aparece uma malha desatualizada.
4. A thread principal recolhe as malhas prontas e envia para a GPU em lotes agrupados por região, com limite de tempo e envio para evitar picos de frametime. Só ela faz chamadas OpenGL, então não há acesso concorrente ao contexto.

O resultado é que a construção das malhas não trava o frame, e a carga de trabalho fica distribuída entre os núcleos da CPU. Na leitura e gravação de chunks, o pool de E/S (`chunk.ioThreads`, padrão 2) faz o mesmo trabalho em disco, sem bloquear o jogo.

#### Geração distante e sincronização de LODs

O sistema de terreno distante renderiza o horizonte muito além da distância de visão normal sem sobrecarregar a memória nem corromper saves:

- **Isolamento de threads:** a geração distante utiliza instâncias separadas de geradores e um patch de isolamento no `IntCache` do Minecraft, garantindo zero corrupção de biomas no mundo real.
- **Modos de geração:**
  - **Surface:** calcula relevo, biomas e água em memória de forma ultrarrápida (~10 s para 128 chunks), sem gravar arquivos `.mca`.
  - **Features:** planta árvores e vegetação aproximadas de cada bioma em memória temporária, com alcance configurável (padrão 48 chunks) e o modo *Surface* preenchendo o horizonte além disso.
- **Sincronização em tempo real:** quando o jogador se aproxima e o chunk real carrega, os dados reais substituem permanentemente a aproximação do *Features*. Construções, quebras de bloco e alterações no terreno são detectadas e atualizam a malha do LOD automaticamente ao descarregar o chunk ou após breves pausas de edição.
- **Oclusão de LODs (*Occlusion Culling*):** setores do LOD completamente escondidos atrás de montanhas ou construções sólidas do terreno real deixam de ser desenhados pela GPU (opção *"Ocultar terreno tapado"*), respeitando transparências como vidros, água e folhagens. O envio de malhas é limitado a 1 MB por frame.

#### Luz colorida em cascata (Block Light Volume)

A propagação da luz de blocos emissores (tochas, redstone, lava e blocos de mods) foi otimizada para evitar engasgos em movimentação rápida:

- **Leitura dividida entre frames:** a varredura de blocos roda em fatias de tempo (máximo ~1 ms por quadro).
- **Volume em dupla resolução:** até 32 blocos da câmera, a luz é calculada em grade fina bloco a bloco (1×1). Além dessa distância, um volume secundário com células de 2 blocos reduz o consumo de memória de ~100 MB para apenas ~22 MB no alcance máximo (64 blocks), com transição suave no shader.

#### Menu de vídeo e opções nativas

O menu de opções de vídeo vanilla foi substituído por uma interface moderna com 5 abas (*Geral*, *Desempenho*, *Terreno distante*, *Shaders* e *Avançado*):

- **Travamento de segurança:** opções legadas incompatíveis da 1.5.2 (*Advanced OpenGL* e *3D Anaglyph*) são travadas em desligado e ocultadas, inclusive contra edições manuais no `options.txt`.
- **Configurações do Photon:** controle de perfis de qualidade, parâmetros de sombras, iluminação, nuvens volumétricas, turbidez/ondas da água e pós-processamento, com recompilação acionada apenas ao clicar em Aplicar ou Concluído.
- **Diagnóstico no F3:** exibição de métricas de tempo da GPU por passe de renderização e monitoramento de tempos de CPU, pior quadro, server tick e pausas de GC (sem impacto quando o F3 está fechado).

#### Incompatibilidades

**Não é compatível com OptiFine nem com FPS Plus.** Ambos substituem o mesmo pipeline de renderização de terreno e de chunks que o Hyperion reescreve. Usar mais de um deles junto causa conflitos de patches no bytecode, falhas no carregamento ou renderização incorreta. Remova esses mods da sua instância antes de usar o Hyperion.

### Novidades da 2.1.0

#### Novo

- **Luz dinâmica na mão.** Segurar tocha, lava, glowstone e outras fontes de luz ilumina o ambiente ao redor. Funciona com shaders (luz colorida) e sem shaders (luz vanilla). Blocos de mods que emitem luz também são reconhecidos. Uma luz fraca na mão não sobrescreve a cor de uma luz colocada mais forte.
- **Nova opção no menu, "Luz dinâmica na mão":** Desligada, Só jogador (padrão) ou Todas as entidades.
- **Modo de diagnóstico da água (F7, modo 8).** Mostra Fresnel, espessura e luz do céu da água; magenta indica NaN. Apenas ferramenta de depuração.
- Limitações: a luz atravessa paredes, e entidades e a mão em primeira pessoa ficam sem luz dinâmica quando os shaders estão desligados.

#### Correções

- **Estouro branco e bloom em pixels claros (cerca, arenito, grade).** Blocos sem luz própria eram tratados como emissivos. Agora só emitem luz os blocos que realmente emitem, incluindo luminárias de mods. A luz da mão também ganhou um teto para não estourar.
- **"Tocha fantasma".** Ao quebrar uma tocha, ficava um resquício de brilho amarelado no chão, por um erro na propagação de luz do LightOptimizer. Áreas já salvas com esse resquício só se limpam colocando e quebrando uma tocha no mesmo lugar.
- **Luz quadriculada 1×1 na superfície da água.** A água agora tem iluminação suave por vértice (média dos 4 cantos, sem contar blocos opacos), e o G-buffer da água guarda a luz de bloco com mais precisão.
- **LODs pretos vistos através da água.** A espessura era calculada até o LOD, que podia estar a centenas de blocos, e a absorção zerava a cor. Agora a espessura é limitada pela face de saída da água.
- **Pontos pretos nas bordas das ondulações da água vertical.** Faixas sem face de saída válida geravam espessura gigante. Nas faces laterais, espessura acima de 6 blocos agora vira 1,5. A inclinação das ondas laterais tem limite de cerca de 31° e a normal nunca vira para longe da câmera. Resultados NaN ou infinitos mostram o fundo em vez de preto.
  - Efeito colateral: uma parede lateral de água realmente espessa (mais de 6 blocos) fica com aparência de lâmina fina.

#### Pontos de atenção

- **Chunks já carregados:** a correção da água só aparece nos chunks reconstruídos. Ao reentrar no mundo, tudo vem corrigido.
- **Blocos de mods que gravam normais próprias:** se um mod gravar normais próprias no passe fallback, o bloco volta à heurística antiga de emissão.
- **Validação:** todos os shaders passaram no glslang (44 de 44) e o `./gradlew build` passou. As correções não foram testadas no jogo pelo autor.
- Os pontos pretos da água vertical foram corrigidos pelo efeito, não pela origem; não se confirmou por que algumas faixas ficam sem face de saída.

### Requisitos

- Minecraft 1.5.2 com **Forge 7.8.1.738**.
- GPU com suporte a OpenGL 3.3 ou superior (OpenGL 4.3+ recomendado para VAO+MDI completo).
- **Java 8** (recomendado para Forge 1.5.2 e para as flags de JVM abaixo; garanta que a instância não esteja rodando no Java 6/7).
- **LWJGL 2 atualizado (Altamente Recomendado):** Em launchers modernos como Prism Launcher ou MultiMC, atualize o componente **LWJGL 2** da instância para a versão mais recente disponível (ex: `2.9.4-nightly`) para garantir estabilidade no contexto OpenGL 4.3+ e evitar problemas de janela/input.

#### Memória e argumentos de JVM recomendados

Para reduzir stutters causados pelo coletor de lixo (GC) ao carregar chunks rapidamente com shaders e LODs ativos, configure a alocação de memória no launcher conforme abaixo e adicione estes argumentos de JVM:

- **Memória mínima (`-Xms`):** `2048 MiB`
- **Memória máxima (`-Xmx`):** `4096 MiB`
- **Argumentos de JVM:**

```bash
-Djava.security.properties=java.security -Djava.util.Arrays.useLegacyMergeSort=true -XX:+UnlockExperimentalVMOptions -XX:+UseG1GC -XX:G1NewSizePercent=20 -XX:G1ReservePercent=20 -XX:MaxGCPauseMillis=25 -XX:G1HeapRegionSize=32M -XX:+AggressiveOpts -XX:+OptimizeStringConcat
```

### Instalação

1. Crie uma instância do Minecraft 1.5.2 com **Forge 7.8.1.738** e **Java 8** (recomendado: Prism Launcher / MultiMC).
2. Na aba *Versão* (ou *Version*) da instância, selecione o **LWJGL 2** e atualize para a versão mais recente (`2.9.4-nightly`).
3. Configure a memória para **2048 MiB (mínimo) / 4096 MiB (máximo)** e cole os argumentos de JVM recomendados.
4. Remova o **OptiFine** ou **FPS Plus**, caso estejam instalados.
5. Baixe o `hyperion152-2.1.0-mc1.5.2.jar` na página de [Releases](../../releases).
6. Coloque o arquivo na pasta **`coremods`** da sua instância (não na pasta `mods`).
7. Inicie o jogo — os shaders e LODs já vêm prontos para uso!

### Comandos

- `/hyperion stats`: estatísticas de desempenho, geração e telemetria de LODs/chunks.
- `/hyperion toggle <cpu|fastmath|ai|chunk|gl|lod>`: liga ou desliga um módulo em tempo de execução.
- `/hyperion debug`: informações detalhadas de depuração da pipeline.

### Compilação

```bash
./gradlew build
```

O jar compilado é gerado em `build/libs/`.

### Estrutura

- `src/main/java/com/hyperion/asm/`: patches de bytecode (ASM) sobre as classes do Minecraft.
- `src/main/java/com/hyperion/render/`: renderizador de terreno próprio, G-buffers, pipeline de LODs, oclusão e GL.
- `src/main/java/com/hyperion/gui/`: interface do menu de vídeo e componentes de configuração.
- `src/main/java/com/hyperion/core/`: inicialização, comandos, zoom e telemetria de CPU/GPU.
- `src/main/resources/hyperion/shaders/`: shaders GLSL (passes de terreno, água, composite, pós-processamento e LODs).

### Licença

O código do Hyperion152 é licenciado sob MIT. Veja [LICENSE](LICENSE).

#### Créditos: Photon Shaders

Os shaders e os dados em `src/main/resources/hyperion/photon/` e os arquivos `ph_*.glsl` são portados do [Photon Shaders](https://github.com/sixthsurge/photon), de Benjamin Stott ("SixthSurge") e contribuidores. Essas partes seguem a [Photon Shaders License](src/main/resources/hyperion/photon/LICENSE.txt), não o MIT. Em resumo: não podem ser redistribuídas em plataformas que paguem o criador (como Modrinth e CurseForge) nem vendidas sem permissão escrita do autor.
