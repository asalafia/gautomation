"""
Teste de tela da usina nuclear e das micro-ondas: a usina sem água, com água e com restos (combustível posto pelo
save), e um enlace entre duas subestações. Capturas em tools/uitest/out.
"""
import json, sys, time
from ui import *

failures = []


def check(cond, what):
    print(("ok    " if cond else "FALHA ") + what)
    if not cond:
        failures.append(what)


def edit(change):
    path = WORK + "/state.json"
    dump(path)
    s = json.load(open(path, encoding="utf-8"))
    change(s)
    json.dump(s, open(path, "w", encoding="utf-8"), ensure_ascii=False)
    load(path)


def state_of(s, machine, nth=0):
    ids = [b["id"] for b in s["buildings"] if b["machine"] == machine]
    return next(x for x in s["states"] if x["id"] == ids[nth])


fresh()
fast = "--gautomation.save-every-seconds=1"
p = start_server(fast, "--gautomation.unlock-all=true")
try:
    with sync_playwright() as pw:
        # 1. constrói de graça no sandbox
        ui = UI(pw)
        pg = ui.page
        pg.goto(URL)
        pg.wait_for_selector("#login:not(.hidden)")
        pg.fill("#loginName", "tester")
        pg.fill("#loginPass", "senha123")
        pg.click("#btnRegister")
        pg.wait_for_function("game.me && game.me.x !== undefined", timeout=15000)
        time.sleep(1.5)
        check(ui.place("usina_nuclear", 3, 4), "constrói a usina: " + ui.last_hint)
        check(ui.place("tanque", 3, 8), "tanque encostado: " + ui.last_hint)
        check(ui.place("subestacao", 8, 4), "subestação ao lado: " + ui.last_hint)
        check(ui.place("estacao_microondas", 7, 8), "estação na área dela: " + ui.last_hint)
        pg.wait_for_function("game.powerLines.nodes.some(n => n[3])", timeout=5000)
        check(ui.place("estacao_microondas", 14, 8, shot="60-microondas-preview.png")
              and "liga à estação" in ui.last_hint and "fora da área de uma subestação" in ui.last_hint,
              "segunda estação: " + ui.last_hint)
        check(ui.place("subestacao", 14, 4), "subestação da outra ponta: " + ui.last_hint)
        pg.wait_for_function("game.powerLines.lines.some(l => l[4])", timeout=5000)
        check(True, "o enlace aparece na tela")
        text = ui.inspect(7, 8, shot="61-microondas.png")
        check("2 estações" in text and "15% se perde" in text and "de até 1000 MW" in text, "inspeção da estação: " + repr(text))
        time.sleep(2.5)
        ui.close()
        stop_server(p)

        # 2. fora do sandbox: combustível, mas sem água
        def fuel(s):
            s["research"]["completed"] = ["*"]
            state_of(s, "usina_nuclear")["fuel"] = {"combustivel_nuclear": 2}
        edit(fuel)
        p = start_server(fast)
        ui = UI(pw)
        pg = ui.page
        ui.login()
        text = ui.inspect(3, 4, shot="62-sem-agua.png")
        check("Sem resfriamento" in text and "40/s a plena carga" in text, "sem água, a usina avisa: " + repr(text))
        time.sleep(2.5)
        ui.close()
        stop_server(p)

        # 3. água no tanque
        def water(s):
            t = state_of(s, "tanque")
            t["fluid"], t["amount"] = "agua", 4000.0
        edit(water)
        p = start_server(fast)
        ui = UI(pw)
        pg = ui.page
        ui.login()
        text = ui.inspect(3, 4, shot="63-com-agua.png")
        check("80 Água" in text and "1× Combustível Usado" in text, "com água, queima e deixa resto: " + repr(text))
        pg.click('#inspectBody [data-action="take"]')
        pg.wait_for_function("game.me.backpack.combustivel_usado === 1", timeout=5000)
        check(True, "pega o combustível usado para a mochila")
        text = ui.inspect(8, 4)
        check("12 MW" in text, "a linha tem os 12 MW da usina: " + repr(text))
        bad = [e for e in ui.errors if "/api/auth/me" not in e and "401" not in e]
        check(not bad, "sem erros no console: " + str(bad))
        ui.close()
finally:
    stop_server(p)

print()
print(f"{len(failures)} falha(s)" if failures else "Tudo certo.", "Capturas em", OUT)
sys.exit(1 if failures else 0)
