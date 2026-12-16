# ENERGY OPS ARCore 0.10.21

## Versão 0.10.21 — diagnóstico de contraste e detalhe visual

Esta versão mantém a câmera em **1280×720 a 30 FPS** (fallback 1920×1080), foco AUTO, atualização BLOCKING e os filtros de pose da versão anterior.

O diagnóstico de luminosidade foi ampliado. A cada 2 segundos, uma grade esparsa de 32×18 amostras do plano Y da imagem calcula:
- luminosidade média, mínimo/máximo e percentual de pixels escuros;
- desvio-padrão da luminosidade (contraste global aproximado);
- gradiente médio entre amostras vizinhas (indicador aproximado de detalhes/bordas e nitidez).

Esses indicadores ajudam a comparar cenas e movimentos, mas **não são uma medição definitiva de motion blur nem uma contagem dos recursos internos do ARCore**. A imagem continua processada localmente; nenhuma imagem ou amostra é transmitida.

A amostragem continua esparsa, sem cópia integral da imagem e sem conversão de cor. Não foram alterados filtros, tolerâncias de pose, critérios de relocalização ou parâmetros de rastreamento.

## Como testar

Faça os três testes na mesma sessão e no mesmo ambiente, sem minimizar o app:

1. Segure o celular parado por 30 segundos e toque em **Copiar parado**.
2. Caminhe lentamente por 30 segundos e toque em **Copiar caminhando**.
3. Faça um giro lento de 360° por 30 segundos e toque em **Copiar 360°**.
4. Use **Copiar os 3 juntos** e envie o relatório completo.

Confirme em cada relatório:
- Cabeçalho **ENERGY OPS · ARCORE 0.10.21**.
- Linha **CÂMERA image 1280x720**.
- Linha de Point Cloud com amostras de TRACKING e PAUSED.
- Linha **LUZ CÂMERA Y**, agora incluindo contraste σ e gradiente.

Para comparar melhor, mantenha o mesmo ambiente e a iluminação. Se possível, faça uma rodada com paredes/texturas detalhadas no campo de visão e outra com uma parede lisa, sem alterar a velocidade dos movimentos.
