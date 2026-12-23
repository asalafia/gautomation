# gautomation: instruções para o Claude

Jogo de automação industrial 2D, pacífico e multiplayer (Java 21, Spring Boot 4, H2, JavaScript puro em canvas).
**Antes de começar, leia `CONTINUIDADE.md`**: situação, decisões tomadas e próximo passo. O `README.md` descreve as regras do
jogo e o protocolo; `jogo_automacao_claude.md` é a especificação original.

## Como trabalhar aqui
- Responda em português. Textos do jogo, comentários, documentação e commits também são em português.
- Um branch por etapa, com commit nele. Merge na `main` e push só com aprovação do usuário, pedida ao fim da etapa.
- Uma etapa só está pronta com testes automatizados, teste de tela quando muda a tela, e `README.md` atualizado.
- Ao terminar uma etapa, atualize `CONTINUIDADE.md`.

## Comandos
- `mvn install`: compila e roda os testes de `core` e `server`. Exige JDK 21; confira o `JAVA_HOME`, porque o `java` do PATH pode ser outro.
- `mvn -q -pl core test`: só a simulação e a validação dos dados.
- `python tools/uitest/<nome>.py`: teste de tela; rode `mvn install` antes. Precisa de Python com `playwright` e do Chrome instalado
  (sem `playwright install`). No Windows, use `PYTHONUTF8=1`. `UITEST_PORT` troca a porta. **No máximo dois ao mesmo tempo**: quatro
  esgotaram a memória.
- `python tools/ritmo/ritmo.py`: duração estimada de cada tier. Rode depois de mexer em custos, tempos ou metas.

## Regras do código
- A simulação fica em `core`, sem Spring. Só a thread do tick altera o `World`; o resto usa `world.enqueue` ou `world.call`.
- Conteúdo (máquinas, receitas, pesquisas, metas) vai em `data/base/*.json`, não no código. O pack base não pode ter nenhum erro
  nem aviso do validador.
- Mudou o que é salvo: incremente `WorldState.CURRENT_FORMAT`, converta em `WorldState.upgrade` e teste um save antigo. Em records lidos
  de JSON, campo novo é objeto (`Double`, `Boolean`), não primitivo: saves antigos não o têm.
- Mudou o banco: nova migração Flyway em `server/src/main/resources/db/migration`; nunca edite uma já publicada.
- Recurso novo no mapa usa `chance` em `resources.json`; mexer em `rarity` move as jazidas de mundos existentes.
- Os arquivos têm finais de linha misturados (CRLF e LF): mantenha o de cada arquivo.
