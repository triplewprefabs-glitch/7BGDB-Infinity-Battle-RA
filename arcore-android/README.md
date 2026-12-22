# ENERGY OPS ARCore 0.10.36

## Versão 0.10.36 — continuidade inercial curta durante perda de tracking

Mantém o filtro local simplificado XZ + yaw e acrescenta uma estimativa inercial limitada para investigar a continuidade durante interrupções breves do ARCore.

- Ao entrar em PAUSED, usa a última pose TRACKING válida como referência inicial de yaw.
- Durante até 600 ms, integra somente a componente yaw do giroscópio, usando timestamps reais dos eventos e descartando intervalos acima de 50 ms.
- A estimativa é diagnóstica e explicitamente identificada como estimada; não substitui a pose ARCore nem é apresentada como posição rastreada.
- A posição horizontal permanece congelada durante a perda. Não há integração dupla do acelerômetro nem estimativa artificial de deslocamento.
- Ao recuperar TRACKING, a estimativa inercial é desativada e a pose ARCore volta a ser a referência.
- Não altera a configuração de câmera, resolução, FPS ou processamento interno do SLAM.

**Teste:** repetir parado por 30 s, caminhada lenta por 30 s e giro 360° por 30 s. Enviar os três relatórios. Durante PAUSED, observar o campo CONTINUIDADE IMU: se mostra YAW ESTIMADO e por quanto tempo, se expira antes de 600 ms por gap de sensor e se a recuperação TRACKING retorna sem saltos. A estimativa de yaw é experimental e não deve ainda controlar avatares nem disparos.

---

## Versão 0.10.35 — filtro horizontal simplificado (XZ + yaw)

Esta versão testa a redução das exigências da pose para o uso no jogo, sem tentar reconfigurar o rastreamento interno do ARCore.

- O ARCore continua executando `Session.update()` a cada frame e estimando sua pose 6DoF normalmente.
- O filtro local de aceitação e recuperação passa a considerar somente deslocamento horizontal nos eixos X/Z e rotação yaw.
- Variações de altura (Y), inclinação vertical (pitch) e rolagem (roll) deixam de bloquear a aceitação da pose.
- A distância e a rotação exibidas nos campos DELTA e RECUP passam a representar horizontal/yaw.
- A orientação completa continua disponível apenas como diagnóstico; não participa do filtro simplificado.
- A leitura dos sensores permanece diagnóstica e não controla a pose ARCore.

**Objetivo:** verificar se retirar os requisitos verticais e de inclinação da camada de aceitação reduz rejeições e saltos que afetam o uso no jogo. Isso não reduz diretamente o processamento interno do SLAM nem garante que o ARCore entre menos vezes em PAUSED.

**Teste:** em um aparelho, faça parado por 30 s, caminhe lentamente por 30 s e gire 360° por 30 s. Compare FPS TRACK/ACEITA, rejeições, relocalizações e recuperação horizontal/yaw. Depois repita nos dois aparelhos.

---

## Versão 0.10.34 — frequência de leitura IMU e diagnóstico ARCore

Remove o protótipo visual de esfera de energia que foi incluído por engano na versão anterior. Esta versão volta a concentrar-se exclusivamente nos diagnósticos de localização.

- Novo controle **IMU: alternar 50/30/20/15 Hz**. Cada toque solicita ao Android uma nova frequência para acelerômetro e giroscópio, usando o período de amostragem correspondente.
- O relatório mostra a frequência solicitada, o total de callbacks de cada sensor e a frequência efetivamente observada, calculada pelos timestamps dos eventos.
- A frequência solicitada é uma indicação ao Android; o sistema/dispositivo pode entregar uma cadência diferente. Por isso, a taxa real é medida e não presumida.
- O relatório explicita que Session.update() e o consumo de pose/filtros continuam ocorrendo a cada frame único da câmera. **Esta versão não reduz o processamento interno do SLAM do ARCore nem limita a frequência de aceitação de poses.**
- Câmera, resolução, FPS, foco, configuração ARCore, filtros, tolerâncias e critérios de aceitação de pose permanecem inalterados.

**Teste:** faça uma rodada parado, uma caminhando e um giro de 360°. Em cada etapa, teste a IMU em 50 Hz e depois em 30, 20 e 15 Hz, usando o botão para alternar. Ao mudar a taxa, os contadores IMU reiniciam; copie o relatório após alguns segundos em cada frequência. Compare FPS CAM/TRACK/ACEITA, perdas, recuperações e a cadência real A/G. Mantenha o mesmo movimento e ambiente ao comparar.

**Importante:** a leitura ARCore permanece em cada frame para não comprometer o tracking nesta primeira rodada. O teste mede o efeito da redução da frequência solicitada à IMU; não deve ser interpretado como redução da frequência interna do ARCore.

---

## Histórico de versões anteriores

## Versão 0.10.32 — metadados reais de exposição da câmera (somente diagnóstico)

## Versão 0.10.32 — metadados reais de exposição da câmera (somente diagnóstico)

Adiciona amostragem esparsa dos metadados de captura fornecidos pelo próprio ARCore, para investigar se a queda de nitidez durante a caminhada está associada a tempos longos de exposição.

- A cada 250 ms, consulta `Frame.getImageMetadata()` e lê exposição do sensor, sensibilidade ISO, duração do frame e rolling-shutter skew, quando disponíveis.
- O relatório separa as estatísticas gerais, TRACKING e PAUSED.
- Mostra exposição média/máxima, contagem de exposições acima de 20 ms e 30 ms, ISO médio/máximo, duração média do frame e maior rolling-shutter skew.
- Metadados indisponíveis são contabilizados; os campos ausentes não são inventados nem tratados como zero.
- **Não altera foco, exposição, câmera, resolução, FPS, configuração ARCore, filtros, tolerâncias ou aceitação de poses.** A leitura é apenas diagnóstica.

**Teste recomendado:** na mesma sessão e no mesmo ambiente, parado por 20 s, caminhada lenta por 25–30 s e giro 360° por 20–30 s. Copie os três relatórios. Compare especialmente exposição média/máxima e contagens >20/>30 ms entre TRACKING e PAUSED, junto com Laplaciano, gradiente, Point Cloud e quadros `INSUFFICIENT_FEATURES`. O objetivo é confirmar ou descartar exposição longa como fator associado à perda de detalhes; exposição não é uma medição direta de motion blur.

---


## Versão 0.10.30 — comparação angular IMU x ARCore (somente diagnóstico)

Adiciona integração temporal da magnitude do giroscópio usando timestamps monotônicos do sensor e compara, por intervalo de frame, o ângulo integrado da IMU com a variação angular da pose do ARCore.

- O cálculo usa velocidade angular (rad/s) multiplicada pelo intervalo real entre eventos do sensor.
- Intervalos do giroscópio acima de 50 ms são descartados e contabilizados como gaps; não são interpolados.
- A comparação usa somente magnitudes angulares, pois os eixos do sensor e da câmera possuem convenções/montagens diferentes.
- O relatório apresenta amostras, médias angulares IMU/ARCore, erro absoluto médio/máximo, gaps e intervalos ignorados.
- A comparação só é feita entre frames TRACKING válidos; é reiniciada em PAUSED e no retorno do app.
- **Não altera a pose ARCore, filtros, posição, critérios de aceitação, câmera, resolução, FPS ou lógica de jogo.** Não é ainda uma fusão sensorial nem um estimador de posição.

**Teste recomendado:** parado por 20 s, depois giro lento de 360° por aproximadamente 20 s, e por fim caminhada lenta por 25–30 s. Copiar os três relatórios na mesma sessão. O objetivo é verificar se as magnitudes angulares acompanham-se de forma consistente; não usar ainda esses números para mover avatares.

## Versão 0.10.29 — foco padrão do ARCore para tracking

O teste 0.10.28 mostrou 98 quadros com `INSUFFICIENT_FEATURES`, Point Cloud média de 2,5 pontos em TRACKING e foco explicitamente configurado como AUTO. A documentação oficial do ARCore recomenda manter o modo de foco padrão da sessão para obter o melhor tracking; AUTO é indicado quando o app captura fotos ou vídeos.

- Removida a configuração explícita `Config.FocusMode.AUTO`.
- A sessão passa a preservar o foco padrão fornecido pelo ARCore (normalmente FIXED, dependendo do dispositivo).
- O relatório continua exibindo o modo de foco configurado, para confirmar o comportamento real do aparelho.
- Não altera resolução, FPS, modo BLOCKING, Point Cloud, filtros, limites ou critérios de aceitação de pose.

**Validação:** instalar a 0.10.29 e repetir somente uma caminhada de 30–35 segundos no mesmo ambiente e com iluminação semelhante ao teste 0.10.28. Comparar FPS TRACK, episódios PAUSED, quadros `INSUFFICIENT_FEATURES`, média de Point Cloud e recuperações SALTO/SEM_POSE. Não fazer os testes parado e giro nesta rodada.

## Versão 0.10.28 — amostragem de Point Cloud alinhada às transições

Corrige o rótulo de versão do relatório e torna a leitura da Point Cloud mais útil para investigar as recuperações de tracking:

- A Point Cloud continua sendo amostrada pelo ARCore localmente, sem armazenar ou transmitir imagens.
- Além da amostragem periódica de 1 segundo, uma amostra é solicitada sempre que o estado muda entre TRACKING e PAUSED.
- O relatório mostra a idade da última amostra e inclui essa idade em cada registro de recuperação (pts N/idade_ms). Assim é possível saber se a contagem de pontos corresponde ao momento da recuperação ou se estava desatualizada.
- A amostragem continua sendo apenas diagnóstica: não altera a configuração ARCore, os filtros, os limites de movimento ou os critérios de aceitação de pose.

A versão corrige o cabeçalho para ARCORE 0.10.28. O comportamento de rastreamento e os critérios de aceitação permanecem inalterados.

## Protocolo de validação 0.10.28

Não é necessário repetir os testes parado e giro. Depois de instalar a versão, faça somente uma caminhada de aproximadamente 25–30 segundos em ambiente bem iluminado e envie o relatório Copiar caminhando. Observe principalmente a idade das amostras pts N/idade_ms nas recuperações.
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
