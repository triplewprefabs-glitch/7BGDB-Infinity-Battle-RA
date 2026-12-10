# ENERGY OPS ARCore 0.10.12

## Versão 0.10.12 — recuperação durante giros e controles maiores

- preserva as regulagens amplas de pose da 0.10.11;
- durante giro físico detectado pelo giroscópio (MOVIMENTO e gyro ≥ 0,20 rad/s), amplia a janela de estabilidade da recuperação para 0,75 m e 55°;
- essa tolerância ampliada serve somente para reconhecer uma nova baseline estável e iniciar outro segmento: o salto nunca é contado como deslocamento do jogador;
- fora de giros, mantém a recuperação em 0,45 m e 35°;
- usa o giroscópio somente para identificar giro ativo e ampliar a janela de estabilidade da recuperação; não usa essa leitura para inventar deslocamento nem para aceitar o salto como movimento;
- aumenta os quatro botões de cópia para 56 dp de altura e texto de 12 sp, mantendo duas fileiras.

## O que observar

Compare os mesmos três testes independentes:
1. Celular apoiado e imóvel por 60 segundos.
2. Caminhada lenta em linha reta por 60 segundos.
3. Giro lento de 360 graus, mantendo os pés no mesmo lugar, por 60 segundos.

No giro, observe **RELOCALIZAÇÃO GIRO**, **REJEITADOS**, **RELOCALIZAÇÕES**, **TRACK/SEM** e **PERDA ATIVA**. A recuperação ampliada não deve criar deslocamento artificial; ela apenas reinicia a referência após três poses estáveis. Compare também se parado e caminhando permanecem próximos dos resultados anteriores.

Os botões **Copiar parado**, **Copiar caminhando** e **Copiar 360°** guardam cada retrato de diagnóstico. **Copiar os 3 juntos** reúne os três retratos salvos.

Imagens e sensores são processados localmente.
