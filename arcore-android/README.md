# ENERGY OPS ARCore 0.10.11

## Versão 0.10.11 — ajuste amplo de pose e diagnóstico compacto

- mantém foco AUTO, câmera 1280x720, textura 1920x1080, captura BLOCKING e 30 FPS;
- aumenta de forma deliberada o limite de deslocamento plausível de 2,5 para 5,0 m/s;
- aumenta a tolerância mínima por frame para 0,04 m e acrescenta margem de 0,02 m ao cálculo;
- reduz a recuperação de 5 para 3 frames estáveis;
- amplia a tolerância de recuperação de 0,25 para 0,45 m e de 20° para 35°;
- reduz o limiar de caminho aceito de 0,02 para 0,01 m;
- não muda a regra fundamental: quando o ARCore informa PAUSED/STOPPED, não inventamos movimento nem aceitamos pose como tracking;
- reduz a fonte do painel para 7,5sp, diminui margens e espaçamento vertical e encurta rótulos para caber mais diagnóstico na tela;
- IMU permanece exclusivamente diagnóstica e não altera aceitação, rejeição ou filtragem de poses.

## O que observar

Esta é uma regulagem ampla de teste, não um ajuste fino. Compare principalmente:
- **SALTOS REJEITADOS** e **RELOCALIZAÇÕES**: devem mostrar se o limite anterior estava rejeitando movimento plausível demais;
- **TRACK/SEM** e **PERDA ATIVA**: mostram se o ARCore continua interrompendo o rastreamento;
- **POSES INVÁLIDAS** e **MAIOR DELTA BRUTO**: ajudam a identificar saltos realmente anormais;
- **EP PERDA** e **EP/IMU**: verificam a contagem lógica de episódios e o estado dos sensores no início.

Se surgirem deslocamentos artificiais ou relocalizações excessivas, reduziremos os limites em seguida. Não mude iluminação, resolução ou foco durante a comparação.

## Teste

Faça três sessões independentes, fechando e abrindo novamente o aplicativo antes de cada uma:
1. Celular apoiado e imóvel, câmera apontada para uma parede com detalhes, por 60 segundos.
2. Caminhada lenta em linha reta por 60 segundos.
3. Giro lento de 360 graus, mantendo os pés no mesmo lugar, por 60 segundos.

Evite alternar para outros aplicativos durante cada teste. Envie o diagnóstico completo de cada etapa.

Imagens e sensores são processados localmente.
