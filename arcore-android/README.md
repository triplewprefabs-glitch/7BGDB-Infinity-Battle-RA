# ENERGY OPS ARCore 0.10.5

## Versão 0.10.5 — retorno a 1280x720 e diagnóstico de rejeições

- seleciona preferencialmente a imagem CPU 1280x720, mantendo 30 FPS e foco FIXED;
- mantém captura BLOCKING;
- mantém inalterados os filtros, o limite de velocidade e a recuperação em cinco frames;
- corrige a versão exibida na tela;
- acrescenta contadores de rejeições próximas do limite permitido, maior delta nessa faixa e maior limite de deslocamento calculado.

**Objetivo:** os testes em 1920x1080 tiveram mais perda de tracking durante o giro de 360° do que os testes em 1280x720. Esta versão retorna à resolução intermediária e mede se os saltos rejeitados durante a caminhada estão apenas ligeiramente acima do limite ou são grandes descontinuidades. Nenhum filtro de movimento foi afrouxado.
