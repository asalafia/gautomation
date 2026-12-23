"""
Teste de tela da logística, no sandbox (tudo liberado e de graça): divisor com filtro e esteira
subterrânea passando por baixo de uma fornalha. Capturas em tools/uitest/out.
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
        check(ui.ev("game.research.unlockAll"), "sandbox ligado")

        # divisor com filtro virado para o norte, um baú em cada saída
        check(ui.place("divisor_filtro", 3, 8), "constrói o divisor com filtro")
        ok1 = ui.place("bau", 3, 7); h1 = ui.last_hint
        ok2 = ui.place("bau", 4, 7); h2 = ui.last_hint
        check(ok1 and ok2, f"constrói os dois baús ({h1!r} / {h2!r})")
        text = ui.inspect(3, 8)
        check("Sem filtro" in text, "sem filtro: divide como o comum")
        ui.page.locator("#inspectRecipe select").select_option("placa_ferro")
        time.sleep(0.8)
        text = ui.inspect(3, 8, shot="30-filtro.png")
        check("Placa de Ferro sai só pela saída da esquerda" in text, "filtro escolhido aparece na inspeção")

        # esteira subterrânea virada para leste, com uma fornalha no meio
        check(ui.place("esteira_subterranea", 3, 11, rotation=1) and "entrada de túnel" in ui.last_hint,
              "primeira ponta: prévia fala da entrada")
        check(ui.place("fornalha", 5, 11), "fornalha no caminho")
        check(ui.place("esteira_subterranea", 8, 11, rotation=1, shot="31-tunel-preview.png")
              and "fecha o túnel (4 tiles por baixo)" in ui.last_hint, "segunda ponta: prévia diz que fecha o túnel")
        pg.keyboard.press("Escape")
        text = ui.inspect(3, 11)
        check("Entrada de túnel · passa por baixo de 4 tiles" in text, "inspeção da entrada")
        text = ui.inspect(8, 11, shot="32-tunel.png")
        check("Saída de túnel" in text, "inspeção da saída")
        check(ui.place("esteira_subterranea", 12, 11, rotation=1), "uma peça sozinha: " + repr(ui.last_hint))
        pg.keyboard.press("Escape")
        check("Sem par" in ui.inspect(12, 11), "peça sozinha: sem par")

        # esteira energizada: o motor do sandbox dá potência sem combustível
        check(ui.place("esteira", 9, 6, rotation=1), "constrói uma esteira")
        pg.keyboard.press("Escape")
        text = ui.inspect(9, 6)
        check("Velocidade: 2,0 tiles/s" in text and "25% mais rápido" in text, "sem poste: velocidade normal: " + repr(text))
        check(ui.place("poste", 10, 7), "poste ao lado: " + repr(ui.last_hint))
        check(ui.place("motor_vapor", 11, 7), "motor na área do poste: " + repr(ui.last_hint))
        text = ui.inspect(9, 6, shot="33-esteira-energizada.png")
        check("Velocidade: 2,5 tiles/s" in text and "Energizada: +25%" in text, "com energia: " + repr(text))
        check("Esteiras: 1 na área" in ui.inspect(10, 7), "o poste conta a esteira")
        ui.close()
        bad = [e for e in ui.errors if "/api/auth/me" not in e and "401" not in e]
        check(not bad, "sem erros no console: " + str(bad))
finally:
    stop_server(p)

print()
print(f"{len(failures)} falha(s)" if failures else "Tudo certo.", "Capturas em", OUT)
sys.exit(1 if failures else 0)
