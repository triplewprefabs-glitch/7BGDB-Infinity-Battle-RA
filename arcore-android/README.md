# ENERGY OPS ARCore 0.10.15

## Versão 0.10.15 — medição de FPS efetivo

O diagnóstico agora apresenta três taxas medidas em janelas reais de aproximadamente um segundo:

- **FPS CAM:** novos frames de imagem entregues pelo ARCore.
- **FPS TRACK:** frames em que a câmera informa `TrackingState.TRACKING`, mesmo que uma pose seja inválida ou rejeitada pelo filtro.
- **FPS ACEITA:** poses válidas que foram aceitas como baseline, atualização normal, deriva estacionária suprimida ou nova baseline após relocalização.

As taxas são contagens por segundo calculadas com relógio monotônico. A primeira leitura aparece após completar a primeira janela; os valores seguintes são atualizados a cada janela. Pequenas variações no tamanho da janela são consideradas no cálculo.

**Importante:** FPS ACEITA mede a frequência de poses aceitas pelo diagnóstico; não significa que o aparelho percorreu distância. Uma pose estacionária aceita também conta, pois é uma atualização espacial válida. Frames rejeitados por salto ou pose inválida não entram nessa taxa.

A versão preserva a resolução 1280×720 preferida, foco AUTO, atualização BLOCKING, limites de movimento, critérios de recuperação, amostragem leve de luminosidade e atualização visual de 4 Hz. Não muda o comportamento do tracking; acrescenta medição.

## Como testar

Faça os três testes na mesma sessão, sem colocar o aplicativo em segundo plano:
1. Celular imóvel por 30 segundos.
2. Caminhada lenta por 30 segundos em ambiente bem iluminado.
3. Giro de 360° lento por 30 segundos.

Copie cada diagnóstico imediatamente ao terminar sua etapa. Compare **FPS CAM**, **FPS TRACK**, **FPS ACEITA**, **TRACK/SEM**, **RELOCALIZAÇÕES**, **PERTO LIMITE**, **PERDA ATIVA** e **LUZ CÂMERA Y**.

Interpretação:
- Se FPS CAM cair, a entrega de frames da câmera está abaixo da cadência esperada.
- Se FPS CAM ficar perto de 30 e FPS TRACK cair, a perda ocorre no estado de tracking do ARCore.
- Se FPS TRACK ficar alto e FPS ACEITA cair, a validação/rejeição de poses está descartando atualizações.

A luminância Y é uma amostra relativa da imagem da câmera, não um luxímetro nem um limite oficial do ARCore. Imagens e sensores são processados localmente.

Os quatro botões de cópia permanecem disponíveis.
