# Testes de tela

Jogam pelo navegador: sobem o servidor numa porta própria com um banco H2 temporário, controlam o
Chrome instalado (sem janela) com o Playwright, conferem o que aparece na tela e tiram capturas.

Precisa de:
- `mvn install` antes (usa o jar em `server/target`);
- Python 3 com `pip install --user playwright` (não precisa de `playwright install`: usa o Chrome da máquina);
- JDK 21 em `JAVA_HOME` (padrão: `D:/tools/java/jdk-21.0.9+10`).

Rodar, da raiz do projeto:

    python tools/uitest/energia.py
    python tools/uitest/logistica.py
    python tools/uitest/metas.py
    python tools/uitest/transmissao.py
    python tools/uitest/nuclear.py
    python tools/uitest/dono.py
    python tools/uitest/admin.py

Sai com código 1 se alguma verificação falhar. Capturas e o log do servidor ficam em `tools/uitest/out/<teste>/`,
apagado a cada execução. A porta é 37371; troque com `UITEST_PORT` (com portas diferentes, os testes podem rodar
ao mesmo tempo).

- `energia.py`: conta nova, construção pela tela (pagando com a mochila), postes, motor a vapor e a
  rede funcionando. Chegar à energia jogando levaria horas, então o teste edita o save entre as etapas
  (pesquisa feita, material, vapor no tanque).
- `logistica.py`: no sandbox, divisor com filtro (escolha na inspeção) e esteira subterrânea passando por
  baixo de uma fornalha (prévia, inspeção da entrada, da saída e de uma peça sem par), e esteira energizada.
- `metas.py`: entrega parcial e completa da primeira meta, nível e recompensa (estoque posto pelo save).
- `transmissao.py`: no sandbox, subestações, torre e uma rede de postes recebendo energia pela linha.
- `nuclear.py`: usina nuclear sem água, com água e com combustível usado; enlace de micro-ondas.
- `dono.py`: dono das construções e permissões, com três jogadores.
- `admin.py`: ferramentas de administração, com três jogadores.
- `ui.py`: login, escolher ferramenta, construir numa posição do mapa, inspecionar.
- `common.py`: servidor, banco temporário e leitura/escrita do save mais recente.
