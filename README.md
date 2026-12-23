# gautomation

Jogo de automação industrial 2D, pacífico e multiplayer. O servidor é autoritativo: a simulação roda nele e cada navegador só renderiza.

## Estrutura

```
data/               packs de dados (um subdiretório por pack, com pack.json)
  base/             materiais, recursos do mapa, máquinas, receitas, árvore tecnológica e metas
core/               Java puro, sem Spring: modelo, carregador de packs, validador, simulação
server/             Spring Boot: API REST, WebSocket, loop de ticks, frontend estático
docs/               documentação; servida em /docs pelo servidor
```

## Rodar

Requer JDK 21 e Maven.

No Windows, o mais simples é dar dois cliques em `run.bat`: ele compila, sobe o servidor na porta
18081 e abre o navegador quando estiver pronto. Ctrl+C na janela para (e salva). Opções do servidor
podem ir como argumentos (`run.bat --gautomation.world-seed=minhaseed`); `GAUTOMATION_PORT` troca a
porta e `NO_BROWSER=1` não abre o navegador. O caminho do JDK fica no início do arquivo.

Manualmente:

```
mvn install
mvn -pl server spring-boot:run
```

- Jogo: http://localhost:8080/
- Árvore tecnológica: http://localhost:8080/docs/arvore-tecnologica.html
- Dados: http://localhost:8080/api/data · validação: http://localhost:8080/api/data/validation

Para outra porta: `mvn -pl server spring-boot:run -Dspring-boot.run.arguments=--server.port=18081`.
Ou pelo jar, a partir da raiz: `java -jar server/target/gautomation-server-0.1.0-SNAPSHOT.jar`.

## Mapa

Infinito, gerado por chunks de 32x32 tiles a partir de uma seed (`core/.../world/MapGenerator.java`).
É determinístico: o mapa não é salvo, só a seed. Para um mundo novo com seed fixa, use
`gautomation.world-seed` (número ou texto; vazio sorteia) — só vale quando ainda não há save.

- Os 4 chunks em volta do Núcleo Central têm uma jazida grande de cada recurso com `minDistance: 0`.
- Fora dela, cada chunk tem de 0 a 3 jazidas, sorteadas por `rarity` entre os recursos com
  `minDistance` até a distância do chunk. A riqueza (multiplicador de extração) cresce com a distância.
- Sólidos formam manchas; líquidos e gases formam poços de 1 a 3 tiles.
- API: `GET /api/map` (seed, terrenos) e `GET /api/map/chunks?cx0=&cy0=&cx1=&cy1=` (até 16x16 chunks).
- Um recurso com `chance` em `resources.json` (o urânio) é sorteado à parte, por chunk, em vez de concorrer por `rarity`:
  acrescentá-lo não move as outras jazidas. Em mundos de antes do formato 10, os chunks já explorados ficam
  congelados (`frozen` no save) e não o recebem; ele aparece no que ainda não foi explorado.
- No navegador: `?x=&y=&zoom=` na URL define a posição inicial da câmera.

## Construção

Máquinas são colocadas e removidas pelo WebSocket; o servidor valida e aplica no próximo tick
(`core/.../build/Buildings.java`). Cada máquina tem `width` e `height` em `machines.json`
(padrão 1x1); a rotação (0 = norte, 1 = leste, 2 = sul, 3 = oeste) troca os lados em 1 e 3.

Regras: não sobrepor outra construção nem o Núcleo Central, não construir sobre rocha, e máquinas
extratoras precisam cobrir ao menos um tile de uma jazida que consigam extrair. "Extratora" sai dos
dados: é a máquina cuja categoria tem receitas com `resource` (a mineradora executa `mineracao`, e as
receitas de mineração dizem quais jazidas). Só se constrói o que já foi pesquisado (veja Pesquisa).

**Custo de construção:** cada máquina tem um `cost` em `machines.json` (material → quantidade), pago com a
**mochila do personagem** de quem constrói (veja Personagem). Sem material, o servidor recusa com `TOO_EXPENSIVE`;
longe demais do personagem, com `OUT_OF_REACH`; sobre um personagem, com `AVATAR_IN_THE_WAY` (esteiras e
divisores podem). Cada construção guarda o que foi pago (`paid`), e remover devolve isso à mochila, junto com
o que estava guardado nela: insumos, produtos e combustível das máquinas (e os insumos do ciclo em andamento),
o conteúdo dos baús e os itens nas esteiras e divisores. O que não couber vai ao Núcleo; fluidos se perdem.
Construções do sandbox não devolvem custo; as de saves anteriores ao formato 8 devolvem o custo atual. No sandbox (`gautomation.unlock-all`) construir é de graça e sem limite de alcance. As máquinas do início custam só o que se coleta à mão (minério, carvão, madeira); as
seguintes, placas, engrenagens, circuitos e assim por diante. O validador confere que toda máquina pode ser
paga (erro `maquina-impagavel`) e que o custo já é produzível quando a pesquisa que a libera termina
(aviso `custo-de-construcao-fora-dos-requisitos`). O navegador mostra o custo no botão e na prévia, e apaga
o botão quando falta material.

- Cliente → servidor: `{type:"place", reqId, machine, x, y, rotation}` e `{type:"remove", reqId, x, y}`
  (até 30 comandos por segundo por conexão).
- Servidor → todos: `placed` e `removed` (com `seq` e `building`), e `reset` quando um save é carregado.
  A recusa volta só para quem pediu: `{type:"rejected", reqId, reason, message}`.
- `GET /api/buildings?cx0=&cy0=&cx1=&cy1=` devolve as construções da região e o `seq` do mesmo
  instante; o cliente ignora dessa resposta o que já viu mudar por evento com `seq` maior.
- No navegador: barra de construção embaixo, clique para construir, R gira, botão direito ou X remove,
  Esc cancela.

## Funcionamento da fábrica

A simulação fica em `core/.../factory`: produtoras executam receitas (extratoras pela jazida que
cobrem), esteiras levam itens sólidos para a frente, divisores alternam saídas e baús/armazéns
guardam. O laboratório entrega na pesquisa (veja Pesquisa).

Logística:
- **Divisor com Prioridade:** tenta sempre a primeira saída antes.
- **Divisor com Filtro:** o item escolhido na inspeção sai só pela saída da esquerda (olhando na direção
  da seta) e o resto só pela da direita. Sem filtro, divide como o comum. Comando
  `{type:"setFilter", reqId, id, item}`; o filtro vai no save.
- **Esteira e tubulação subterrâneas** (`tunnel` em `machines.json`: 5 e 10 tiles): duas peças iguais,
  viradas para o mesmo lado e alinhadas, formam um túnel; a de trás é a entrada, a da frente a saída, e o
  que houver entre elas não atrapalha. Numa fila de várias, emparelham de duas em duas (1ª com 2ª, 3ª com
  4ª). Sozinha, a peça funciona como uma comum. Na tela, uma linha tracejada liga as pontas, e a prévia e a
  inspeção dizem se a peça é entrada, saída ou está sem par.

Fluidos (líquidos e gases):
- Tubos e tanques encostados formam uma **rede**: um só fluido, capacidade somada (tubo 100, tanque
  5000), sem pressão interna. Rede vazia aceita qualquer fluido. Ligar redes com fluidos diferentes
  mantém o que tinha mais; o resto se perde. Remover um tubo perde a parte dele.
- Máquinas soltam produtos fluidos nos tubos encostados na **frente** (seta) e puxam insumos fluidos
  dos tubos encostados nos **outros lados**. Um fluido que só uma receita usa escolhe a receita sozinho.
- **Bomba de tubulação** (200/s × velocidade) leva da rede de trás para a da frente, mesmo contra
  uma rede mais cheia. **Válvula de retenção** só deixa passar para a frente, até igualar o nível.
  As duas separam as redes, então cada lado pode ter um fluido.
- A tubulação subterrânea junta as duas pontas na mesma rede. Papéis em `machines.json`: `pipe`, `tank`,
  `pump`, `valve`; materiais podem ter `color`.

- Cliente → servidor: `{type:"view", cx0, cy0, cx1, cy1}` (região vista, até 16x16 chunks); o
  servidor responde a cada `state-every-ticks` com `state` (máquinas, esteiras com itens, armazéns,
  tubos e tanques com o fluido e o nível da rede).
- `{type:"inspect", id}` → `inspect` com os detalhes; `{type:"setRecipe", reqId, id, recipe}` troca a receita.
- No navegador: sem ferramenta, clique numa construção para abrir o painel de inspeção (receita,
  insumos, produtos, progresso, conteúdo). O ponto no canto da máquina mostra a situação: verde
  trabalhando, amarelo esperando insumos, vermelho saída cheia, cinza sem receita. Os itens nas
  esteiras são animados entre as atualizações do servidor.

## Energia

A primeira eletricidade vem com a pesquisa **Energia a Vapor** (tier 2, depois de Vapor), que libera
o **Motor a Vapor** e o **Poste Elétrico**. A montagem básica: bomba de água → caldeira → motor a vapor,
com um poste que alcance o motor e as máquinas. O código fica em `core/.../factory` (`Power`,
`PowerNetwork`, `Generator`, `Pole`, `Accumulator`).

Os postes custam **Fio de Cobre**. O primeiro sai da **Trefiladora**, liberada na mesma pesquisa: uma máquina a
carvão ou madeira que não precisa de eletricidade. As montadoras fazem o mesmo fio quatro vezes mais rápido.

No tier 3 vêm mais duas peças:
- **Turbina a Gás** (pesquisa Turbina a Gás, depois de Destilação e Eletrônica): 3x3, gera 2400 kW e
  queima 2,5 de metano por segundo a plena carga, sem água. Cada metano rende cerca do dobro do que
  renderia virando vapor na caldeira.
- **Acumulador** (pesquisa Acumuladores, depois de Química Básica): 2x2, guarda 5 MJ e carrega ou
  descarrega até 300 kW.

No tier 4, o **Gerador a Combustível** (pesquisa Gerador a Combustível, depois de Craqueamento e
Turbina a Gás): 2x2, gera 3000 kW e queima 1 de combustível refinado por segundo a plena carga. É o
mais forte por tile; o combustível é disputado com o plasma e a fusão.

Também no tier 4, a **Usina Nuclear** (pesquisa Energia Nuclear, depois de Processadores, Extração III e Alta
Tensão): 4x4, gera 12 MW.
- **Urânio:** jazidas a partir de 6 chunks do Núcleo, extraídas pelas Mineradoras II e III. A **Centrífuga** enriquece o
  minério com ácido sulfúrico, e a Montadora II faz o Combustível Nuclear. Cada unidade dá 4 minutos a plena carga.
- **Água** (`coolant`): 40 por segundo a plena carga, na proporção do uso, de tubos encostados em qualquer lado. Sem
  água a usina só para; não há acidentes.
- **Combustível usado** (`waste`): cada unidade queimada deixa uma, que sai pela frente (seta) ou pela mochila. Com 10
  guardadas a usina para. A Centrífuga reprocessa 4 em 1 Urânio Enriquecido.

No tier 5, a **Usina de Fusão** (pesquisa Usina de Fusão, depois de Núcleo de Fusão): 4x4, gera
30 MW e queima Núcleos de Fusão, que chegam por esteira ou pela mochila. Cada núcleo dá 5 minutos a
plena carga. O Reator de Fusão continua sendo quem fabrica os núcleos (e consome 3 MW para isso).

- **Quem usa energia:** as máquinas com `power` (kW) em `machines.json`. São a Montadora I e II, as
  refinarias, a planta química, o eletrolisador, as mineradoras II e III, as câmaras de plasma e
  quântica e o reator de fusão. A mineradora e a fornalha do começo, os tubos, os baús e o
  laboratório não usam. Nas esteiras é opcional.
- **Esteiras energizadas** (`power` e `boost`): uma esteira na área de um poste anda mais rápido: +25% na básica e
  na junção, +50% na II e na III, +75% na expressa e na subterrânea, com 2 a 8 kW cada. Só usam a sobra dos
  geradores: nunca desaceleram máquinas nem gastam os acumuladores, e vazias não consomem. Sem energia, andam na
  velocidade normal. Numa linha, a vazão é a do trecho mais lento: ponha postes ao longo dela toda.
- **Postes:** ligam-se a outros postes a até `wire` tiles (7,5, entre centros) e abastecem um quadrado
  de raio `supply` (2, ou seja 5x5) em volta. Uma máquina com algum tile nessa área fica ligada. Postes
  ligados formam uma rede; uma máquina que duas redes alcançam fica numa só.
- **Limite dos fios** (`limit`, em kW): uma rede de postes leva no máximo 5 MW. O que passa disso não é entregue nem
  gerado, e nada queima: as máquinas só ficam mais lentas, como na falta de energia.
- **Alta tensão** (pesquisa Alta Tensão, tier 3, depois de Eletrônica): **torres** (`tower`) e **subestações**
  (`substation`) se ligam entre si a até 120 tiles e levam até 100 MW, sem perda. Postes não se ligam a torres.
  A subestação (3x3) é a única ponte: um poste na área dela (3 tiles em volta) liga a rede dele à linha, trocando
  até os 5 MW dos fios, e geradores ou máquinas na área dela ligam direto na linha, sem esse limite. É assim que
  se aproveitam os 30 MW da Usina de Fusão.
- **Micro-ondas** (pesquisa Transmissão por Micro-ondas, tier 5): **estações** (`microwave`) se ligam entre si, sem fio,
  a até 1200 tiles e entregam até 1 GW. 15% da energia se perde no caminho (`loss`). Cada estação leva a linha da
  subestação que a tem na área, e a linha continua limitada a 100 MW. Só entram depois da energia da própria linha.
- **Troca pela linha:** cada rede usa primeiro os próprios geradores; a sobra cobre a falta das outras, depois
  entram os acumuladores, e por fim o que ainda sobra carrega os acumuladores. O servidor manda os cabos
  (`powerLines`) do mundo todo, porque as pontas costumam ficar fora da tela.
- **Geradores** (`role: "generator"`): fornecem até `power` kW e queimam `fuel` (material → segundos
  a plena carga por unidade; pode ser fluido). Só queimam o que a rede usa: a meia carga, o combustível
  dura o dobro. O motor a vapor gera 900 kW e gasta 10 de vapor por segundo a plena carga, o que uma
  caldeira produz. Ele puxa vapor dos tubos encostados em qualquer lado. `fuel_efficiency` vale aqui também.
- **Acumuladores** (`role: "accumulator"`, `capacity` em kJ, `power` = carga/descarga máxima): a cada
  tick os geradores atendem as máquinas primeiro. O que eles ainda podem dar carrega os acumuladores, e
  quando não dão conta, os acumuladores cobrem a diferença. Acumulador vazio sozinho não dá energia.
- **Falta de energia:** todas as máquinas da rede desaceleram na mesma proporção. Com 60% da energia
  pedida, rodam a 60% da velocidade. Sem gerador, sem combustível ou fora de qualquer poste, a máquina
  fica "Sem energia" e nem começa o ciclo.
- **Sandbox:** nada precisa de energia, como acontece com o combustível.
- **Na tela:** os fios entre postes aparecem sempre. Ao escolher um poste, um gerador ou uma máquina
  que usa energia, aparece a área que cada poste abastece, e a prévia avisa "sem energia aqui". O
  painel de inspeção de postes, geradores e máquinas mostra a rede: kW disponíveis, usados e pedidos.
- **Validador:** dá erro se há máquinas que usam energia e nenhum gerador pode funcionar, e aviso se
  uma pesquisa libera máquinas elétricas antes de haver gerador nos pré-requisitos dela. Por isso
  Destilação e Usinagem passaram a exigir Energia a Vapor.
- **Saves antigos:** carregam sem conversão. As redes de postes passam a ter o limite de 5 MW. Quem já tinha pesquisado algo que agora depende de
  Energia a Vapor ganha essa pesquisa (e qualquer pré-requisito novo) ao carregar. As máquinas
  elétricas que já existiam param até ganharem um poste e um gerador.

## Pesquisa

A pesquisa é do mundo, compartilhada por todos (`core/.../research/Research.java`).

- O **Núcleo Central** guarda um estoque comum. Entra nele: o que os personagens entregam da mochila, e
  esteiras, máquinas e tubos encostados no Núcleo.
- A **pesquisa atual** (escolhida no painel, tecla P) é paga com o estoque. Trocar de pesquisa não perde
  o que já foi entregue. Pesquisas sem custo concluem sozinhas (a Coleta Manual, no início).
- O **laboratório** recebe por esteira (ou tubo) só o que a pesquisa atual ainda precisa e entrega
  direto nela; o resto é recusado e a esteira para.
- Concluída, a pesquisa libera máquinas e receitas e soma os efeitos: `extraction_speed` (extratoras),
  `processing_speed` (demais produtoras), `belt_speed`, `pipe_throughput` (bombas), `fuel_efficiency`
  (segundos de trabalho por unidade de combustível) e `backpack_capacity` (mochila). A coleta à mão também
  usa `extraction_speed`. Máquina ou receita que nenhuma pesquisa libera está sempre disponível.
- **Saves de antes da pesquisa** (formato ≤ 5) chegam com tudo pesquisado, para não parar a fábrica.
  Para jogar a progressão, comece um mundo novo (outro banco em `saves/`, ou apague o atual).
- **Modo sandbox**: `gautomation.unlock-all=true` libera tudo sem pesquisar (a pesquisa continua
  funcionando). Os testes da simulação usam esse modo.
- Protocolo: `{type:"research", reqId, tech}` (null pausa). O servidor manda `research` (concluídas, atual,
  progresso, estoque) ao conectar e quando muda (no máximo 1 vez por segundo), e `researched` ao concluir.

## Metas e níveis

O mundo tem um nível, que sobe a cada meta de entrega cumprida (`core/.../goal/Goals.java`). As metas ficam em
`goals.json`, uma por tier no pack base, e são compartilhadas por todos.

- O botão **Entregar**, no painel de metas e pesquisa (P), passa do estoque do Núcleo para a meta tudo o que ela
  ainda pede. Pode ser aos poucos, e o que foi entregue não volta. Não é automático porque o mesmo estoque paga
  as pesquisas.
- Cada meta dá bônus permanentes (`effects`, os mesmos tipos das pesquisas). As metas não bloqueiam pesquisas.
- Depois da última meta o jogo continua. Saves anteriores ao formato 9 começam da primeira meta.
- Protocolo: `{type:"deliverGoal", reqId}` → `done` ou `rejected`. O servidor manda `goals` (nível, cumpridas,
  atual, entregue) ao conectar e quando muda, e `goalReached` ao cumprir.

## Personagem

Cada jogador tem um personagem (`core/.../player/`), que nasce ao lado do Núcleo e fica salvo com o mundo
(posição e mochila; formato 7 do save). É ele quem sustenta o começo do jogo, antes de haver automação.

- **Andar:** WASD ou setas, 6 tiles/s. Rocha, máquinas e o Núcleo barram o personagem; esteiras e divisores
  não. Se uma construção acabar em cima dele, ele consegue sair. A câmera segue o
  personagem (F liga e desliga; arrastar o mapa solta). O servidor calcula a posição; o navegador só manda a direção.
- **Coletar à mão:** segurando o clique numa jazida a até 2,5 tiles. Cada item leva o tempo da receita de coleta
  (2 s; menos com `extraction_speed`) e vai para a mochila.
- **Mochila:** 100 itens (+50% com Mochila Reforçada, +100% com Mochila com Armação). Perto do Núcleo (até 4 tiles)
  ela é entregue ao estoque comum (botão ou E) e dá para pegar itens do estoque. O painel de inspeção pega os
  produtos de uma máquina ou o conteúdo de um baú para a mochila.
- **Construir, remover, abastecer, pegar:** só a até 10 tiles do personagem; o custo sai da mochila.
- **Serraria** (tier 2): extratora 2x2 que corta 1 madeira a cada 2 s sobre uma floresta. Queima carvão ou madeira.
- **Combustível:** a mineradora queima carvão (20 s cada) ou madeira (8 s), com `fuel` em `machines.json`. Sem
  combustível fica "Sem combustível". Ele chega pelas mãos do personagem ("Abastecer" na inspeção) ou por esteira.
  No sandbox as máquinas não precisam de combustível.
- **Névoa** (`gautomation.fog=true`, padrão): o mapa só mostra os chunks que algum personagem já visitou (raio de
  2 chunks em volta dele; no início, o entorno do Núcleo). A exploração é compartilhada e fica no save; com
  `false`, o mapa inteiro aparece. Saves antigos ganham explorado o entorno do Núcleo e das construções.
- Protocolo: `{type:"move", dx, dy}`, `{type:"collect", reqId, x, y}` (começa) e `{type:"stopCollect"}`,
  `{type:"deposit", reqId}`, `{type:"withdraw", reqId, item, qty}`, `{type:"take", reqId, id}`,
  `{type:"refuel", reqId, id, item, qty}` → `done` ou `rejected`. O servidor manda `me` (o próprio personagem)
  5 vezes por segundo, os personagens online da região no campo `a` do `state`, e `explored` quando a névoa recua.
  Chunks na névoa vêm da API do mapa com `hidden: true`, sem terreno.

## Login

Para jogar é preciso entrar com uma conta: a página abre com a tela de login, onde também dá para criar conta.

- A **primeira conta criada** no servidor vira administradora (veja Administração), e pode
  promover outras.
- Nome: de 3 a 20 letras, números, `_` ou `-`, sem diferença entre maiúsculas e minúsculas. Senha: pelo menos 6 caracteres,
  guardada com PBKDF2-SHA256. Cinco senhas erradas seguidas bloqueiam o login daquela conta por um minuto.
- A sessão vai num cookie `HttpOnly`/`SameSite=Strict` e dura 30 dias (`gautomation.auth.session-days`); fica no banco,
  então sobrevive a reinícios. `gautomation.auth.allow-registration=false` fecha o cadastro.
- API: `POST /api/auth/register` e `POST /api/auth/login` com `{name, password}`, `POST /api/auth/logout`, `GET /api/auth/me`.
- O WebSocket só abre com login (senão, 401 no handshake). O `welcome` traz o jogador, e `players` (nomes online) vai a todos
  quando alguém entra ou sai. Sair da conta fecha as conexões daquela sessão.

### Dono das construções

- Cada construção guarda quem a fez (`owner`, o id da conta). Só o dono, quem ele autorizou e os administradores podem
  removê-la ou trocar a receita e o filtro; aos outros o servidor responde `NOT_OWNER`. O alcance vale para todos.
- O botão **Permissões** lista os jogadores que já entraram neste mundo: marque quem pode mexer nas suas construções, ou
  "Todos os jogadores". A permissão vale só num sentido, para todas as construções de quem a deu, e fica no save.
- Continua livre para todos: construir ao lado, ligar esteiras, pegar itens, abastecer, pesquisar e entregar metas.
- Construções de saves anteriores ao formato 11 não têm dono: são de todos.
- WebSocket: `{type:"trust", reqId, player, on}` (sem `player`, vale para todos); o servidor manda `people` ao conectar e
  quando algo muda.

### Administração

Administradores carregam saves, mexem em qualquer construção ao alcance e têm o botão **Administração**, com todas as contas:

- **Tornar administrador / Tirar da administração:** vale na hora. Sempre sobra pelo menos um administrador.
- **Expulsar:** encerra todas as sessões da conta, que pode entrar de novo com a senha.
- **Bloquear / Desbloquear:** a conta é desconectada e não entra mais. Administradores precisam ser rebaixados antes. Quem foi
  bloqueado ainda pode criar outra conta, a menos que o cadastro esteja fechado (`gautomation.auth.allow-registration=false`).
- **Passar construções para…:** todas as construções do jogador passam para outro que já entrou neste mundo, ou para todos.
- As ações ficam no log do servidor. Contas e bloqueios ficam no banco, não no save: carregar um save não os desfaz.
- API (só administradores): `GET /api/admin/players`; `POST /api/admin/players/{id}/admin` e `/blocked` com `{on}`, `/kick`, e
  `/transfer` com `{to}` (null = de todos). Recusas vêm como `{error, message}`.

## Saves (H2)

O mundo é salvo em `saves/gautomation.mv.db` (H2 em arquivo; o schema é versionado pelo Flyway em
`server/src/main/resources/db/migration`).

- Automático a cada 30 s (`gautomation.save-every-seconds`), mantendo os 20 mais recentes (`gautomation.keep-auto-saves`).
- Ao desligar normalmente (Ctrl+C), grava um snapshot final. Ao subir, continua do snapshot mais recente.
- API: `GET /api/saves` (livre), `POST /api/saves` (salvar agora; exige login), `POST /api/saves/{id}/load`
  (carregar, para todos os jogadores; só administradores).
- Console do banco: http://localhost:8080/h2-console (JDBC URL `jdbc:h2:file:./saves/gautomation`, usuário `sa`, senha vazia).
  O console só funciona com o servidor ligado; com ele desligado, o arquivo pode ser aberto por qualquer cliente H2.

O estado vai como JSON (`WorldState`, com `formatVersion`): ao mudar o formato, incremente a versão e trate a conversão ao carregar.

## Ritmo do jogo

`python tools/ritmo/ritmo.py` simula uma pessoa jogando sozinha do zero à última meta com os números de `data/base`, em dois
perfis, e mostra a duração de cada tier e o que segura o jogador (`--detalhe` lista cada pesquisa e as máquinas). Rode depois
de mexer em custos, tempos ou metas; `--escala=1,2,2,3,3` experimenta multiplicar os custos por tier sem mudar os dados.

É um modelo da economia, não do mapa: ignora a vazão das esteiras e tubos e resume distância e desenho da fábrica em segundos
por máquina (`PERFIS`, no início do arquivo, são suposições). Serve para comparar tiers; os minutos reais tendem a ser mais.

| Perfil | Tier 1 | Tier 2 | Tier 3 | Tier 4 | Tier 5 | Total |
|---|---|---|---|---|---|---|
| Experiente | 0h19 | 0h22 | 0h42 | 0h44 | 1h04 | 3h13 |
| Iniciante | 1h03 | 0h42 | 1h42 | 1h49 | 1h52 | 7h11 |

Ao ajustar: pesquisas que liberam máquinas custam menos que as melhorias e as metas do mesmo tier, que são o motivo para ampliar
a fábrica. Até a pesquisa Serraria (tier 2) a madeira só se coleta à mão, então aumentar o custo dela vira tempo de clique.

## Testes de tela

`python tools/uitest/energia.py`, `python tools/uitest/logistica.py`, `python tools/uitest/transmissao.py`, `python tools/uitest/nuclear.py`, `python tools/uitest/dono.py`, `python tools/uitest/admin.py` e `python tools/uitest/metas.py` jogam pelo navegador (Playwright com o Chrome instalado) num servidor e
banco temporários, confere a tela e tira capturas. Detalhes em `tools/uitest/README.md`.

## Adicionar conteúdo

1. Edite os JSON em `data/base/` ou crie um pack novo em `data/<nome>/` com um `pack.json`
   (`{"id": "...", "name": "...", "version": "...", "dependsOn": ["base"]}`).
2. Receitas declaram uma **categoria** (`fundicao`, `montagem`, `quimica`...), não uma máquina:
   qualquer máquina com essa categoria executa a receita.
3. Rode `mvn -pl core test`: o validador confere referências, ciclos, se tudo é alcançável,
   se cada pesquisa pode ser paga com seus pré-requisitos e se há itens sem uso.
   O servidor também valida ao subir e não inicia se houver erros.
