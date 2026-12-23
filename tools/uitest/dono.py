"""
Teste de tela do dono das construções: dois jogadores no mesmo mundo, a recusa sem permissão, a permissão dada pela
tela e a remoção depois dela. Capturas em tools/uitest/out.
"""
import sys, time
from ui import *

failures = []


def check(cond, what):
    print(("ok    " if cond else "FALHA ") + what)
    if not cond:
        failures.append(what)


def register(ui, name):
    pg = ui.page
    pg.goto(URL)
    pg.wait_for_selector("#login:not(.hidden)")
    pg.fill("#loginName", name)
    pg.fill("#loginPass", "senha123")
    pg.click("#btnRegister")
    pg.wait_for_function("game.me && game.me.x !== undefined && game.people.me !== null", timeout=15000)
    time.sleep(1.5)


def remove(ui, x, y):
    """Clica no tile com a ferramenta de remover; devolve a dica mostrada antes do clique."""
    pg = ui.page
    pg.keyboard.press("Escape")
    pg.click("#btnRemove")
    xy = ui.ev("([x, y]) => { const p = worldToScreen(x + 0.5, y + 0.5); return [p.x, p.y]; }", [x, y])
    pg.mouse.move(*xy)
    time.sleep(0.3)
    hint = pg.inner_text("#toolHint")
    pg.mouse.click(*xy)
    return hint


fresh()
p = start_server("--gautomation.unlock-all=true")
try:
    with sync_playwright() as pw:
        chefe, ana, bia = UI(pw), UI(pw), UI(pw)
        register(chefe, "chefe")   # a primeira conta é administradora: não serve para testar a recusa
        register(ana, "ana")
        register(bia, "bia")
        check(ana.place("fornalha", 4, 5), "ana constrói: " + ana.last_hint)
        bia.page.wait_for_function("game.occupied.has(key(4, 5))", timeout=5000)

        text = ana.inspect(4, 5)
        check("Dono: você" in text, "ana vê que é dela: " + repr(text))
        text = bia.inspect(4, 5, shot="70-sem-permissao.png")
        check("Dono: ana" in text and "não tem permissão" in text, "bia vê o dono: " + repr(text))
        check(bia.ev("document.querySelector('#inspectRecipe select').disabled"), "bia não troca a receita")

        hint = remove(bia, 4, 5)
        check("é de ana" in hint, "a dica avisa antes: " + repr(hint))
        time.sleep(0.5)
        toast = bia.page.inner_text("#toast")
        check("não deu permissão" in toast and bia.building_at(4, 5) is not None, "o servidor recusa: " + repr(toast))

        ana.page.click("#btnPeople")
        ana.page.click("#people label:has-text('bia') input")
        bia.page.wait_for_function("game.people.list.some(p => p.name === 'ana' && p.allowsMe)", timeout=5000)
        ana.page.wait_for_function("game.people.list.some(p => p.name === 'bia' && p.trusted)", timeout=5000)
        ana.page.screenshot(path=OUT + "/71-permissoes.png")
        check(True, "ana dá permissão pela tela")
        text = bia.inspect(4, 5)
        check("não tem permissão" not in text, "bia passa a poder: " + repr(text))
        remove(bia, 4, 5)
        ana.page.wait_for_function("!game.occupied.has(key(4, 5))", timeout=5000)
        check(True, "bia remove, e some para ana")

        check(ana.place("fornalha", 4, 5), "ana constrói de novo")
        chefe.page.wait_for_function("game.occupied.has(key(4, 5))", timeout=5000)
        remove(chefe, 4, 5)
        chefe.page.wait_for_function("!game.occupied.has(key(4, 5))", timeout=5000)
        check(True, "a administração remove sem permissão")
        for ui in (chefe, ana, bia):
            bad = [e for e in ui.errors if "/api/auth/me" not in e and "401" not in e]
            check(not bad, "sem erros no console: " + str(bad))
            ui.close()
finally:
    stop_server(p)

print()
print(f"{len(failures)} falha(s)" if failures else "Tudo certo.", "Capturas em", OUT)
sys.exit(1 if failures else 0)
