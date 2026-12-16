# ENERGY OPS ARCore 0.10.24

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

Confirme o cabeçalho **ARCORE 0.10.24** e envie os três diagnósticos completos.
