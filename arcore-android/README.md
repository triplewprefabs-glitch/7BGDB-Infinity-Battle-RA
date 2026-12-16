# ENERGY OPS ARCore 0.10.27

## Versão 0.10.27 — referência imediata da última pose bruta

Mantém a câmera 1280×720 a 30 FPS (fallback 1920×1080), foco AUTO, atualização BLOCKING, Point Cloud, filtros, tolerâncias e critérios de aceitação de pose da 0.10.26.

Corrige a interpretação do diagnóstico de continuidade espacial:
- A referência da recuperação passa a ser a última pose bruta válida em TRACKING imediatamente antes da interrupção, mesmo quando o filtro de movimento não aceitou essa pose. A referência não substitui nem modifica a última pose confiável usada pelos filtros.
- Mede separadamente a duração em PAUSED e a idade da referência (tempo entre o último quadro TRACKING válido e a primeira pose válida após a recuperação).
- O limite translacional diagnóstico passa a considerar a idade real da referência, com velocidade plausível máxima de 5 m/s e janela limitada a 500 ms. Isso evita classificar movimento ocorrido antes da pausa como salto de relocalização.
- A classificação continua sendo apenas diagnóstica; nenhum filtro, tolerância de aceitação, câmera, FPS ou lógica de movimento foi alterado.
- O registro identifica explicitamente **BASELINE_BRUTA**, não BASELINE_ACEITA, pois a primeira pose válida de recuperação é medida antes da decisão do filtro.
- A referência bruta é limpa quando o aplicativo entra em segundo plano, evitando comparar sessões distintas.

Nenhuma imagem é armazenada ou transmitida.

## Protocolo de teste 0.10.27

Na mesma sessão e no mesmo ambiente, sem minimizar o app:
1. Celular parado por 30 segundos; toque em **Copiar parado**.
2. Caminhe lentamente por 30 segundos; toque em **Copiar caminhando**.
3. Faça um giro lento de 360° por 30 segundos; toque em **Copiar 360°**.
4. Toque em **Copiar os 3 juntos** e envie o relatório completo.

Confira o cabeçalho **ARCORE 0.10.27** e principalmente:
- **RECUP ESPACIAL**: quantidade de recuperações coerentes, saltos, sem pose e sem referência.
- **RECUP RECENTES**: cada entrada mostra `pausa` e `ref` em milissegundos, além do deslocamento, limite, gyro e Point Cloud.
- **BASELINE_BRUTA**: indica que a medição usa a primeira pose válida antes do filtro, sem afirmar que foi aceita.
- Compare principalmente a caminhada: se os saltos diminuírem, parte dos saltos anteriores vinha da referência aceita estar desatualizada.

## Versão 0.10.25 — diagnóstico de duração e sequência do tracking

Mantém integralmente a câmera 1280×720 a 30 FPS (fallback 1920×1080), foco AUTO, atualização BLOCKING, Point Cloud, filtros, tolerâncias e critérios de aceitação de pose da 0.10.24.

Acrescenta diagnóstico sem interferir na decisão do ARCore:
- Histograma de duração das sequências TRACKING e PAUSED em quadros: 1, 2–3, 4–10 e mais de 10.
- Média e máximo de quadros por sequência, além das durações em milissegundos já existentes.
- Histórico circular das últimas 20 transições de estado, com tempo relativo desde o início da sessão.
- A contagem de transições e os motivos de falha por episódio/frame continuam separados.

As métricas de sequência são fechadas quando ocorre a transição seguinte; uma sequência ainda em andamento aparece nos campos de duração atual e não entra no histograma até terminar. O histórico guarda somente 20 transições para limitar memória.

## Versão 0.10.24 — classificação completa dos episódios de perda

Mantém a câmera em **1280×720 a 30 FPS** (fallback 1920×1080), foco AUTO, atualização BLOCKING, Point Cloud e todos os filtros/tolerâncias de pose da 0.10.21.

Corrige a classificação de causas: cada episódio PAUSED acumula os motivos observados em todos os seus frames e, ao recuperar TRACKING, é contabilizado uma única vez pela causa explícita mais frequente. `NONE` só é classificado quando nenhuma causa explícita aparece. O relatório também inclui a causa predominante do episódio ainda aberto. A contagem por frame continua separada. Novo campo `EP/CAUSA (PRESENÇA)` conta em quantos episódios cada motivo apareceu pelo menos uma vez; como um mesmo episódio pode conter várias causas, essa distribuição pode somar mais que o total de episódios. A classificação predominante exclusiva permanece disponível separadamente. Nenhum filtro, tolerância, configuração de câmera ou critério de aceitação de pose foi alterado.\n\nMedições preservadas, sem alterar a decisão de tracking nem a aceitação de poses:

- **Cadência da câmera:** intervalo médio e máximo entre timestamps de quadros, além da contagem de intervalos acima de 50 ms e 100 ms.
- **Giroscópio por quadro:** média e máximo da velocidade angular observada nos quadros, separados entre TRACKING e PAUSED.
- **Laplaciano σ²:** indicador adicional de nitidez/detalhe calculado sobre a grade esparsa 32×18 do plano Y.
- Permanecem luminosidade, contraste, gradiente e Point Cloud.

O Laplaciano e o gradiente são indicadores aproximados: **não medem motion blur de forma definitiva**. A versão não acessa controles privados de exposição/ISO nem abre uma segunda sessão de câmera, para não interferir no ARCore. Nenhuma imagem é armazenada ou transmitida.

## Protocolo de teste

Na mesma sessão e no mesmo ambiente, sem minimizar o app:

1. Celular parado por 30 segundos; toque em **Copiar parado**.
2. Caminhe lentamente por 30 segundos; toque em **Copiar caminhando**.
3. Faça um giro lento de 360° por 30 segundos; toque em **Copiar 360°**.
4. Toque em **Copiar os 3 juntos** e envie o relatório.

Depois, se possível, repita caminhada e giro olhando para uma área com textura/detalhes (livros, prateleiras ou parede texturizada), sem alterar a velocidade. Compare com uma parede lisa. Isso ajuda a separar falta de características visuais de interrupções ligadas à cadência/movimento.

Confirme o cabeçalho **ARCORE 0.10.25** e envie os três diagnósticos completos.
