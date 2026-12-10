# ENERGY OPS ARCore 0.10.7

## Versão 0.10.7 — teste controlado de foco AUTO

- câmera mantida em 1280x720 e textura 1920x1080;
- 30 FPS, captura BLOCKING e filtros de movimento preservados;
- foco AUTO configurado explicitamente, em vez de depender do padrão da sessão (que na 0.10.6 resultou em FIXED);
- tela informa o foco configurado;
- nenhum limite de movimento ou regra de recuperação foi alterado.

**Objetivo:** comparar foco AUTO com FIXED em condições equivalentes: parado 30s, caminhada lenta e giro de 360°, sem marcador. A versão 0.10.6 terminou com o foco padrão efetivo FIXED, portanto não testou um modo diferente.
