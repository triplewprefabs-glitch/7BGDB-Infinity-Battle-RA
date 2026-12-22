# ENERGY OPS — Arquitetura de localização híbrida

## Objetivo

Manter uma estimativa espacial útil e segura durante interrupções curtas do ARCore, alinhar os aparelhos em um referencial compartilhado e impedir que poses incertas autorizem ações de combate. Não se pretende prometer localização absoluta durante períodos longos sem observações externas.

## Auditoria do código atual (0.10.29)

Arquivos analisados:
- `app/src/main/java/com/energyops/arcore/ArCoreDiagnosticActivity.kt`
- `app/src/main/java/com/energyops/arcore/MainActivity.kt`
- `app/build.gradle.kts`
- `app/src/main/AndroidManifest.xml`

Constatações:
1. A atividade diagnóstica lê acelerômetro e giroscópio com `SensorManager.SENSOR_DELAY_GAME`, mas usa os valores apenas para classificar IMÓVEL/MOVIMENTO e registrar gyro. Não integra orientação, não remove gravidade da aceleração e não estima deslocamento por IMU.
2. A pose aceita é filtrada por saltos e estabilidade. Na relocalização, um novo segmento é iniciado; não há predição contínua durante PAUSED nem correção gradual entre uma trajetória predita e a pose recuperada.
3. `lastObservedTrackingPose` é uma referência de diagnóstico de continuidade, não uma âncora espacial persistente.
4. Não há criação, hospedagem ou resolução de Cloud Anchors, nem protocolo de calibração de referencial compartilhado. O Gradle declara somente `com.google.ar:core:1.45.0`.
5. `planeFindingMode` e `lightEstimationMode` estão desativados. Isso reduz recursos não usados pelo diagnóstico; não deve ser tratado como causa comprovada das perdas de tracking.
6. O app é atualmente um visualizador/diagnóstico local. Não há ainda um pipeline de posição compartilhada nem lógica de combate autoritativa nessa aplicação Android.

## Arquitetura proposta

### A. Estimador local (por aparelho)
- Fonte primária: pose e timestamp do ARCore somente quando `TrackingState.TRACKING` e pose válida.
- Fonte auxiliar: giroscópio para propagar orientação por intervalos curtos; acelerômetro para estimativa de movimento somente após calibração de bias e remoção da gravidade no referencial correto.
- Manter estado explícito: `TRACKING_GOOD`, `IMU_BRIDGE`, `RELOCALIZING`, `LOST`.
- Cada estimativa deve carregar timestamp, covariância/incerteza aproximada, origem e idade.
- A ponte IMU tem horizonte curto e limitado. Não integrar aceleração indefinidamente: deriva cresce rapidamente e não é observável sem referência externa.
- Ao recuperar ARCore, comparar pose observada com pose prevista. Se discrepância for aceitável, corrigir gradualmente; se for grande, marcar relocalização e não converter salto em movimento do jogador.

### B. Referencial compartilhado
- Não comparar diretamente poses `camera.pose` de sessões ARCore independentes.
- Definir transformação rígida por aparelho entre referencial local ARCore e referencial da partida: `T_world_device`.
- Investigar Cloud Anchors para hospedar/resolver uma âncora comum, considerando conectividade, credenciais/projeto Google Cloud, latência e requisitos de observação visual para resolver.
- Alternativa controlável para protótipo: calibração simultânea por marcador físico conhecido, observado por ambos os aparelhos. Marcador serve para estabelecer/recuperar o referencial, não precisa permanecer visível durante o combate.
- Persistir ID/estado da âncora e versão da calibração, mas nunca presumir que uma âncora resolvida permanece precisa após tracking degradado.

### C. Camada de jogo
- Separar `renderPose` (pode ser predita e suavizada) de `combatPose` (só autorizada com confiança suficiente).
- Durante `IMU_BRIDGE`, avatar pode continuar visualmente por uma janela curta; ações de combate ficam limitadas ou suspensas conforme incerteza.
- Em `LOST`, não extrapolar posição indefinidamente: congelar/ocultar de forma controlada e exigir relocalização.
- Multiplayer competitivo exige validação autoritativa no servidor; dados de clientes não devem autorizar dano por si sós.

## Plano incremental de implementação

### Fase 1 — Instrumentação e estimador IMU isolado
1. Preservar a pose ARCore e os filtros atuais como baseline.
2. Criar um módulo independente de integração de orientação do giroscópio, com timestamps monotônicos, compensação de rotação do dispositivo e reset explícito após gaps.
3. Registrar frequência, gaps, bias estimado em repouso e erro de fechamento em giros de retorno.
4. Não usar aceleração integrada para deslocamento de jogo nesta fase.
5. Comparar predição angular com quaternion ARCore durante TRACKING, sem alterar pose exibida ou critérios de aceitação.

### Fase 2 — Ponte de orientação e translação limitada
1. Só após validar a Fase 1, avaliar remoção de gravidade e integração de aceleração em janelas curtas.
2. Limitar horizonte por tempo e incerteza; zerar/invalidar a estimativa quando ultrapassar limites.
3. Testar caminhada, rotação e pausa em cenários repetíveis. Não aumentar limites de salto para mascarar falhas.

### Fase 3 — Referencial comum
1. Prototipar Cloud Anchor ou marcador físico compartilhado como calibração.
2. Medir erro de alinhamento entre os dois aparelhos em curta, média e longa distância.
3. Medir recuperação depois de o marcador sair do campo de visão e reaparecer.
4. Escolher tecnologia com base em repetibilidade, não apenas em uma execução bem-sucedida.

### Fase 4 — Integração multiplayer e combate
1. Transmitir pose no referencial compartilhado, timestamp, estado e incerteza.
2. Separar renderização predita de pose elegível para combate.
3. Validar no servidor as transições e ações sensíveis.

## Critérios de segurança técnica

- Nunca tratar `PAUSED` como pose ARCore válida.
- Nunca transformar relocalização em deslocamento físico.
- Nunca integrar aceleração por tempo ilimitado.
- Nunca misturar coordenadas locais de sessões distintas sem transformação calibrada.
- Nunca autorizar dano com pose congelada ou excessivamente incerta.
- Toda nova camada deve poder ser desligada para comparar com a baseline ARCore.

## Próxima implementação recomendada

Começar pela Fase 1: criar um estimador angular IMU independente e somente diagnóstico. Ele deve comparar a orientação integrada do giroscópio com a orientação do ARCore enquanto o tracking está válido. Não alterar ainda a posição, os filtros, a configuração de câmera ou a lógica de aceitação. Essa etapa testa se os timestamps, eixos, rotação do display e integração estão corretos antes de tentar usar IMU para cobrir perdas.
