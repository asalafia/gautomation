"""
Teste de tela da alta tensão, no sandbox (geradores dão potência sem combustível): duas subestações e uma torre,
uma rede de postes ligada na ponta e o motor na outra. Capturas em tools/uitest/out.
"""
import sys, time
from ui import *

failures = []


def check(cond, what):
    print(("ok    " if cond else "FALHA ") + what)
    if not cond:
        failures.append(what)


fresh()
p = start_server("--gautomation.unlock-all=true")
try:
    with sync_playwright() as pw:
        ui = UI(pw)
        pg = ui.page
        pg.goto(URL)
        pg.wait_for_selector("#login:not(.hidden)")
        pg.fill("#loginName", "tester")
        pg.fill("#loginPass", "senha123")
        pg.click("#btnRegister")
        pg.wait_for_function("game.me && game.me.x !== undefined", timeout=15000)
        time.sleep(1.5)

        check(ui.place("subestacao", 3, 4), "constrói a primeira subestação: " + ui.last_hint)
        check(ui.place("motor_vapor", 3, 8), "motor na área dela: " + ui.last_hint)
        check(ui.place("torre_alta_tensao", 8, 8), "torre: " + ui.last_hint)
        check(ui.place("subestacao", 12, 4, shot="50-subestacao-preview.png"), "segunda subestação: " + ui.last_hint)
        pg.wait_for_function("game.powerLines.nodes.length === 3 && game.powerLines.lines.length === 2", timeout=5000)
        check(True, "três nós e dois cabos na tela")
        check(ui.place("poste", 17, 5), "poste na área da segunda subestação: " + ui.last_hint)
        check(ui.place("acumulador", 18, 6), "acumulador na área do poste: " + ui.last_hint)
        time.sleep(1)
        text = ui.inspect(17, 5, shot="51-poste-ligado.png")
        check("Alta tensão: recebendo 300 kW" in text and "até 5000 kW" in text, "poste recebe da linha: " + repr(text))
        text = ui.inspect(8, 8, shot="52-torre.png")
        check("levando 300 kW" in text and "100 MW" in text and "1 rede de postes ligada" in text, "torre: " + repr(text))
        text = ui.inspect(3, 8)
        check("Fornecendo 300 kW de 900 kW" in text, "motor abastece pela linha")
        bad = [e for e in ui.errors if "/api/auth/me" not in e and "401" not in e]
        check(not bad, "sem erros no console: " + str(bad))
        ui.close()
finally:
    stop_server(p)

print()
print(f"{len(failures)} falha(s)" if failures else "Tudo certo.", "Capturas em", OUT)
sys.exit(1 if failures else 0)
