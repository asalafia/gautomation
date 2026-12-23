# Continuidade do desenvolvimento

Resumo do trabalho feito com o Claude até 23/12/2026, para continuar em outra máquina. Detalhes de cada regra estão no `README.md`.

## Situação
- Tudo está na `main`, sem branch pendente. O jogo vai do tier 1 ao 5, com multiplayer, login e administração.
- Últimos resultados: 145 testes automatizados (125 no `core`, 20 no `server`) e 7 testes de tela, todos passando.
- Save no formato 11; banco na migração V3. Um save gravado por uma versão nova não abre nas anteriores.

## Próximo passo
1. **Partida de teste:** o usuário joga os tiers 1 e 2 do zero e conta quanto tempo levou, quanto demora para pôr e ligar uma máquina
   e o que foi chato ou confuso.
2. Com isso, ajustar `PERFIS` em `tools/ritmo/ritmo.py`, que são suposições, e depois os custos em `data/base`.

O simulador prevê, por tier (experiente / iniciante): 0h19 / 1h03, 0h22 / 0h42, 0h42 / 1h42, 0h44 / 1h49 e 1h04 / 1h52. Total: 3h13 / 7h11.

## O que foi feito, em ordem
| Etapa | Resumo |
|---|---|
| Base | Mapa infinito por seed, construção, simulação da fábrica, fluidos, pesquisa, saves em H2 |
| Jogadores | Login, personagem com mochila, custo de construção, névoa |
| Energia, 1ª parte | Vapor, turbina a gás e acumulador, gerador a combustível, fusão |
| Logística | Divisor com filtro, esteira e tubulação subterrâneas |
| Metas | Uma meta de entrega por tier; cada uma sobe o nível do mundo e dá um bônus (`goals.json`) |
| Transmissão | Trefiladora e fio de cobre, limite de 5 MW nos postes, torres e subestações (120 tiles, 100 MW) |
| Esteiras energizadas | +25%, +50% ou +75% conforme o nível; correção da vazão das esteiras |
| Nuclear e micro-ondas | Urânio, usina de 12 MW com água e reprocessamento; estações a até 1.200 tiles, 1 GW, 15% de perda |
| Dono das construções | Só o dono, quem ele autorizou e administradores removem e configuram |
| Administração | Promover, expulsar, bloquear e passar construções (`/api/admin/players`) |
| Ritmo | Simulador de partida; custos dos tiers 2 a 5 aumentados |
| Serraria | Madeira automática no tier 2 |

## Decisões que valem
**Pedidas ou aprovadas pelo usuário**
- Sem combate e sem acidentes: a usina nuclear só para quando falta água.
- A simulação roda no servidor; o navegador só mostra.
- A mochila paga as construções, e só se constrói perto do personagem.
- A energia começa com fios de cobre; a longa distância só chega à fábrica por subestações, para não "queimar" as máquinas.
- A energia nas esteiras é opcional: sem ela, andam na velocidade normal, e só usam a sobra dos geradores.
- Mundos já começados não perdem nada: o urânio só aparece no que não foi explorado, e construções antigas sem dono são de todos.

**Escolhidas pelo Claude e informadas ao usuário, que pode querer rever**
- Quando falta energia, todas as máquinas da rede desaceleram na mesma proporção.
- O laboratório não usa energia, para não travar o tier 1.
- As metas são entregues por botão, não automaticamente, e não bloqueiam pesquisas.
- Qualquer jogador pode pegar itens e abastecer máquinas dos outros; a permissão do dono só vale para remover e configurar.
- O bloqueio vale para a conta, não para a pessoa: dá para criar outra se o cadastro estiver aberto.

## Limites conhecidos
- Custos, metas e tempos nunca foram conferidos numa partida real.
- O simulador ignora a vazão das esteiras e a distância, e deixa de fora energia nuclear, micro-ondas e a pesquisa Usina de Fusão.

## Preparar a outra máquina
1. Instale JDK 21, Maven, Git e Chrome. Para os testes de tela, Python e `pip install playwright`.
2. Clone o repositório e rode `mvn install`. O caminho do JDK fica no início do `run.bat` e, para os testes de tela, em `JAVA_HOME`.
3. Suba o jogo com `run.bat` (porta 18081) ou como no `README.md`.
4. **Os saves não vão para o git.** O mundo e as contas ficam em `saves/gautomation.mv.db`: para levá-los, pare o servidor e copie esse
   arquivo por fora. Sem ele, o jogo começa um mundo novo e a primeira conta criada vira administradora. O arquivo contém as contas
   dos jogadores (senhas só como hash): não o ponha no repositório.

Para uma partida de teste sem tocar no save principal, a partir da raiz:

    java -jar server/target/gautomation-server-0.1.0-SNAPSHOT.jar --server.port=18081 --spring.datasource.url=jdbc:h2:file:./saves/partida-teste

Na outra máquina, abra o Claude Code na raiz do projeto. Ele lê o `CLAUDE.md` sozinho; basta pedir "leia o CONTINUIDADE.md e continue".
