# ENERGY OPS ARCore 0.9.0

## Mudança da versão 0.9.0 — seleção de câmera com maior resolução

Os diagnósticos 0.8 mostraram imagem de câmera 640x480, textura 1920x1080 e falhas predominantes `INSUFFICIENT_FEATURES`. A versão 0.9 consulta as configurações de câmera suportadas pelo aparelho e seleciona a maior resolução de imagem entre as configurações cuja faixa de FPS termina em 30 FPS. Se o aparelho não oferecer nenhuma configuração desse grupo, usa a maior resolução entre as configurações disponíveis.

O diagnóstico exibe a configuração selecionada e até seis opções suportadas, com resolução e faixa de FPS. Mantém foco AUTO, filtros de pose, limites de salto e recuperação da 0.8. Não altera o protocolo multiplayer.

**Objetivo do teste:** verificar se a maior resolução de imagem reduz perdas por falta de pontos visuais sem sacrificar a estabilidade de processamento. O FPS exibido pela interface é o FPS de renderização; a faixa de FPS da câmera é mostrada separadamente.

# ENERGY OPS · ARCore Android nativo

Projeto Android isolado dos protótipos WebXR. Não altera `index.html`, os modos Treino/Fuzileiro Espacial nem as versões HTML.

## Versão 0.8.0 — diagnóstico de falhas e câmera

A versão 0.8 amplia a instrumentação sem alterar os filtros de pose ou a estratégia de recuperação:

- conta frames e episódios por causa de falha: `INSUFFICIENT_FEATURES`, `INSUFFICIENT_LIGHT`, `EXCESSIVE_MOTION`, `BAD_STATE`, `NONE` e `OUTRA`;
- identifica a causa mais frequente por episódios, separadamente do volume de frames;
- conta transições de estado e exibe a última transição;
- registra resolução da imagem, resolução da textura, faixa de FPS selecionada e foco AUTO;
- configura explicitamente `Config.FocusMode.AUTO` para tornar o modo de foco conhecido durante o teste;
- mantém os filtros, segmentação de tracking, métricas IMU e rejeição de saltos da versão 0.7.

**Importante:** as causas são as razões reportadas pelo próprio ARCore enquanto a câmera está em PAUSED. `NONE` pode aparecer em alguns estados e não deve ser interpretado isoladamente como ausência de falha. Os contadores de frames medem duração; os contadores de episódios medem quantas interrupções/razões distintas foram observadas.

## Versão 0.7.0 — segmentos de tracking isolados

- ao ocorrer uma interrupção de tracking, encerra o segmento atual e zera deslocamento líquido e caminho aceito;
- ao recuperar o tracking, cria uma nova baseline e inicia outro segmento;
- relocalizações controladas também iniciam um novo segmento;
- exibe separadamente a pose bruta da câmera e a última pose que passou pelos filtros;
- limita coordenadas absolutas aceitas a 100 m;
- informa segmentos, interrupções e duração das perdas;
- preserva leitura de acelerômetro/giroscópio e supressão de deriva em repouso.

Zerar métricas ao perder tracking evita misturar referenciais, mas não recupera a posição real perdida.

## Versão 0.6.0 — diagnóstico IMU

- lê acelerômetro e giroscópio localmente;
- classifica IMÓVEL, MOVIMENTO, ESTABILIZANDO ou INCONCLUSIVO;
- durante IMÓVEL, mantém a baseline ARCore atualizada, mas não soma deltas ao movimento;
- registra frames e metros suprimidos.

**Limitação:** um movimento retilíneo muito lento pode ser confundido com repouso. Os limiares são experimentais.

## Abrir e compilar

1. Abra `arcore-android` no Android Studio.
2. Use JDK 17 e Android SDK Platform 35.
3. Conecte um Android compatível com ARCore, habilite depuração USB e execute.
4. Instale/atualize Google Play Services for AR e conceda permissão de câmera.
5. Teste em ambiente bem iluminado, com paredes e objetos texturizados.

Dependências: ARCore SDK `1.45.0`, Android Gradle Plugin `8.7.3`, Kotlin `2.0.21`.

## Teste da versão 0.8

Faça um único ciclo contínuo, sem marcador:
1. Repouso por 30 segundos, apontando para uma cena com detalhes.
2. Caminhada lenta em linha reta por 5–10 metros.
3. Giro lento de 360°, sem apontar para paredes vazias.
4. Caminhe, pare e volte a caminhar.
5. Se PAUSED, aguarde a recuperação e continue até completar o ciclo.

Envie o diagnóstico completo. Dê atenção especial à linha `FALHAS/EPISÓDIOS`, à linha `FALHAS/FRAMES`, à causa mais frequente e à configuração da câmera.

## Como interpretar

- **Pose bruta ARCore:** leitura atual da câmera, mesmo que anômala.
- **Última pose aceita:** última pose validada; pode estar antiga após perda.
- **Deslocamento/caminho aceito:** métricas somente do segmento atual.
- **Segmentos/interrupções:** baselines aceitas e episódios de perda.
- **Falhas/frames:** frequência/duração reportada por causa.
- **Falhas/episódios:** quantidade de interrupções atribuídas a cada causa.
- **Transições:** mudanças entre TRACKING, PAUSED e STOPPED.
- **Câmera:** resoluções, faixa de FPS selecionada e foco configurado.
- **Sensores/deriva suprimida:** métricas experimentais IMU.

A câmera e as imagens são processadas localmente pelo ARCore. Nenhum vídeo ou quadro é transmitido.

## Próxima fase

Somente depois de obter tracking estável durante movimento será retomado o trabalho de referência espacial compartilhada entre aparelhos. Coordenadas locais de dois celulares não são comparáveis diretamente.


## Versão 0.10.0 — preservação de movimento lento

A versão 0.10 mantém a 0.9 como referência e altera somente a filtragem de pose:

- a classificação IMU "IMÓVEL" deixa de descartar todo deslocamento visual;
- somente deslocamentos abaixo de 8 mm por frame, com rotação abaixo de 0,35°, são contabilizados como deriva suprimida;
- deslocamentos maiores continuam sendo aceitos mesmo quando a aceleração está baixa, evitando apagar caminhada em velocidade constante;
- adiciona `CAMERA_UNAVAILABLE` como causa de falha separada nos contadores.

**Limite importante:** quando o ARCore fica em PAUSED, a pose não é confiável. A versão 0.10 continua sem inventar o caminho percorrido durante a perda; ao recuperar o tracking, cria uma nova baseline e não transforma a relocalização em movimento do jogador.

## Teste da versão 0.10

Repita o ciclo da 0.9 e acrescente: caminhe lentamente em linha reta segurando o aparelho o mais estável possível, pare por 30 segundos e compare "DESLOCAMENTO LÍQUIDO", "CAMINHO ACEITO" e "DERIVA SUPRIMIDA". A caminhada não deve desaparecer apenas porque os sensores classificaram o aparelho como imóvel.


## Correção de diagnóstico 0.10 — pose bruta indisponível

A pose bruta e o quaternion só são exibidos como números quando o estado é `TRACKING` e a pose passa pela validação. Em `PAUSED` ou `STOPPED`, a tela mostra `N/D` para evitar que valores sem significado espacial sejam confundidos com movimento real. A última pose aceita continua visível separadamente como referência histórica; ela não deve ser interpretada como posição atual durante uma interrupção.

Os testes recentes mostraram que a maior parte do tempo foi passada sem tracking: em repouso, 379 de 2.241 frames; na caminhada, 1.186 de 4.207; no giro, 3.487 de 7.937. As causas predominantes foram `INSUFFICIENT_FEATURES` e `INSUFFICIENT_LIGHT`. A versão não tenta reconstruir deslocamento enquanto o ARCore está PAUSED, pois isso exigiria inventar uma trajetória sem observações confiáveis.
