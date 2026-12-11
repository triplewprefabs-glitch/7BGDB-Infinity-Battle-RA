# ENERGY OPS ARCore 0.10.13

## Versão 0.10.13 — diagnóstico de luminosidade da câmera

- mantém os limites de movimento e a recuperação da versão 0.10.12, sem afrouxá-los novamente;
- mede a luminância do canal Y da imagem da câmera a cada 500 ms, amostrando uma grade pequena de 12×8 pontos;
- exibe média, mínimo/máximo e percentual de pontos escuros, além da quantidade de amostras indisponíveis;
- a leitura é somente diagnóstica: não altera exposição, foco, imagem da câmera nem decisões de tracking;
- fecha cada imagem adquirida e não transmite imagens ou dados.

## Como testar

Faça os três testes na mesma sessão, sem colocar o aplicativo em segundo plano:
1. Celular imóvel por 30 segundos.
2. Caminhada lenta por 30 segundos.
3. Giro de 360° lento por 30 segundos.

Copie cada diagnóstico imediatamente ao terminar sua etapa. Compare **TRACK/SEM**, **FALHA/FR**, **RELOCALIZAÇÕES**, **PERDA ATIVA** e agora **LUZ CÂMERA Y**.

A luminância Y é uma amostra relativa da imagem da câmera, não um luxímetro nem um limite oficial do ARCore. Valores baixos e percentual alto de pontos escuros podem apoiar a hipótese de pouca luz; a interpretação deve considerar o ambiente e a imagem real.

Os quatro botões de cópia permanecem disponíveis. Imagens e sensores são processados localmente.
