# ENERGY OPS · ARCore Android nativo

Projeto Android isolado dos protótipos WebXR. Não altera `index.html`, os modos Treino/Fuzileiro Espacial nem as versões HTML v39–v62.

## Versão 0.6.0 — diagnóstico IMU e supressão de deriva em repouso

A versão 0.6 acrescenta leitura local do acelerômetro e giroscópio para distinguir repouso sustentado, movimento e leituras inconclusivas.

- classifica o aparelho como **IMÓVEL** somente quando acelerômetro e giroscópio estão disponíveis, recentes e abaixo dos limiares por pelo menos 1,5 s;
- durante IMÓVEL, mantém a baseline ARCore atualizada, mas não soma pequenos deltas ao deslocamento/caminho do jogador; registra separadamente frames e metros suprimidos;
- em MOVIMENTO ou INCONCLUSIVO, continua a contabilizar poses aceitas, com limite de salto mais restritivo e dependente do intervalo entre frames;
- informa desvio da magnitude do acelerômetro em relação à gravidade, magnitude do giroscópio, idade das amostras, deriva suprimida e deltas extremos;
- se sensores estiverem ausentes ou desatualizados, não suprime a pose: o estado fica INCONCLUSIVO;
- preserva a recuperação controlada por 5 frames estáveis após saltos e a segmentação por relocalização.

**Limitação importante:** IMU não consegue provar repouso em todas as situações. Um movimento retilíneo muito lento e quase constante pode produzir pouca aceleração e ser confundido com repouso. Por isso, a métrica é experimental; os testes precisam incluir deslocamento lento contínuo. Os limiares devem ser avaliados nos dois modelos de celular.

## Versão 0.5.0 — recuperação segura de pose

- preserva a última pose aceita enquanto rejeita saltos;
- valida componentes da posição e normalização do quaternion antes de usar a pose;
- exige 5 frames consecutivos estáveis para aceitar uma nova localização após salto;
- registra a relocalização como novo segmento e zera as métricas de deslocamento/caminho desse segmento, sem somar o salto como movimento;
- informa saltos rejeitados, relocalizações, poses inválidas e duração da última perda de tracking;
- mantém métricas de deslocamento e caminho como diagnóstico local, não como medida física certificada.

## Versão 0.4.0 — rejeição de saltos de pose

A Activity inicial é `ArCoreDiagnosticActivity`. A implementação anterior `MainActivity.kt` foi preservada como referência da versão 0.1.

- mantém câmera OpenGL ES e sessão ARCore nativa;
- lê a pose diretamente de `Frame.camera.pose`;
- exibe estado TRACKING/PAUSED, posição, quaternion, FPS e delta entre frames;
- rejeita saltos de posição acima de um limite de velocidade plausível;
- reinicia a comparação entre poses após perda de tracking, sem somar a descontinuidade;
- processa imagens localmente; não grava nem transmite vídeo.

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

## Teste obrigatório da versão 0.6

Faça os testes em cada aparelho, separadamente:

1. **Repouso:** apoie o celular numa superfície firme por 30 segundos. O estado deve passar a IMÓVEL; observe deriva suprimida.
2. **Movimento lento:** segure o aparelho e caminhe em linha reta lentamente por 5–10 metros. Verifique se o estado muda para MOVIMENTO e se o deslocamento/caminho acompanha o movimento.
3. **Giro:** gire 360° lentamente, sem apontar para marcador. Observe tracking, relocalizações e saltos rejeitados.
4. **Movimento normal:** caminhe, pare, volte a caminhar e faça movimentos laterais.
5. Repita em ambiente com poucos detalhes e pouca luz, apenas para comparar a estabilidade.
6. Envie o diagnóstico completo de cada teste e de cada aparelho.

Não compare diretamente as coordenadas locais dos dois celulares nesta fase.

## Como interpretar o diagnóstico 0.6

- **Deslocamento líquido/caminho aceito:** métricas do segmento atual; não são medidas físicas certificadas.
- **Sensores:** IMÓVEL, MOVIMENTO, ESTABILIZANDO ou INCONCLUSIVO.
- **|a|-g:** diferença entre a magnitude do acelerômetro e a gravidade aproximada (m/s²).
- **gyro:** magnitude angular (rad/s).
- **Deriva suprimida:** deltas ignorados durante estado IMÓVEL; não representa distância real percorrida.
- **Saltos rejeitados/poses inválidas:** leituras que não passaram pelos filtros.
- **Relocalizações:** novas referências aceitas após 5 frames estáveis.
- **Deltas extremos:** mudanças brutas acima de 5 m entre poses consecutivas; são anomalias, não movimento plausível.
- **Perda atual/máxima:** frames consecutivos sem TRACKING e maior sequência observada.
- **Última duração sem tracking:** duração da interrupção mais recente.

## Próximas fases

**Calibração espacial:** adicionar uma imagem de referência ARCore (Augmented Images), criar uma âncora local quando reconhecida e preservar o tracking visual-inercial ao perder a imagem.

**Alinhamento multiplayer:** definir e validar a transformação entre o mundo ARCore de cada celular e um referencial comum. Coordenadas locais de aparelhos distintos nunca devem ser comparadas diretamente.

**Avatares e combate:** compartilhar poses e estado de tracking; renderizar avatares em 360°; bloquear tiros/dano quando a pose estiver antiga ou sem tracking confiável.

ARCore mantém o tracking local, mas dois aparelhos não compartilham automaticamente o mesmo sistema de coordenadas. Será necessário estabelecer um referencial comum e corrigir deriva. A perda de visão da imagem de calibração, por si só, não deve encerrar o tracking local.
