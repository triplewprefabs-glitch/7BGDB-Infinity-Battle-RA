# ENERGY OPS ARCore 0.10.6

## Versão 0.10.6 — foco padrão do ARCore

- mantém imagem de câmera 1280x720, textura 1920x1080 e 30 FPS;
- mantém captura BLOCKING e todos os filtros de movimento e recuperação;
- remove a imposição de foco FIXED e usa o foco padrão escolhido pela configuração da sessão ARCore;
- exibe na tela o modo de foco configurado efetivamente;
- não altera o algoritmo de aceitação de poses nem a resolução da câmera.

**Objetivo:** isolar o efeito da imposição de foco FIXED. A documentação do ARCore recomenda usar o foco padrão da sessão para otimizar o rastreamento, pois a escolha pode variar conforme dispositivo e câmera. Comparar os testes parado, caminhando e giro de 360° com a versão 0.10.5, mantendo as mesmas condições de iluminação e movimento.

Nenhum filtro de movimento foi afrouxado.
