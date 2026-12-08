# Hyperion152

Mod de desempenho e visual para Minecraft 1.5.2 (Forge 7.8.1.738). Reescreve o pipeline de CPU, chunks e renderização, e adiciona shaders no estilo Photon e LODs de longa distância no estilo Distant Horizons.

## Recursos

- **Renderização de chunks** com regiões, VAO e multi-draw indirect. Os subchunks são agrupados em regiões, e cada região vira um buffer de GPU, o que reduz muito as chamadas de desenho por frame.
- **Renderização assíncrona de chunks:** a geração das malhas é feita em threads de fundo, e a thread principal só envia o resultado para a GPU.
- **Carregamento assíncrono de chunks:** leitura e gravação em disco rodam em threads separadas, e há pré-carregamento de chunks à frente do jogador.
- **Culling** de cavernas, frustum por região e de entidades.
- **Iluminação** pré-calculada na malha, com luz de blocos em volume 3D.
- **Shaders** com céu, nuvens, névoa, bloom, TAA, exposição automática, sombras e água.
- **LODs** de longa distância, com cache em disco por mundo.
- **Zoom** segurando `Z` (configurável em Controles). O scroll ajusta o nível.

### Renderização assíncrona de chunks

Quando um subchunk muda (bloco colocado, quebrado ou iluminação atualizada), o pipeline funciona assim:

1. A thread principal copia um snapshot do subchunk e de seus vizinhos. A cópia é feita uma vez, e os buffers são reciclados por um pool.
2. O snapshot entra em uma fila e é processado por um pool de threads de malha (`render.meshingThreads`, padrão 2).
3. Cada resultado recebe um número de versão. Se o subchunk mudou de novo enquanto a malha era calculada, a versão antiga é descartada, então nunca aparece uma malha desatualizada.
4. A thread principal recolhe as malhas prontas e envia para a GPU. Só ela faz chamadas OpenGL, então não há acesso concorrente ao contexto.

O resultado é que a construção das malhas não trava o frame, e a carga de trabalho fica distribuída entre os núcleos da CPU. Na leitura e gravação de chunks, o pool de E/S (`chunk.ioThreads`, padrão 2) faz o mesmo trabalho em disco, sem bloquear o jogo.

Os valores podem ser ajustados no arquivo de configuração do mod (faixa 1 a 8). Mais threads ajudam em CPUs com muitos núcleos, mas aumentam o uso de memória e podem competir com o próprio Minecraft em máquinas mais fracas.

### Incompatibilidades

**Não é compatível com OptiFine nem com FPS Plus.** Ambos substituem o mesmo pipeline de renderização de terreno e de chunks que o Hyperion reescreve. Usar mais de um deles junto causa conflitos de patches no bytecode, falhas no carregamento ou renderização incorreta. Remova esses mods da pasta `mods` antes de usar o Hyperion.

## Requisitos

- Minecraft 1.5.2 com Forge 7.8.1.738.
- GPU com OpenGL 3.3 ou superior (4.3+ recomendado).

## Instalação

1. Baixe o `hyperion152-<versão>-mc1.5.2.jar` na página de releases.
2. Coloque o arquivo na pasta `coremods` da instância.
3. Inicie o jogo.

## Comandos

- `/hyperion stats`: estatísticas de desempenho.
- `/hyperion toggle <cpu|fastmath|ai|chunk|gl|lod>`: liga ou desliga um módulo.
- `/hyperion debug`: informações de depuração.

## Compilação

```bash
./gradlew build
```

O jar sai em `build/libs/`.

## Estrutura

- `src/main/java/com/hyperion/asm/`: patches de bytecode (ASM) sobre as classes do Minecraft.
- `src/main/java/com/hyperion/render/`: renderizador de terreno, LODs e GL.
- `src/main/java/com/hyperion/core/`: inicialização, comandos e zoom.
- `src/main/resources/hyperion/shaders/`: shaders GLSL.

## Licença

O código do Hyperion152 é MIT. Veja [LICENSE](LICENSE).

### Créditos: Photon Shaders

Os shaders e os dados em `src/main/resources/hyperion/photon/` e os arquivos `ph_*.glsl` são portados do [Photon Shaders](https://github.com/sixthsurge/photon), de Benjamin Stott ("SixthSurge") e contribuidores. Essas partes seguem a [Photon Shaders License](src/main/resources/hyperion/photon/LICENSE.txt), não o MIT. Em resumo: não podem ser redistribuídas em plataformas que paguem o criador (como Modrinth e CurseForge) nem vendidas sem permissão escrita do autor.
