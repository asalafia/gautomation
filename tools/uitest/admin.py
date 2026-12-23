"""
Teste de tela das ferramentas de administração: promover, rebaixar, passar construções, expulsar e bloquear, vistos
por quem administra e por quem sofre a ação. Capturas em tools/uitest/out.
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


def act(ui, name, button):
    """Clica num botão da linha do jogador no painel de administração (o confirm é aceito)."""
    ui.page.click(f"#admin .person:has(b:text-is('{name}')) button:text-is('{button}')")


fresh()
p = start_server("--gautomation.unlock-all=true")
try:
    with sync_playwright() as pw:
        chefe, ana, bia = UI(pw), UI(pw), UI(pw)
        for ui, name in ((chefe, "chefe"), (ana, "ana"), (bia, "bia")):
            ui.page.on("dialog", lambda d: d.accept())
            register(ui, name)
        check(ana.place("fornalha", 4, 5), "ana constrói: " + ana.last_hint)
        check(not ana.page.is_visible("#btnAdmin"), "ana não vê o botão de administração")

        pg = chefe.page
        pg.click("#btnAdmin")
        pg.wait_for_selector("#admin .person:has(b:text-is('ana')):has-text('1 construção')", timeout=5000)
        pg.screenshot(path=OUT + "/80-administracao.png")
        check(True, "o painel lista as contas e as construções")

        pg.select_option("#admin .person:has(b:text-is('ana')) select", label="bia")
        bia.page.wait_for_function("game.buildings.size === 1 && [...game.buildings.values()][0].owner === game.people.me", timeout=5000)
        check("Dono: você" in bia.inspect(4, 5), "a construção passou para bia")
        check("não tem permissão" in ana.inspect(4, 5), "e ana já não pode mexer nela")

        act(chefe, "ana", "Tornar administrador")
        ana.page.wait_for_selector("#btnAdmin", state="visible", timeout=5000)
        check(True, "ana promovida vê o botão na hora")
        act(chefe, "ana", "Tirar da administração")
        ana.page.wait_for_selector("#btnAdmin", state="hidden", timeout=5000)
        check(True, "ana rebaixada deixa de ver")

        pg.wait_for_selector("#admin .person:has(b:text-is('chefe')) button")
        act(chefe, "chefe", "Tirar da administração")
        pg.wait_for_selector("#toast:has-text('pelo menos um administrador')", timeout=5000)
        check(True, "a última pessoa da administração não sai")

        act(chefe, "ana", "Expulsar")
        ana.page.wait_for_selector("#login:not(.hidden)", timeout=8000)
        text = ana.page.inner_text("#loginError")
        check("desconectou você" in text, "ana expulsa vai para o login: " + repr(text))
        ana.page.fill("#loginPass", "senha123")
        ana.page.click("#btnLogin")
        ana.page.wait_for_function("game.me && game.me.x !== undefined", timeout=15000)
        check(True, "ana entra de novo")

        act(chefe, "bia", "Bloquear")
        bia.page.wait_for_selector("#login:not(.hidden)", timeout=8000)
        bia.page.fill("#loginPass", "senha123")
        bia.page.click("#btnLogin")
        bia.page.wait_for_function("document.getElementById('loginError').textContent.includes('bloqueou') && "
                                   "!document.getElementById('btnLogin').disabled", timeout=5000)
        bia.page.screenshot(path=OUT + "/81-bloqueada.png")
        check(bia.page.is_visible("#login"), "bia bloqueada não entra")
        pg.wait_for_selector("#admin .person:has(b:text-is('bia')):has-text('bloqueada')", timeout=5000)
        act(chefe, "bia", "Desbloquear")
        pg.wait_for_selector("#admin .person:has(b:text-is('bia')) button:text-is('Bloquear')", timeout=5000)
        bia.page.click("#btnLogin")
        bia.page.wait_for_function("game.me && game.me.x !== undefined", timeout=15000)
        check(True, "bia desbloqueada volta")

        for ui in (chefe, ana, bia):
            # 401, 403 e 409 são as recusas provocadas acima
            bad = [e for e in ui.errors if not any(c in e for c in ("401", "403", "409"))]
            check(not bad, "sem erros no console: " + str(bad))
            ui.close()
finally:
    stop_server(p)

print()
print(f"{len(failures)} falha(s)" if failures else "Tudo certo.", "Capturas em", OUT)
sys.exit(1 if failures else 0)
