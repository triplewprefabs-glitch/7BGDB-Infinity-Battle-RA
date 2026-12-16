# ENERGY OPS ARCore 0.10.18

## Versão 0.10.18 — tempo ativo por frames e causas por episódio

Esta versão corrige a instrumentação de diagnóstico. Não altera limites de movimento, critérios de recuperação, resolução, foco ou configuração da câmera.

### Médias de FPS

- **FPS CAM / TRACK / ACEITA:** taxas móveis de aproximadamente 1 segundo.
- **MÉDIA TOTAL:** usa o tempo acumulado entre frames únicos recebidos pela câmera.
- **MÉDIA DA ETAPA:** usa a mesma base temporal, com baseline separado a cada cópia.
- O intervalo é interrompido quando o app entra em segundo plano; tempo sem frames nesse período não entra na média.
- O tempo é medido pelo relógio monotônico do Android entre callbacks de frames, evitando depender de uma estimativa de tempo total desde o primeiro frame.

### Causas das interrupções

- **FALHA/EP (1 POR PERDA):** registra somente o motivo observado no início de cada episódio lógico de perda.
- Mudanças de motivo enquanto a mesma interrupção PAUSED continua não criam episódios adicionais.
- **CAUSA EXPLÍCITA TOP:** mostra o motivo explícito mais frequente. Se o ARCore só reportar NONE, o diagnóstico informa que não houve causa explícita; NONE não é tratado como uma causa técnica.
- **FALHA/FR:** continua contando cada frame não-TRACKING por motivo, permitindo comparar episódios e frames.

### Continuidade e recuperação

A versão mantém os contadores de sequências TRACKING, pausas, relocalizações, saltos rejeitados, IMU e luminância. Os filtros e limites de movimento permanecem inalterados.

### Como testar

Faça em uma única sessão, sem minimizar o app:
1. Segure o celular parado por 30 segundos e toque em **Copiar parado**.
2. Caminhe lentamente por 30 segundos em ambiente bem iluminado e toque em **Copiar caminhando**.
3. Faça um giro de 360° lento por 30 segundos e toque em **Copiar 360°**.
4. Use **Copiar os 3 juntos** e envie o texto completo.

Para comparar com o teste anterior, mantenha o aparelho na mão durante o teste parado. O teste apoiado já mostrou menor aproveitamento de tracking.

A câmera usa filtro de 30 FPS e prioriza 1920×1080; se indisponível, usa 1280×720 e depois a primeira configuração de 30 FPS suportada. Foco AUTO, atualização BLOCKING, demais filtros e critérios de pose permanecem inalterados. O objetivo experimental é verificar se a maior resolução melhora a continuidade do tracking durante caminhada e giro, comparando também o custo em FPS. Imagens e sensores são processados localmente.
