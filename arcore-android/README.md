# ENERGY OPS ARCore 0.10.22

## Versão 0.10.22 — diagnóstico de movimento, cadência e nitidez

Mantém a câmera em **1280×720 a 30 FPS** (fallback 1920×1080), foco AUTO, atualização BLOCKING, Point Cloud e todos os filtros/tolerâncias de pose da 0.10.21.

Novas medições, sem alterar a decisão de tracking nem a aceitação de poses:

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

Confirme o cabeçalho **ARCORE 0.10.22** e envie os três diagnósticos completos.
