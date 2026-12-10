# ENERGY OPS ARCore 0.10.9

## Versão 0.10.9 — duração ativa e episódios de perda associados à IMU

- mantém foco AUTO, câmera 1280x720, textura 1920x1080 e captura BLOCKING;
- mantém 30 FPS e os filtros, limites de movimento e regras de recuperação da versão 0.10.8;
- separa a duração das perdas de tracking enquanto o app está ativo do tempo em que o aplicativo fica pausado/em segundo plano;
- ao entrar em segundo plano, encerra o intervalo de perda ativo e não inclui o tempo pausado na duração máxima de perda;
- registra o estado dos sensores no início de cada episódio de perda, separadamente da contagem de frames PAUSED/IMU;
- não usa a IMU para alterar, aceitar ou rejeitar poses: os sensores servem apenas para diagnóstico;
- imagens e sensores continuam sendo processados localmente.

## Como interpretar os novos campos

- **PERDA ATIVA ÚLTIMA/MÁX./ACUM.**: duração da última, maior e soma dos intervalos sem tracking observados enquanto o app estava em execução.
- **APP PAUSADO ÚLTIMA/MÁX./ACUM.**: duração da última, maior e soma dos períodos entre onPause e onResume do Android. Não é perda de tracking.
- **EPISÓDIOS DE PERDA/IMU**: classifica cada início de interrupção conforme o estado dos sensores naquele momento; conta episódios, não frames.
- **PAUSED/IMU FRAMES**: mantém a contagem de frames PAUSED por estado dos sensores.

Os intervalos ativos são fechados também quando o Android pausa o aplicativo. Assim, um tempo longo em segundo plano não infla a duração máxima de uma perda de tracking.

## Teste

Sem marcador, em ambiente bem iluminado:
1. Apoie o celular em uma superfície firme e deixe a câmera apontada para uma área com detalhes por 30 segundos.
2. Depois caminhe lentamente por 30 segundos.
3. Faça um giro completo de 360° lentamente.
4. Envie o diagnóstico completo, especialmente as linhas PERDA ATIVA, APP PAUSADO, PAUSED/IMU FRAMES e EPISÓDIOS DE PERDA/IMU.

Nenhum filtro de pose foi alterado nesta versão.
