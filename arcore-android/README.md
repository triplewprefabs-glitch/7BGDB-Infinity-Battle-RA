# ENERGY OPS ARCore 0.10.20

## Versão 0.10.20 — comparação de resolução e point cloud por estado

Esta versão prioriza imagem de câmera **1280×720 a 30 FPS** para comparar carga de processamento com o teste anterior em 1920×1080. Se 1280×720 não estiver disponível, usa 1920×1080 e, por último, a primeira configuração de 30 FPS suportada. A resolução e textura efetivamente selecionadas aparecem no diagnóstico; confirme que a linha CÂMERA image mostra 1280x720 para que o teste seja válido.

O cabeçalho do diagnóstico agora usa 0.10.20, corrigindo a identificação fixa desatualizada que ainda mostrava 0.10.18.

A amostragem do Point Cloud continua local e uma vez por segundo, mas agora separa amostras obtidas durante TRACKING e durante PAUSED. O relatório mostra o estado da última amostra, quantidade de amostras, média de pontos e confiança média de cada grupo, além das indisponibilidades. Isso permite verificar se a nuvem vazia aparece também durante TRACKING ou principalmente durante PAUSED. Point Cloud é uma medida auxiliar e não representa todos os recursos internos usados pelo algoritmo de tracking.

**Não foram alterados** filtros de pose, limites de movimento, tolerâncias de recuperação, foco AUTO, atualização BLOCKING ou lógica de relocalização.

## Como testar

Faça os três testes na mesma sessão, sem minimizar o app e, se possível, no mesmo ambiente e com o mesmo aparelho:

1. Segure o celular parado por 30 segundos e toque em **Copiar parado**.
2. Caminhe lentamente por 30 segundos e toque em **Copiar caminhando**.
3. Faça um giro lento de 360° por 30 segundos e toque em **Copiar 360°**.
4. Use **Copiar os 3 juntos** e envie o relatório completo.

Antes de comparar, confirme em cada relatório:
- Cabeçalho **ENERGY OPS · ARCORE 0.10.20**.
- Linha **CÂMERA image 1280x720** (se mostrar 1920x1080, o aparelho não selecionou a resolução-alvo e a comparação não é equivalente).
- Linha de Point Cloud com contagens separadas de TRACKING e PAUSED.

Imagens e sensores são processados localmente e não são transmitidos.
