"""
Teste de tela da energia (fase 1), de ponta a ponta, num mundo novo:
  1. cria a conta pela tela de login e salva;
  2. no save: toda a pesquisa feita, material na mochila e no Núcleo;
  3. pela tela: anda com o personagem e constrói tanque, motor a vapor, postes, acumulador e duas montadoras,
     conferindo os avisos da prévia e os painéis de inspeção;
  4. no save: vapor no tanque e placas na montadora; confere a rede funcionando.
Capturas em tools/uitest/out. Sai com erro se alguma verificação falhar.
"""
import json, sys, time
from ui import *

failures = []


def check(cond, what):
    print(("ok    " if cond else "FALHA ") + what)
    if not cond:
        failures.append(what)


fresh()

# 1. conta nova
p = start_server()
try:
    with sync_playwright() as pw:
        ui = UI(pw)
        pg = ui.page
        pg.goto(URL)
        pg.wait_for_selector("#login:not(.hidden)")
        pg.screenshot(path=OUT + "/01-login.png")
        pg.fill("#loginName", "tester")
        pg.fill("#loginPass", "senha123")
        pg.click("#btnRegister")
        pg.wait_for_function("game.me && game.me.x !== undefined", timeout=15000)
        time.sleep(1.5)
        pg.screenshot(path=OUT + "/02-inicio.png")
        check(ui.ev("game.me.capacity") == 100, "mochila começa com 100")
        pg.click("#btnSave")
        time.sleep(2)
        ui.close()
finally:
    stop_server(p)

# 2. pesquisa feita e material
dump(WORK + "/snap.json")
s = json.load(open(WORK + "/snap.json", encoding="utf-8"))
s["research"]["completed"] = ["*"]
s["research"]["stock"] = {"placa_ferro": 2000, "placa_cobre": 2000, "madeira": 1000, "minerio_ferro": 1000, "carvao": 1000}
s["avatars"][0]["backpack"] = {"placa_ferro": 120, "placa_cobre": 60, "madeira": 30, "minerio_ferro": 30, "enxofre": 10, "fio_cobre": 10}
json.dump(s, open(WORK + "/snap.json", "w", encoding="utf-8"))
load(WORK + "/snap.json")

# 3. construir pela tela (o personagem nasce em 0,3)
p = start_server()
try:
    with sync_playwright() as pw:
        ui = UI(pw)
        ui.login()
        pg = ui.page
        check(not ui.ev("game.research.unlockAll"), "fora do sandbox")
        check(ui.place("tanque", 3, 3), "constrói o tanque")
        check(ui.place("motor_vapor", 6, 3, shot="10-motor-preview.png") and "fora da área de postes" in ui.last_hint,
              "motor: prévia avisa que está fora da área de postes")
        check(ui.place("poste", 8, 2, shot="11-poste-preview.png") and "nenhum poste ao alcance" in ui.last_hint,
              "primeiro poste: prévia avisa que não liga a nada")
        check(ui.place("montadora_1", 9, 2) and "sem energia" not in ui.last_hint, "montadora dentro da área")
        check(ui.place("acumulador", 6, 0) and "fora da área" not in ui.last_hint, "acumulador dentro da área")
        pg.keyboard.press("Escape")
        pg.keyboard.down("d"); time.sleep(1.0); pg.keyboard.up("d")
        time.sleep(0.8)
        check(abs(ui.ev("game.me.x") - 2.7) < 0.15, "o tanque barra o personagem (para em x=2,7)")
        pg.keyboard.down("s"); time.sleep(0.7); pg.keyboard.up("s")      # contorna o tanque pelo sul
        pg.keyboard.down("d"); time.sleep(1.4); pg.keyboard.up("d")
        time.sleep(0.8)
        check(ui.ev("game.me.x") > 8, "contornando, o personagem anda para leste com D")
        check(ui.place("montadora_1", 14, 6, shot="12-montadora-preview.png") and "sem energia aqui" in ui.last_hint,
              "montadora longe: prévia avisa sem energia")
        check(ui.place("poste", 15, 2) and "liga a 1 poste" in ui.last_hint, "segundo poste liga ao primeiro")
        pg.keyboard.press("Escape")
        pg.mouse.move(700, 120)
        time.sleep(1)
        pg.screenshot(path=OUT + "/13-rede.png")
        for (x, y) in ((9, 2), (14, 6)):
            ui.inspect(x, y)
            pg.locator("#inspectRecipe select").select_option("engrenagem")
            time.sleep(0.5)
        text = ui.inspect(14, 6, shot="14-inspect-fora-da-rede.png")
        check("Fora da rede elétrica" in text and "Sem energia" in text, "montadora fora da rede: Sem energia")
        check(ui.place("poste", 15, 5), "terceiro poste alcança a montadora")
        text = ui.inspect(14, 6, shot="15-inspect-sem-gerador.png")
        check("rede dando 0%" in text and "3 postes" in text and "1 gerador" in text, "rede com 3 postes e o motor, sem vapor")
        text = ui.inspect(6, 3, shot="16-inspect-motor.png")
        check("Sem combustível" in text, "motor sem vapor: Sem combustível")
        pg.click("#btnSave")
        time.sleep(2)
        ui.close()
finally:
    stop_server(p)

# 4. vapor no tanque e placas na montadora
dump(WORK + "/snap.json")
s = json.load(open(WORK + "/snap.json", encoding="utf-8"))
ids = {(b["machine"], b["x"], b["y"]): b["id"] for b in s["buildings"]}
for st in s["states"]:
    if st["id"] == ids[("tanque", 3, 3)]:
        st["fluid"], st["amount"] = "vapor", 5000.0
    if st["id"] == ids[("montadora_1", 9, 2)]:
        st["inputs"] = {"placa_ferro": 200}
json.dump(s, open(WORK + "/snap.json", "w", encoding="utf-8"))
load(WORK + "/snap.json")

p = start_server()
try:
    with sync_playwright() as pw:
        ui = UI(pw)
        ui.login()
        time.sleep(2)
        text = ui.inspect(9, 2, shot="20-montadora-trabalhando.png")
        check("Trabalhando" in text and "rede dando 100%" in text and "150 kW usados de 900 kW" in text,
              "montadora trabalhando com 150 de 900 kW")
        text = ui.inspect(6, 3, shot="21-motor-trabalhando.png")
        check("Fornecendo 450 kW de 900 kW" in text, "motor fornece 150 kW à montadora e 300 kW ao acumulador")
        text = ui.inspect(6, 0, shot="22-acumulador.png")
        check("Carregando" in text and "300 kW" in text and "1 acumulador" in text, "acumulador carregando a 300 kW")
        time.sleep(6)
        text = ui.inspect(6, 3)
        check("Fornecendo 300 kW de 900 kW" in text, "saída da montadora cheia: o motor só carrega o acumulador")
        text = ui.inspect(3, 3)
        check("Vapor" in text, "o tanque continua com vapor")
        ui.close()
        bad = [e for e in ui.errors if "/api/auth/me" not in e and "401" not in e]
        check(not bad, "sem erros no console: " + str(bad))
finally:
    stop_server(p)

print()
print(f"{len(failures)} falha(s)" if failures else "Tudo certo.", "Capturas em", OUT)
sys.exit(1 if failures else 0)
