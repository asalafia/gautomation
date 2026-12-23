"""
Teste de tela das metas: conta nova, entrega parcial e depois completa da primeira meta, com o estoque do
Núcleo posto pelo save. Capturas em tools/uitest/out.
"""
import json, sys, time
from ui import *

failures = []


def check(cond, what):
    print(("ok    " if cond else "FALHA ") + what)
    if not cond:
        failures.append(what)


def with_stock(stock):
    path = WORK + "/state.json"
    dump(path)
    s = json.load(open(path, encoding="utf-8"))
    s["research"]["stock"] = stock
    json.dump(s, open(path, "w", encoding="utf-8"), ensure_ascii=False)
    load(path)


fresh()
fast = "--gautomation.save-every-seconds=1"
p = start_server(fast)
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
        time.sleep(2.5)
        check(pg.inner_text("#worldLevel") == "1", "começa no nível 1")
        check("Base de Operações · 0%" in pg.inner_text("#goalStatus"), "meta aparece no painel do alto")
        pg.keyboard.press("p")
        check(pg.is_disabled("[data-goal]"), "sem estoque, Entregar fica apagado")
        ui.close()
        stop_server(p)

        with_stock({"minerio_ferro": 120, "carvao": 40})
        p = start_server(fast)
        ui = UI(pw)
        pg = ui.page
        ui.login()
        pg.keyboard.press("p")
        pg.click("[data-goal]")
        pg.wait_for_function("game.goals.delivered.minerio_ferro === 100", timeout=5000)
        check("140 itens entregues à meta" in pg.inner_text("#toast"), "aviso da entrega parcial")
        check(pg.inner_text("#worldLevel") == "1", "entrega parcial não sobe o nível")
        pg.screenshot(path=OUT + "/40-meta-parcial.png")
        time.sleep(2.5)
        ui.close()
        stop_server(p)

        with_stock({"minerio_cobre": 50, "carvao": 60, "madeira": 50})
        p = start_server(fast)
        ui = UI(pw)
        pg = ui.page
        ui.login()
        check(ui.ev("game.goals.delivered.minerio_ferro") == 100, "a entrega parcial ficou no save")
        capacity = ui.ev("game.me.capacity")
        pg.keyboard.press("p")
        pg.click("[data-goal]")
        pg.wait_for_function("game.goals.level === 2", timeout=5000)
        time.sleep(0.5)
        check("Nível 2! Meta cumprida: Base de Operações" in pg.inner_text("#toast"), "aviso do nível")
        check("Metalurgia a Vapor" in pg.inner_text("#goalStatus"), "a próxima meta aparece")
        check(ui.ev("game.me.capacity") == capacity + 25, "recompensa: mochila maior")
        pg.screenshot(path=OUT + "/41-nivel-2.png")
        bad = [e for e in ui.errors if "/api/auth/me" not in e and "401" not in e]
        check(not bad, "sem erros no console: " + str(bad))
        ui.close()
finally:
    stop_server(p)

print()
print(f"{len(failures)} falha(s)" if failures else "Tudo certo.", "Capturas em", OUT)
sys.exit(1 if failures else 0)
