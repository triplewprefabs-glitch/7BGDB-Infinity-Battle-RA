# ENERGY OPS ARCore 0.10.16

## Versão 0.10.16 — médias por etapa e duração das interrupções

Esta versão amplia a instrumentação sem alterar os limites de movimento, os critérios de recuperação, a resolução, o foco ou a configuração de câmera.

### Taxas de quadros

- **FPS CAM / TRACK / ACEITA:** taxas móveis de aproximadamente 1 segundo, úteis para observar o comportamento recente.
- **MÉDIA TOTAL CAM/TRACK/ACEITA:** médias desde o primeiro frame da sessão, divididas pelo tempo em que o app esteve ativo. O tempo em segundo plano é excluído.
- Ao tocar em cada botão de cópia, o texto copiado inclui também **MÉDIA DA ETAPA**, calculada desde a cópia anterior. Assim, copie parado, caminhando e giro 360° ao final de cada etapa para obter médias separadas.

**FPS ACEITA** conta atualizações de pose válidas aceitas pelo diagnóstico (baseline, pose normal, deriva estacionária suprimida ou relocalização). Não representa velocidade física.

### Continuidade do tracking

- **TRACK CONT.:** duração da sequência TRACKING atual, maior sequência registrada e número de sequências.
- **PAUSA ARCORE:** duração da interrupção não-TRACKING atual, maior interrupção e quantidade de episódios.
- **PAUSAS ms:** distribuição das interrupções encerradas em quatro faixas: até 100 ms, 101–300 ms, 301–1000 ms e acima de 1000 ms.
- **TEMPO ACUM. TRACK/PAUSA:** tempo total em TRACKING e tempo total em estados não-TRACKING observados enquanto o app está ativo.

O tempo em segundo plano do Android não entra como interrupção do ARCore. Se o app for minimizado, a sequência atual é encerrada e a medição recomeça quando o app volta.

### Como testar

Faça as três etapas em uma única sessão, sem minimizar o app:
1. Deixe o celular imóvel por 30 segundos e toque em **Copiar parado**.
2. Caminhe lentamente por 30 segundos em ambiente bem iluminado e toque em **Copiar caminhando**.
3. Faça um giro de 360° lento por 30 segundos e toque em **Copiar 360°**.
4. Depois, use **Copiar os 3 juntos** e envie o texto completo.

Copie cada etapa logo ao terminar, pois a média daquela etapa usa o intervalo desde a cópia anterior. Para uma comparação limpa, abra o app e comece pelo teste parado.

A versão mantém resolução preferida 1280×720, foco AUTO, atualização BLOCKING, amostragem leve de luminosidade e atualização visual de 4 Hz. A luminância Y é uma medida relativa da imagem, não um luxímetro. Imagens e sensores são processados localmente.
