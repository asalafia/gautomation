"""Controle do jogo no navegador (Playwright com o Chrome instalado, sem janela)."""
import time
from playwright.sync_api import sync_playwright
from common import *

class UI:
    def __init__(self, pw):
        self.b = pw.chromium.launch(channel="chrome", headless=True)
        self.page = self.b.new_page(viewport={"width": 1400, "height": 900})
        self.errors = []
        self.last_hint = ""
        self.page.on("console", lambda m: self.errors.append(m.text) if m.type == "error" else None)
        self.page.on("pageerror", lambda e: self.errors.append("PAGEERROR " + str(e)))
        self.page.on("response", lambda r: self.errors.append(f"{r.status} {r.url}") if r.status >= 400 else None)

    def login(self, name="tester", pw="senha123"):
        pg = self.page
        pg.goto(URL)
        pg.wait_for_selector("#login:not(.hidden)")
        pg.fill("#loginName", name); pg.fill("#loginPass", pw)
        pg.click("#btnLogin")
        pg.wait_for_function("game.me && game.me.x !== undefined", timeout=15000)
        time.sleep(1.5)

    def ev(self, js, arg=None):
        return self.page.evaluate(js, arg)

    def screen_for(self, machine, ox, oy):
        """Ponto da tela que faz a prévia de `machine` cair com origem (ox, oy)."""
        return self.ev("""([m, ox, oy]) => {
            for (let ty = oy - 3; ty <= oy + 3; ty++) for (let tx = ox - 3; tx <= ox + 3; tx++) {
                const p = placementAt(tx, ty);
                if (p.x === ox && p.y === oy) { const s = worldToScreen(tx + 0.5, ty + 0.5); return [s.x, s.y]; }
            }
            return null; }""", [machine, ox, oy])

    def tool(self, machine):
        if self.ev("m => game.tool === m", machine):
            return   # clicar de novo na mesma ferramenta a desligaria
        kind = self.ev("m => game.machines[m].kind", machine)
        self.page.click(f'#toolTabs [data-kind="{kind}"]')
        self.page.click(f'#toolRow [data-tool="{machine}"]')

    def place(self, machine, ox, oy, shot=None, rotation=0):
        self.tool(machine)
        self.ev("r => { game.rotation = r; }", rotation)
        xy = self.screen_for(machine, ox, oy)
        assert xy, (machine, ox, oy)
        self.page.mouse.move(*xy)
        time.sleep(0.2)
        hint = self.page.inner_text("#toolHint")
        self.last_hint = hint
        if shot: self.page.screenshot(path=OUT + "/" + shot)
        before = self.ev("game.buildings.size")
        self.page.mouse.click(*xy)
        try:
            self.page.wait_for_function(f"game.buildings.size > {before}", timeout=3000)
            ok = True
        except Exception:
            ok = False
            self.last_hint += " | aviso na tela: " + self.page.inner_text("#toast")
        return ok

    def building_at(self, x, y):
        return self.ev("([x, y]) => game.occupied.get(key(x, y)) ?? null", [x, y])

    def inspect(self, x, y, shot=None, wait=1.0):
        self.page.keyboard.press("Escape")
        s = self.ev("([x, y]) => { const p = worldToScreen(x + 0.5, y + 0.5); return [p.x, p.y]; }", [x, y])
        covered = self.ev("([px, py]) => document.elementFromPoint(px, py)?.id !== 'view'", s)
        if covered:   # um painel cobre o tile: seleciona direto, como o clique faria
            self.ev("([x, y]) => select(game.occupied.get(key(x, y)) ?? null)", [x, y])
        else:
            self.page.mouse.click(*s)
        time.sleep(wait)
        text = self.page.inner_text("#inspect")
        if shot: self.page.screenshot(path=OUT + "/" + shot)
        return text

    def close(self):
        self.b.close()
