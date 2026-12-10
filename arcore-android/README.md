# ENERGY OPS · ARCore Android nativo

Projeto Android isolado dos protótipos WebXR. Não altera `index.html`, os modos Treino/Fuzileiro Espacial nem as versões HTML.

## Versão 0.7.0 — segmentos de tracking isolados

A versão 0.7 corrige a interpretação das métricas quando o ARCore perde e recupera o tracking.

- ao ocorrer uma interrupção de tracking, encerra o segmento atual e zera deslocamento líquido e caminho aceito; métricas de antes e depois da interrupção nunca são somadas;
- ao recuperar o tracking, cria uma nova baseline e inicia outro segmento;
- relocalizações controladas também iniciam um novo segmento;
- exibe separadamente a pose bruta da câmera e a última pose que passou pelos filtros;
- reduz o limite de coordenadas absolutas aceitas para 100 m, rejeitando origens/poses extremas;
- informa quantidade de segmentos, interrupções e duração máxima/última das perdas;
- preserva leitura de acelerômetro/giroscópio e supressão de deriva em repouso da versão 0.6.

**Atenção:** zerar métricas ao perder tracking evita misturar referenciais, mas não recupera a posição real perdida. Depois de cada interrupção, o deslocamento mostrado é somente do novo segmento. A pose bruta pode divergir muito da última pose aceita.

## Versão 0.6.0 — diagnóstico IMU e supressão de deriva em repouso

- lê acelerômetro e giroscópio localmente;
- classifica IMÓVEL, MOVIMENTO, ESTABILIZANDO ou INCONCLUSIVO;
- durante IMÓVEL, mantém a baseline ARCore atualizada, mas não soma deltas ao movimento do jogador;
- registra separadamente frames e metros suprimidos;
- usa limite de salto mais restritivo, dependente do intervalo entre frames;
- mostra estado e idade dos sensores, deriva suprimida e deltas extremos.

**Limitação:** IMU não prova repouso em todas as situações. Um movimento retilíneo muito lento e quase constante pode produzir pouca aceleração e ser confundido com repouso. Os limiares são experimentais.

## Versão 0.5.0 — recuperação segura de pose

- preserva a última pose aceita enquanto rejeita saltos;
- valida posição e quaternion;
- exige 5 frames consecutivos estáveis para aceitar nova localização após salto;
- registra relocalização como novo segmento;
- informa saltos rejeitados, relocalizações, poses inválidas e duração da última perda de tracking.

## Versão 0.4.0 — rejeição de saltos

- sessão ARCore nativa, câmera OpenGL ES e pose de `Frame.camera.pose`;
- estado TRACKING/PAUSED, posição, quaternion, FPS e delta;
- rejeição de saltos acima do limite de velocidade plausível.

## Abrir e compilar

1. Abra a pasta `arcore-android` no Android Studio.
2. Use JDK 17 e Android SDK Platform 35.
3. Conecte um Android compatível com ARCore, habilite depuração USB e execute.
4. Instale/atualize Google Play Services for AR e conceda permissão de câmera.
5. Teste em ambiente bem iluminado, com paredes e objetos texturizados.

Dependências: ARCore SDK `1.45.0`, Android Gradle Plugin `8.7.3`, Kotlin `2.0.21`.

## Teste obrigatório da versão 0.7

Em cada celular, faça:
1. Repouso por 30 segundos.
2. Caminhada lenta em linha reta por 5–10 metros.
3. Giro de 360° sem marcador.
4. Caminhe, pare e volte a caminhar.
5. Se o tracking interromper, aguarde recuperar e observe o novo segmento.

Envie os diagnósticos completos. Compare as métricas de movimento apenas dentro do mesmo segmento; não some segmentos diferentes.

## Como interpretar

- **Pose bruta ARCore:** leitura atual fornecida pela câmera, ainda que seja uma anomalia.
- **Última pose aceita:** última pose que passou pelas validações; pode ser antiga após perda de tracking.
- **Deslocamento líquido/caminho aceito:** métricas apenas do segmento atual.
- **Segmentos/interrupções:** baselines aceitas e interrupções do tracking.
- **Última/máxima duração sem tracking:** duração em milissegundos da perda mais recente e da maior.
- **Sensores/deriva suprimida:** métricas experimentais herdadas da 0.6.
- **Saltos/poses inválidas/deltas extremos:** leituras rejeitadas ou anômalas.

## Próxima fase

A etapa seguinte será estabelecer uma referência espacial compartilhada entre aparelhos, usando imagem/âncora ARCore, e testar a estabilidade da transformação local de cada aparelho. Coordenadas locais de dois celulares não são comparáveis diretamente. A perda da imagem de calibração deve permitir continuar o tracking local, mas deriva acumulada ainda precisa ser medida e corrigida.
