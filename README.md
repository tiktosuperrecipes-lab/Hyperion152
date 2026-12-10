# Hyperion152

Mod de desempenho e visual para Minecraft 1.5.2 (Forge 7.8.1.738). Reescreve o pipeline de CPU, chunks e renderização em OpenGL 4.3+, adiciona shaders no estilo Photon, iluminação colorida em cascata, novo menu de configurações estilo Sodium e sistema de LODs de longa distância no estilo Distant Horizons com geração procedural em segundo plano.

## Recursos

- **Renderização moderna de chunks:** agrupamento de subchunks em regiões, buffers de GPU gerenciados via VAO e Multi-Draw Indirect (MDI), reduzindo drasticamente as chamadas de desenho (*draw calls*) por frame.
- **Renderização assíncrona de chunks:** a geração das malhas roda em um pool de threads de fundo, e a thread principal apenas envia o resultado compilado para a GPU.
- **Carregamento assíncrono de chunks:** leitura e gravação em disco em threads separadas, com pré-carregamento de chunks à frente do jogador.
- **Culling avançado:** culling de cavernas, frustum por região, oclusão conservadora de LODs e culling de entidades e partículas.
- **Luz de blocos dinâmica e colorida:** volume 3D em cascata de dupla resolução com alcance configurável (8 a 64 blocos) e varredura fatiada no tempo (*time-sliced*).
- **Shaders Photon embutidos:** iluminação global aproximada (GTAO), nuvens volumétricas, atmosfera física, névoa, bloom, TAA, exposição automática, reflexos/refração de água (SSR) e sombras com penumbra suave.
- **Sombras em entidades:** mobs e entidades projetam sombras direcionais reais no chão, com correção de *shadow bias* para modelos grandes e remoção automática da sombra circular vanilla quando os shaders estão ativos.
- **LODs com geração distante:** horizontes até 128+ chunks em segundo plano (modos *Surface* e *Features*) com sincronização em tempo real das alterações do jogador e cache leve em disco (`.hlod`).
- **Menu de configurações estilo Sodium:** tela de vídeo totalmente reescrita com 5 abas, rolagem, descrições detalhadas e controle de parâmetros do Photon via injeção de `#define`.
- **Zoom:** segurando `Z` (configurável em Controles), ajustável pelo scroll do mouse.

---

### Renderização assíncrona de chunks

Quando um subchunk muda (bloco colocado, quebrado ou iluminação atualizada), o pipeline funciona assim:

1. A thread principal copia um snapshot do subchunk e de seus vizinhos. A cópia é feita uma vez, e os buffers são reciclados por um pool.
2. O snapshot entra em uma fila e é processado por um pool de threads de malha (`render.meshingThreads`, padrão 2).
3. Cada resultado recebe um número de versão. Se o subchunk mudou de novo enquanto a malha era calculada, a versão antiga é descartada, então nunca aparece uma malha desatualizada.
4. A thread principal recolhe as malhas prontas e envia para a GPU em lotes agrupados por região, com limite de tempo e envio para evitar picos de frametime. Só ela faz chamadas OpenGL, então não há acesso concorrente ao contexto.

O resultado é que a construção das malhas não trava o frame, e a carga de trabalho fica distribuída entre os núcleos da CPU. Na leitura e gravação de chunks, o pool de E/S (`chunk.ioThreads`, padrão 2) faz o mesmo trabalho em disco, sem bloquear o jogo.

---

### Geração distante e sincronização de LODs

O sistema de terreno distante renderiza o horizonte muito além da distância de visão normal sem sobrecarregar a memória nem corromper saves:

- **Isolamento de threads:** a geração distante utiliza instâncias separadas de geradores e um patch de isolamento no `IntCache` do Minecraft, garantindo zero corrupção de biomas no mundo real.
- **Modos de geração:**
  - **Surface:** calcula relevo, biomas e água em memória de forma ultrarrápida (~10 s para 128 chunks), sem gravar arquivos `.mca`.
  - **Features:** planta árvores e vegetação aproximadas de cada bioma em memória temporária, com alcance configurável (padrão 48 chunks) e o modo *Surface* preenchendo o horizonte além disso.
- **Sincronização em tempo real:** quando o jogador se aproxima e o chunk real carrega, os dados reais substituem permanentemente a aproximação do *Features*. Construções, quebras de bloco e alterações no terreno são detectadas e atualizam a malha do LOD automaticamente ao descarregar o chunk ou após breves pausas de edição.
- **Oclusão de LODs (*Occlusion Culling*):** setores do LOD completamente escondidos atrás de montanhas ou construções sólidas do terreno real deixam de ser desenhados pela GPU (opção *"Ocultar terreno tapado"*), respeitando transparências como vidros, água e folhagens. O envio de malhas é limitado a 1 MB por frame.

---

### Luz colorida em cascata (Block Light Volume)

A propagação da luz de blocos emissores (tochas, redstone, lava e blocos de mods) foi otimizada para evitar engasgos em movimentação rápida:

- **Leitura dividida entre frames:** a varredura de blocos roda em fatias de tempo (máximo ~1 ms por quadro).
- **Volume em dupla resolução:** até 32 blocos da câmera, a luz é calculada em grade fina bloco a bloco (1×1). Além dessa distância, um volume secundário com células de 2 blocos reduz o consumo de memória de ~100 MB para apenas ~22 MB no alcance máximo (64 blocos), com transição suave no shader.

---

### Menu de vídeo e opções nativas

O menu de opções de vídeo vanilla foi substituído por uma interface moderna com 5 abas (*Geral*, *Desempenho*, *Terreno distante*, *Shaders* e *Avançado*):

- **Travamento de segurança:** opções legadas incompatíveis da 1.5.2 (*Advanced OpenGL* e *3D Anaglyph*) são travadas em desligado e ocultadas, inclusive contra edições manuais no `options.txt`.
- **Configurações do Photon:** controle de perfis de qualidade, parâmetros de sombras, iluminação, nuvens volumétricas, turbidez/ondas da água e pós-processamento, com recompilação acionada apenas ao clicar em Aplicar ou Concluído.
- **Diagnóstico no F3:** exibição de métricas de tempo da GPU por passe de renderização e monitoramento de tempos de CPU, pior quadro, server tick e pausas de GC (sem impacto quando o F3 está fechado).

---

### Incompatibilidades

**Não é compatível com OptiFine nem com FPS Plus.** Ambos substituem o mesmo pipeline de renderização de terreno e de chunks que o Hyperion reescreve. Usar mais de um deles junto causa conflitos de patches no bytecode, falhas no carregamento ou renderização incorreta. Remova esses mods da pasta `mods` antes de usar o Hyperion.

## Requisitos

- Minecraft 1.5.2 com Forge 7.8.1.738.
- GPU com suporte a OpenGL 3.3 ou superior (OpenGL 4.3+ recomendado para VAO+MDI completo).
- Java 8 ou superior.

### Argumentos de JVM recomendados

Para reduzir stutters causados pelo coletor de lixo (GC) ao carregar chunks rapidamente com shaders e LODs ativos, recomenda-se alocar entre 3 GB e 4 GB de RAM e utilizar o coletor G1GC:

```bash
-Xms3G -Xmx4G -XX:+UseG1GC -XX:MaxGCPauseMillis=20 -XX:InitiatingHeapOccupancyPercent=45 -XX:G1ReservePercent=15
```

## Instalação

1. Baixe o `hyperion152-<versão>-mc1.5.2.jar` na página de releases.
2. Coloque o arquivo na pasta `coremods` da sua instância.
3. Inicie o jogo.

## Comandos

- `/hyperion stats`: estatísticas de desempenho, geração e telemetria de LODs/chunks.
- `/hyperion toggle <cpu|fastmath|ai|chunk|gl|lod>`: liga ou desliga um módulo em tempo de execução.
- `/hyperion debug`: informações detalhadas de depuração da pipeline.

## Compilação

```bash
./gradlew build
```

O jar compilado é gerado em `build/libs/`.

## Estrutura

- `src/main/java/com/hyperion/asm/`: patches de bytecode (ASM) sobre as classes do Minecraft.
- `src/main/java/com/hyperion/render/`: renderizador moderno de terreno, G-buffers, pipeline de LODs, oclusão e GL.
- `src/main/java/com/hyperion/gui/`: interface do menu de vídeo e componentes de configuração.
- `src/main/java/com/hyperion/core/`: inicialização, comandos, zoom e telemetria de CPU/GPU.
- `src/main/resources/hyperion/shaders/`: shaders GLSL (passes de terreno, água, composite, pós-processamento e LODs).

## Licença

O código do Hyperion152 é licenciado sob MIT. Veja [LICENSE](LICENSE).

### Créditos: Photon Shaders

Os shaders e os dados em `src/main/resources/hyperion/photon/` e os arquivos `ph_*.glsl` são portados do [Photon Shaders](https://github.com/sixthsurge/photon), de Benjamin Stott ("SixthSurge") e contribuidores. Essas partes seguem a [Photon Shaders License](src/main/resources/hyperion/photon/LICENSE.txt), não o MIT. Em resumo: não podem ser redistribuídas em plataformas que paguem o criador (como Modrinth e CurseForge) nem vendidas sem permissão escrita do autor.
```