# ENERGY OPS ARCore 0.10.4

## Versão 0.10.4 — seleção explícita da imagem 1920x1080

- mantém foco FIXED e captura BLOCKING;
- filtra configurações da câmera para 30 FPS;
- seleciona explicitamente a configuração com imagem CPU 1920x1080 quando disponível;
- usa a primeira configuração suportada como fallback, caso 1920x1080 não esteja disponível;
- exibe a versão do aplicativo, a configuração efetivamente selecionada e as opções detectadas;
- mantém inalterados os filtros de movimento, limites de velocidade e recuperação em cinco frames.

**Objetivo do teste:** comparar a estabilidade usando 1920x1080 com os resultados anteriores em 640x480 e 1280x720. A imagem CPU de maior resolução pode fornecer mais detalhes visuais ao processamento, mas também pode aumentar o custo de processamento e não garante melhor rastreamento. Não alteramos simultaneamente os filtros de pose, para isolar o efeito da resolução.
