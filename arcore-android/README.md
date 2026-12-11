# ENERGY OPS ARCore 0.10.14

## Versão 0.10.14 — redução do trabalho por frame

- mantém validação de pose, contadores, filtros e recuperação sendo executados em cada novo frame da câmera;
- limita a montagem do texto diagnóstico e a atualização visual a 4 vezes por segundo, sem reduzir a frequência de análise da pose;
- reduz a amostragem de luminosidade de 96 para 24 pontos e de 2 para 0,5 amostras por segundo, diminuindo a frequência de aquisição da imagem Y;
- não altera os limites de movimento, os critérios de relocalização, a resolução da câmera nem o modo de foco;
- a medição de luminosidade continua sendo apenas diagnóstica e não altera o tracking.

## Como testar

Faça os três testes na mesma sessão, sem colocar o aplicativo em segundo plano:
1. Celular imóvel por 30 segundos.
2. Caminhada lenta por 30 segundos em ambiente bem iluminado.
3. Giro de 360° lento por 30 segundos.

Copie cada diagnóstico imediatamente ao terminar sua etapa. Compare **FPS**, **TRACK/SEM**, **RELOCALIZAÇÕES**, **PERTO LIMITE**, **PERDA ATIVA** e **LUZ CÂMERA Y**.

A luminância Y é uma amostra relativa da imagem da câmera, não um luxímetro nem um limite oficial do ARCore. Valores baixos e percentual alto de pontos escuros podem apoiar a hipótese de pouca luz; interprete junto com o ambiente e a imagem real.

Os quatro botões de cópia permanecem disponíveis. Imagens e sensores são processados localmente.
