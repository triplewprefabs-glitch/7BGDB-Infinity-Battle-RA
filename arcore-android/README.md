# ENERGY OPS · ARCore Android nativo

Projeto Android isolado dos protótipos WebXR. Não altera `index.html`, os modos Treino/Fuzileiro Espacial nem as versões HTML v39–v62.

## Versão 0.3.0 — diagnóstico nativo de tracking

A Activity inicial agora é `ArCoreDiagnosticActivity`. A implementação anterior `MainActivity.kt` foi preservada como referência da versão 0.1.

A versão 0.2:
- mostra a imagem da câmera com renderização OpenGL ES;
- inicia uma sessão ARCore nativa;
- lê a pose da câmera diretamente de `Frame.camera.pose`;
- informa TRACKING, PAUSED e o motivo de falha do tracking;
- exibe posição, quaternion, FPS e delta de posição/rotação;
- separa deslocamento líquido desde a primeira pose válida do caminho filtrado (só aceita deslocamentos de pelo menos 2 cm desde a última pose contabilizada);
- registra perdas consecutivas de tracking, maior sequência de perdas e última causa de estado PAUSED;
- zera a comparação entre frames ao perder tracking, evitando somar saltos entre sessões de tracking;
- processa as imagens localmente no aparelho; não grava nem transmite vídeo;
- ainda não faz calibração por imagem, comunicação entre celulares, avatares ou combate.

## Abrir e compilar

1. Baixe ou clone este repositório.
2. Abra a pasta `arcore-android` no Android Studio.
3. Use JDK 17 e instale Android SDK Platform 35.
4. Aguarde a sincronização Gradle.
5. Conecte um Android compatível com ARCore, habilite depuração USB e execute o app.

Dependências: ARCore SDK `1.45.0`, Android Gradle Plugin `8.7.3`, Kotlin `2.0.21`.

No aparelho:
- instale/atualize Google Play Services for AR;
- conceda permissão de câmera;
- teste em ambiente bem iluminado, com paredes e objetos texturizados.

## Teste obrigatório antes do multiplayer

Faça primeiro em um aparelho:
1. Abra o app e aguarde `TRACKING · pose atualizada`.
2. Mova o celular lentamente para os lados e para frente/trás.
3. Gire 90°, 180° e 360°, sem apontar novamente para qualquer marcador.
4. Observe se a imagem da câmera continua visível e se o estado permanece TRACKING.
5. Veja se posição e quaternion continuam mudando suavemente, sem saltos grandes.
6. Repita em ambiente com poucos detalhes e pouca luz.
7. Copie o diagnóstico completo ou envie uma captura de tela.

Depois repita o mesmo teste no segundo aparelho. Envie os diagnósticos dos dois separadamente.

## Como interpretar o diagnóstico 0.3

- **Deslocamento líquido:** distância entre a primeira pose TRACKING e a pose atual; parado, deve permanecer próximo de zero, embora deriva do mapa possa fazê-lo crescer.
- **Caminho filtrado:** soma deslocamentos de pelo menos 2 cm desde a última pose contabilizada; reduz a soma do ruído por frame, mas não é uma medição certificada de distância física.
- **Perda atual/máxima:** quantidade de frames consecutivos sem TRACKING e maior sequência observada.
- **Última causa PAUSED:** motivo informado pelo ARCore na última perda.

## Próximas fases

**0.4 — calibração espacial:** adicionar uma imagem de referência ARCore (Augmented Images), criar uma âncora local quando a imagem for reconhecida e preservar o tracking visual-inercial ao perder a imagem.

**0.4 — alinhamento multiplayer:** definir e validar a transformação entre o mundo ARCore de cada celular e um referencial comum. A pose de um aparelho nunca deve ser comparada diretamente com coordenadas locais do outro.

**0.5 — avatares e combate:** compartilhar poses e estado de tracking; renderizar avatares em 360°; bloquear tiros/dano quando a pose estiver antiga ou sem tracking confiável.

Importante: ARCore mantém o tracking local, mas dois aparelhos não compartilham automaticamente o mesmo sistema de coordenadas. Para sincronização robusta será necessário estabelecer um referencial comum e corrigir deriva. A perda de visão da imagem de calibração, por si só, não deve encerrar o tracking local.
