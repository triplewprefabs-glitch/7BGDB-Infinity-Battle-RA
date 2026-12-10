# ENERGY OPS ARCore 0.10.3

## Versão 0.10.3 — seleção explícita da imagem 1280x720

- mantém foco FIXED e captura BLOCKING;
- filtra configurações da câmera para 30 FPS;
- seleciona explicitamente a configuração com imagem CPU 1280x720 quando disponível;
- usa a primeira configuração suportada como fallback, caso 1280x720 não esteja disponível;
- exibe a configuração efetivamente selecionada e as opções detectadas;
- mantém inalterados os filtros de movimento, limites de velocidade e recuperação em cinco frames.

**Objetivo do teste:** comparar a estabilidade usando 1280x720 em vez de 640x480. A imagem CPU de maior resolução pode fornecer mais detalhes visuais ao processamento, mas não há garantia de melhoria; pode aumentar o custo de processamento. Não alteramos simultaneamente os filtros de pose, para isolar o efeito da resolução.
