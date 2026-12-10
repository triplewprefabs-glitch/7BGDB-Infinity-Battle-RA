# ENERGY OPS ARCore 0.10.8

## Versão 0.10.8 — diagnóstico de PAUSED associado à IMU

- mantém foco AUTO, câmera 1280x720, textura 1920x1080 e captura BLOCKING;
- mantém 30 FPS e todos os filtros, limites de movimento e regras de recuperação da versão 0.10.7;
- adiciona a linha PAUSED/IMU, contando os frames em que o ARCore ficou PAUSED enquanto os sensores classificavam o aparelho como MOVIMENTO, IMÓVEL, ESTABILIZANDO ou INCONCLUSIVO;
- não usa os sensores para alterar, aceitar ou rejeitar poses: a IMU serve apenas para diagnóstico;
- imagens e sensores continuam sendo processados localmente.

**Objetivo do teste:** identificar se as interrupções de tracking ocorrem predominantemente durante movimento físico, repouso ou períodos em que a leitura dos sensores ainda está estabilizando.

## Teste

Sem marcador, em ambiente bem iluminado e com detalhes visuais:
1. Fique parado por 30 segundos.
2. Caminhe lentamente por 30 segundos.
3. Faça um giro completo de 360° lentamente.
4. Envie os três diagnósticos completos, dando atenção especial às linhas FALHAS/FRAMES, PAUSED/IMU, PERDA ATUAL/MÁXIMA e TRANSIÇÕES.

A linha PAUSED/IMU conta frames, não episódios. Ela ajuda a correlacionar a perda de tracking com o estado dos sensores, mas não prova sozinha a causa da falha.
