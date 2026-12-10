# ENERGY OPS ARCore 0.10.10

## Versão 0.10.10 — continuidade dos episódios durante pausa do aplicativo

- mantém foco AUTO, câmera 1280x720, textura 1920x1080, captura BLOCKING e 30 FPS;
- preserva todos os filtros, limites de movimento e regras de recuperação da versão 0.10.9;
- mantém a duração ativa de perda separada do tempo em que o aplicativo fica pausado;
- corrige a contagem de episódios: uma perda que continua após o retorno do aplicativo não é contada como um novo episódio apenas porque o intervalo de duração ativa foi fechado durante onPause;
- acrescenta o total explícito de episódios de perda, para conferir com a soma das quatro categorias IMU;
- a categoria IMU continua sendo registrada apenas no início lógico do episódio;
- a IMU permanece exclusivamente diagnóstica e não altera aceitação, rejeição ou filtragem de poses;
- imagens e sensores continuam sendo processados localmente.

## Como interpretar os contadores

- **INTERRUPÇÕES**: ocasiões em que havia uma pose de tracking anterior válida e o tracking foi perdido.
- **EPISÓDIOS DE PERDA (TOTAL)**: inícios lógicos de períodos sem tracking, incluindo períodos antes da primeira pose válida ou após retorno do aplicativo.
- **EPISÓDIOS DE PERDA/IMU**: distribuição desse total pelo estado dos sensores no início de cada episódio. A soma das quatro categorias deve ser igual ao total de episódios.
- **PERDA ATIVA ÚLTIMA/MÁX./ACUM.**: duração observada enquanto o app está ativo. Uma pausa do Android fecha o intervalo ativo, sem fechar o episódio lógico.
- **APP PAUSADO ÚLTIMA/MÁX./ACUM.**: tempo entre onPause e onResume; não é perda ativa de tracking.
- **PAUSED/IMU FRAMES**: classificação de cada frame sem tracking, separada da contagem de episódios.

## Teste

Faça cada etapa em uma sessão independente, fechando e abrindo novamente o aplicativo antes de começar:
1. Celular apoiado e imóvel, câmera apontada para uma parede com detalhes, por 60 segundos.
2. Caminhada lenta em linha reta por 60 segundos.
3. Giro lento de 360 graus, mantendo os pés no mesmo lugar.

Evite alternar para outros aplicativos durante cada teste. Envie o diagnóstico completo de cada etapa. Não altere iluminação, resolução ou filtros entre os testes.

Nenhum filtro de pose ou limite de movimento foi alterado nesta versão.
