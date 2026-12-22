# Histórico e Especificação do Jogo de Automação Industrial (Para continuar no Claude)

---

## 1. Histórico da Conversa

### Turno 1 — Usuário
> ideia de jogo para o claude ai gerar

### Turno 1 — Assistente
Aqui vão ideias de jogos que funcionam muito bem para pedir ao Claude gerar (especialmente em HTML5/JS ou protótipos rápidos), focando em mecânicas claras, loops viciantes e fácil depuração:

*   **Fábrica de Circuitos & Fluxo (Estilo *Shapez* / *Beltmatic*):** O jogador conecta fontes de formas/números a esteiras, cortadores, rotacionadores e combinadores para atingir metas de entrega. Ótimo para pedir ao Claude uma versão limpa em canvas/HTML com modos de teste e visualização de fluxo.
*   **Colheita Incremental / Corte por Mouse:** Uma tela cheia de alvos (plantas, cristais, engrenagens) que você corta ou coleta movendo o mouse, acumulando recursos para comprar upgrades visuais e automação. Funciona muito bem em protótipos rápidos.
*   **Puzzle de Grade com Fusão & Lógica:** Um jogo de tabuleiro (como variações de 2048 ou *sliding puzzles*) em que peças se combinam ou ativam regras ao encostar, com animações curtas e contador de movimentos.
*   **Shooter Retrô em Ondas:** Nave ou personagem em arena/rolagem vertical enfrentando padrões de inimigos, power-ups e chefões simples—excelente para testar física, colisões e dificuldade progressiva em um único arquivo.
*   **Simulador de Rede / Roteamento de Dados:** Você gerencia nós, filas e gargalos enviando pacotes entre servidores ou estações antes que estorem o limite, ajustando rotas ou prioridades em tempo real.

---

### Turno 2 — Usuário
> Gosto da ideia de satisfactory/factorio mas sem inimigos brutais. Arvore tecnologica grande. se possível, expansível. Geradores de recursos espalhados. Mapa sem limites ou bem largos. Colheita incremental é interessante, sendo o incremento um resultado de pesquisa com os materiais iniciais. Alguns níveis de materiais, inicialmente 5. Considerar gases e liquidos diversos também. Combinar diversos materiais , liquidos e gases em maquinas/processos para obter outros. Não quero tiroteio. Construção de redes/roteamento é interessante. Creio que Java/js é desejável. Execução em Tomcat ou equivalente. Ter níveis e capacidade de salvar o estado atual

### Turno 2 — Assistente
O conceito **Factorio/Satisfactory pacífico + Árvore Tecnológica Expansível + Fluidos/Gases** rodando em **Java (backend/Tomcat) + JS (frontend/Canvas)** é excelente. Para o Claude gerar isso sem travar ou perder o fio da meada, o segredo é separar o projeto em camadas e entregar uma arquitetura modular orientada a dados (JSON) para a árvore tecnológica.

#### Arquitetura Recomendada (Java + JS)
*   **Frontend (HTML5 Canvas + Vanilla JS):** Renderiza o mapa infinito (câmera com *pan* e *zoom*), as esteiras, tubulações e máquinas. Como não há tiroteio, o *game loop* no navegador foca em interpolação visual suave e envio/sincronização periódica de estado.
*   **Backend (Java / Servlet ou Spring Boot em WAR no Tomcat):** Gerencia a persistência (salvar/carregar estado em JSON ou SQLite/H2), valida receitas e carrega as definições da árvore tecnológica.
*   **Árvore Expansível (Data-Driven):** Em vez de programar cada receita no código, o jogo lê arquivos `recipes.json`, `tech_tree.json` e `resources.json`. Para expandir o jogo no futuro, basta adicionar linhas nesses JSONs.

#### Dicas para a execução com o Claude
*   **Por que pedir em partes?** Projetos com Java + JS + motor de simulação ultrapassam o limite de tokens de uma única resposta. Pedir a **arquitetura + JSONs + motor JS** primeiro garante um código limpo, sem cortes e já jogável no navegador antes mesmo de subir no Tomcat.
*   **Lógica de Fluidos:** Para evitar que o código fique pesado, o prompt pede "controle de fluxo/pressão simples" (ex: tubulações agem como redes compartilhadas ou baldes conectados, similar ao sistema simplificado do *Factorio 2.0*).

---

## 2. Prompt Pronto para Colar no Claude

```text
Quero criar um jogo de automação industrial 2D top-down inspirado em Factorio/Satisfactory, totalmente pacífico (sem inimigos ou combate), focado em logística, processamento de sólidos, líquidos e gases, e uma árvore tecnológica grande e expansível.

Stack Técnica:
- Backend: Java (compatível com Apache Tomcat, usando Servlets padrão ou Spring Boot empacotado em WAR) para salvar/carregar o estado do jogo (em JSON) e servir as configurações de receitas/tecnologias.
- Frontend: HTML5, CSS3 e JavaScript puro (Canvas API para renderização 2D com câmera livre: pan com mouse e zoom).

Mecânicas Principais:
1. Mapa Amplo/Infinito: Gerado proceduralmente por chunks (setores) usando seed. Contém nós de recursos espalhados (Minério de Ferro, Cobre, Carvão, Poços de Água, Jazidas de Petróleo/Gás Natural).
2. 5 Níveis (Tiers) de Materiais:
   - Tier 1 (Bruto): Minérios, Água, Gás Bruto, Madeira.
   - Tier 2 (Refinado Básico): Placas metálicas, Vapor, Óleo Pesado.
   - Tier 3 (Componentes): Engrenagens, Circuitos Simples, Ácido Sulfúrico, Hidrogênio.
   - Tier 4 (Avançado): Polímeros, Processadores, Combustível Refinado.
   - Tier 5 (Alta Tecnologia): Materiais Quânticos / Núcleos de Fusão (objetivo final).
3. Logística & Roteamento:
   - Esteiras para sólidos (com divisores/splitters e junções).
   - Tubulações e Bombas para líquidos e gases (com controle de fluxo/pressão simples e tanques de armazenamento).
   - Máquinas de Processo: Mineradoras, Bombas de Extração, Fornalhas, Refinarias (múltiplas entradas/saídas combinando sólidos + fluidos) e Laboratórios de Pesquisa.
4. Colheita Incremental & Pesquisa:
   - No início, o jogador minera manualmente; pesquisas desbloqueiam melhorias incrementais na velocidade de extração, velocidade das esteiras e eficiência das máquinas.
   - A Árvore Tecnológica deve ser lida de um arquivo JSON externo (tech_tree.json), permitindo adicionar novos nós, custos de pesquisa e desbloqueios facilmente sem alterar o código-fonte.
5. Progressão por Níveis & Save/Load:
   - Metas de entrega no Núcleo Central para avançar de nível (Level 1 ao 5+).
   - Botões de Salvar e Carregar estado completo do mapa, máquinas, inventário e pesquisas via API Java no Tomcat.

Como quero que você comece:
Não gere tudo de uma vez para não cortar o código. Primeiro, me entregue:
1. A estrutura de diretórios do projeto Maven/Tomcat.
2. O esquema completo dos arquivos JSON (resources.json, recipes.json, tech_tree.json) com exemplos cobrindo os 5 Tiers, sólidos, líquidos e gases.
3. O código do Frontend (HTML/JS) funcional com o motor de renderização de mapa infinito, colocação de máquinas, esteiras, tubulações e simulação básica de fluxo para eu testar imediatamente no navegador.
Na próxima mensagem pedirei os Servlets Java de persistência.
```
