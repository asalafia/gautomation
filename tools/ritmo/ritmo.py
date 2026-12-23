"""
Ritmo do jogo: simula uma pessoa jogando sozinha do zero até a última meta, com os números de data/base, e mostra
quanto dura cada tier, o que segura cada pesquisa e quantas máquinas são construídas.

    python tools/ritmo/ritmo.py            # resumo dos dois perfis
    python tools/ritmo/ritmo.py iniciante  # só um
    python tools/ritmo/ritmo.py --escala=1,2,2,3,3   # experimenta outros custos de pesquisa e meta, por tier
    python tools/ritmo/ritmo.py --detalhe  # também cada pesquisa e as máquinas de cada tier

É um modelo da economia, não do mapa: os itens ficam num estoque só, sem vazão de esteira ou tubo; a distância e o
desenho da fábrica entram como tempo por máquina (PERFIS). As jazidas têm riqueza 1. As taxas das máquinas, a energia,
os combustíveis, os efeitos e os custos são os dos dados. Serve para comparar tiers e achar gargalos, não para prever
minutos exatos.
"""
import json, os, sys
from collections import defaultdict

DATA = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "data", "base")

# montar: segundos para pôr e ligar uma máquina; linha: a mais na primeira máquina de cada receita (andar, desenhar);
# distraido: fração do tempo perdida pensando; paciencia: só amplia se poupar tantas vezes o tempo de construir
PERFIS = {
    "experiente": dict(montar=30, linha=90, distraido=0.15, paciencia=3),
    "iniciante": dict(montar=75, linha=300, distraido=0.4, paciencia=6),
}
LIGACAO = {"minerio_ferro": 15}            # esteiras ou tubos de cada máquina
LONGE = {"extrair_petroleo": 120, "extrair_gas": 120}   # minério de ferro a mais em tubos até a jazida
GERADORES = ["gerador_combustivel", "turbina_gas", "motor_vapor"]
FORA = {"vapor_metano", "minerar_uranio", "enriquecer_uranio", "combustivel_nuclear", "reprocessar_combustivel"}
LIMITE_H = 60


def carregar():
    d = {}
    for f in ("recipes", "machines", "tech_tree", "goals"):
        with open(os.path.join(DATA, f + ".json"), encoding="utf-8") as fh:
            d[f] = {o["id"]: o for o in json.load(fh)}
    esc = next((a.split("=")[1].split(",") for a in sys.argv if a.startswith("--escala=")), None)
    if esc:   # experimenta multiplicar pesquisas e metas de cada tier, sem mexer nos dados
        for o in list(d["tech_tree"].values()) + list(d["goals"].values()):
            custo = o.get("cost") or o.get("deliver") or {}
            for k in custo:
                custo[k] *= float(esc[o["tier"] - 1])
    return d


class Jogo:
    def __init__(self, dados, perfil):
        self.d, self.p = dados, perfil
        self.R = {k: r for k, r in dados["recipes"].items() if k not in FORA}
        self.M, self.T = dados["machines"], dados["tech_tree"]
        self.mao = {next(iter(r["outputs"])): r for r in self.R.values() if r["category"] == "coleta_manual"}
        self.presas_m = {m for t in self.T.values() for m in t.get("unlocks", {}).get("machines", [])}
        self.presas_r = {r for t in self.T.values() for r in t.get("unlocks", {}).get("recipes", [])}
        self.t = 0.0
        self.stock = defaultdict(float)
        self.maq = defaultdict(int)         # (receita, máquina) → quantas
        self.ger = defaultdict(int)
        self.feitas, self.metas = {"coleta_manual"}, set()
        self.sat = 1.0
        self.gargalo = defaultdict(float)
        self.ordem = self.topologica()
        self.log, self.obra = [], None
        self.livre_em = 0.0
        self.pagos = defaultdict(float)
        self.coletado = 0.0
        self.causas = defaultdict(lambda: defaultdict(float))

    # ---------- dados ----------
    def topologica(self):
        """Receitas automáticas, produtoras antes de consumidoras."""
        rs = [r for r in self.R.values() if r["category"] != "coleta_manual"]
        faz = defaultdict(list)
        for r in rs:
            for o in r["outputs"]:
                faz[o].append(r["id"])
        out, vis = [], set()

        def v(rid):
            if rid in vis:
                return
            vis.add(rid)
            for i in self.R[rid].get("inputs", {}):
                for q in faz[i]:
                    v(q)
            out.append(rid)
        for r in rs:
            v(r["id"])
        return out

    def bonus(self, tipo):
        fontes = [self.T[t].get("unlocks", {}).get("effects", []) for t in self.feitas]
        fontes += [self.d["goals"][g]["effects"] for g in self.metas]
        return sum(e["value"] for es in fontes for e in es if e["type"] == tipo)

    def liberada(self, tipo, i):
        presas = self.presas_m if tipo == "machines" else self.presas_r
        return i not in presas or any(i in self.T[t].get("unlocks", {}).get(tipo, []) for t in self.feitas)

    def melhor(self, rid):
        """A máquina liberada mais rápida para a receita."""
        c = self.R[rid]["category"]
        op = [m for m in self.M.values() if c in m["categories"] and not m.get("virtual") and self.liberada("machines", m["id"])]
        return max(op, key=lambda m: m.get("speed", 1), default=None)

    def taxa(self, rid, mid):
        """Ciclos por segundo de uma máquina com energia."""
        r = self.R[rid]
        b = self.bonus("extraction_speed" if "resource" in r else "processing_speed")
        return self.M[mid].get("speed", 1) * (1 + b) / r["time"]

    def capacidade(self, rid, sat=True):
        return sum(n * self.taxa(r, m) * (self.sat if sat and self.M[m].get("power") else 1)
                   for (r, m), n in self.maq.items() if r == rid)

    # ---------- demanda ----------
    def precisa(self, pedido):
        """Ciclos de cada receita (e itens à mão) para ter `pedido`, descontando o estoque."""
        dem, est = defaultdict(float), dict(self.stock)
        for k, v in pedido.items():
            dem[k] += v
        ciclos, falta = {}, {}
        usada = set()
        for rid in reversed(self.ordem):
            r = self.R[rid]
            # o fio vem da trefiladora até haver uma montadora de fio
            if rid == ("trefilar_cobre" if self.capacidade("fio_cobre", False) else "fio_cobre"):
                continue
            if all(o in self.mao for o in r["outputs"]) and not self.liberada("recipes", rid):
                continue   # ainda só à mão
            n = max((dem[o] - est.get(o, 0)) / q for o, q in r["outputs"].items())
            if n > 1e-9:
                ciclos[rid] = n
                usada.add(rid)
                for i, q in r.get("inputs", {}).items():
                    dem[i] += n * q
        for i in self.mao:
            f = dem[i] - est.get(i, 0)
            if f > 1e-9:
                falta[i] = f
        return ciclos, falta

    # ---------- física ----------
    def passo(self, dt, agora, tier):
        # energia: a carga das máquinas que têm o que fazer
        carga = sum(n * self.M[m].get("power", 0) for (r, m), n in self.maq.items() if r in tier or r in agora)
        self.carga = carga
        oferta, eff = 0, 1 + self.bonus("fuel_efficiency")
        if carga:
            resto = carga
            for g in GERADORES:
                if not self.ger[g] or resto <= 0:
                    continue
                fuel, seg = next(iter(self.M[g]["fuel"].items()))
                usa = min(resto, self.ger[g] * self.M[g]["power"])
                gasto = usa / self.M[g]["power"] * dt / (seg * eff)
                ok = min(1, self.stock[fuel] / gasto) if gasto else 1
                self.stock[fuel] -= gasto * ok
                oferta += usa * ok
                resto -= usa * ok
            self.sat = oferta / carga
        else:
            self.sat = 1
        folga = {}
        for fase, ciclos in ((0, agora), (1, tier)):
            for rid in self.ordem:
                quer = ciclos.get(rid, 0)
                if quer <= 0:
                    continue
                r = self.R[rid]
                cap = folga.get(rid)
                if cap is None:
                    cap = self.capacidade(rid) * dt
                n = min(cap, quer)
                for i, q in r.get("inputs", {}).items():
                    livre = self.stock[i] - (self.reserva.get(i, 0) if fase else 0)
                    n = min(n, max(0, livre) / q)
                folga[rid] = cap - n
                if n <= 0:
                    continue
                for i, q in r.get("inputs", {}).items():
                    self.stock[i] -= n * q
                for o, q in r["outputs"].items():
                    self.stock[o] = min(100_000, self.stock[o] + n * q)
                # combustível das mineradoras e trefiladoras: carvão
                for (rr, m), k in self.maq.items():
                    if rr == rid and "carvao" in self.M[m].get("fuel", {}):
                        seg = n / self.taxa(rid, m) / max(1, sum(c for (a, _), c in self.maq.items() if a == rid)) * k
                        self.stock["carvao"] = max(0, self.stock["carvao"] - seg / (self.M[m]["fuel"]["carvao"] * eff))
        self.t += dt

    # ---------- decisões ----------
    def pedido_tier(self, alvos):
        ped = defaultdict(float)
        for a in alvos:
            for k, v in a.items():
                ped[k] += v
        return ped

    def combustivel(self):
        """O que os geradores gastam em 10 minutos na carga atual."""
        ped, resto = defaultdict(float), getattr(self, "carga", 0)
        for g in GERADORES:
            if self.ger[g] and resto > 0:
                fuel, seg = next(iter(self.M[g]["fuel"].items()))
                usa = min(resto, self.ger[g] * self.M[g]["power"])
                ped[fuel] += usa / self.M[g]["power"] / seg * 600
                resto -= usa
        return ped

    def custo(self, mid, rid=None):
        c = defaultdict(float)
        for k, v in list(self.M[mid]["cost"].items()) + list(LIGACAO.items()):
            c[k] += v
        if self.M[mid].get("power"):
            for k, v in self.M["poste"]["cost"].items():
                c[k] += v
        if rid and not any(r == rid for r, _ in self.maq):
            c["minerio_ferro"] += LONGE.get(rid, 0)
        return c

    def possivel(self, pedido):
        """Se tudo o que `pedido` precisa já tem receita e máquina liberadas (ou sai à mão)."""
        ciclos, _ = self.precisa(pedido)
        return all(self.liberada("recipes", r) and self.melhor(r) for r in ciclos
                   if not all(o in self.mao for o in self.R[r]["outputs"]))

    def proxima_obra(self, agora, tier):
        """A melhor obra; se o custo dela pede uma receita ainda sem máquina, essa máquina vem antes."""
        o, vistos = self.escolher_obra(agora, tier), set()
        while o:
            ciclos, _ = self.precisa(self.custo(o[2], o[1]))
            falta = [q for q in self.ordem if q in ciclos and self.capacidade(q, False) == 0 and q not in vistos
                     and not all(i in self.mao for i in self.R[q]["outputs"])]
            if not falta or falta[0] == o[1]:
                return o
            vistos.add(falta[0])
            o = ("maq", falta[0], self.melhor(falta[0])["id"])
        return None

    def escolher_obra(self, agora, tier):
        """(tipo, receita, máquina) da próxima construção, ou None."""
        tudo = dict(tier)
        for r, n in agora.items():
            tudo[r] = max(tudo.get(r, 0), n)
        op = []
        for rid, n in tudo.items():
            if rid == "trefilar_cobre" and self.capacidade(rid) and any(self.ger.values()) and self.liberada("recipes", "fio_cobre"):
                rid = "fio_cobre"   # com energia, em vez de outra trefiladora, a montadora
            if not self.liberada("recipes", rid):
                continue
            m = self.melhor(rid)
            if not m or (m.get("power") and not (self.liberada("machines", "motor_vapor"))):
                continue
            if not self.possivel(self.custo(m["id"], rid)):
                continue
            cap = self.capacidade(rid, False)
            if cap == 0:
                if rid in agora:
                    op.append((1e12 - self.ordem.index(rid), "maq", rid, m["id"]))
                else:
                    op.append((n / self.taxa(rid, m["id"]), "maq", rid, m["id"]))
                continue
            espera = n / cap
            ganho = espera - n / (cap + self.taxa(rid, m["id"]))
            if ganho > self.p["paciencia"] * self.p["montar"]:
                op.append((espera, "maq", rid, m["id"]))
        if not op:
            return None
        _, tipo, rid, mid = max(op)
        pot = sum(self.ger[g] * self.M[g]["power"] for g in GERADORES)
        usa = sum(n * self.M[m].get("power", 0) for (_, m), n in self.maq.items()) + self.M[mid].get("power", 0)
        if self.M[mid].get("power") and usa > pot:
            for g in GERADORES:
                fuel = next(iter(self.M[g]["fuel"]))
                if self.liberada("machines", g) and self.possivel(self.custo(g)) and self.possivel({fuel: 1}):
                    return ("ger", None, g)
        return (tipo, rid, mid)

    def preferencia(self, t):
        """Ordem das pesquisas: primeiro as que automatizam uma extração, depois as mais baratas."""
        extrai = any("resource" in self.d["recipes"][r] for r in self.T[t].get("unlocks", {}).get("recipes", []))
        ciclos, falta = self.precisa(self.T[t]["cost"])
        return not extrai, sum(ciclos.values()) + sum(falta.values()), t

    def jogar(self):
        for tier in range(1, 6):
            t0, n0 = self.t, sum(self.maq.values()) + sum(self.ger.values())
            pend = {i for i, x in self.T.items() if x["tier"] == tier and i not in self.feitas and i not in PULAR}
            meta = next(g for g in self.d["goals"].values() if g["tier"] == tier)
            while pend or meta["id"] not in self.metas:
                disp = [i for i in pend if set(self.T[i].get("requires", [])) <= self.feitas and self.possivel(self.T[i]["cost"])]
                if disp:
                    alvo = min(disp, key=self.preferencia)
                    pede = self.T[alvo]["cost"]
                elif not pend:
                    alvo, pede = meta["id"], meta["deliver"]
                else:
                    raise SystemExit(f"Beco sem saída no tier {tier}: {sorted(pend)}")
                ini = self.t
                segura = defaultdict(float)
                self.ate(pede, [self.T[i]["cost"] for i in pend if i != alvo] + [meta["deliver"]], segura)
                for k, v in pede.items():
                    self.stock[k] -= v
                if alvo in pend:
                    pend.discard(alvo)
                    self.feitas.add(alvo)
                else:
                    self.metas.add(alvo)
                pior = max(segura, key=segura.get) if segura else "-"
                self.log.append((tier, alvo, self.t - ini, pior))
                for k, v in segura.items():
                    self.causas[tier][k] += v
            fim = defaultdict(int)
            for (r, m), n in self.maq.items():
                fim[r] += n
            yield tier, self.t - t0, sum(self.maq.values()) + sum(self.ger.values()) - n0, dict(fim), dict(self.ger)

    def ate(self, pede, resto, segura):
        """Joga até o estoque pagar `pede`."""
        dt = 2.0
        while any(self.stock[k] < v - 1e-6 for k, v in pede.items()):
            if self.t > LIMITE_H * 3600:
                raise SystemExit(f"Passou de {LIMITE_H} h tentando {dict(pede)}; estoque "
                                 f"{ {k: round(self.stock[k]) for k in pede} }; obra {self.obra}")
            fuel = self.combustivel()
            tier, _ = self.precisa(self.pedido_tier([pede, *resto, fuel, {"carvao": 30}]))
            if self.obra is None and self.t >= self.livre_em:
                agora, _ = self.precisa(self.pedido_tier([pede, fuel]))
                o = self.proxima_obra(agora, tier)
                if o:
                    self.obra = (*o, self.custo(o[2], o[1]))
            obra_c = self.obra[3] if self.obra else {}
            urg = self.pedido_tier([obra_c, fuel]) if self.obra else self.pedido_tier([pede, fuel])
            agora, falta = self.precisa(urg)
            self.reserva = urg
            if self.obra and self.t >= self.livre_em and all(self.stock[k] >= v for k, v in obra_c.items()):
                tipo, rid, mid, _ = self.obra
                for k, v in obra_c.items():
                    self.stock[k] -= v
                nova = tipo == "maq" and not any(r == rid for r, _ in self.maq)
                gasto = (self.p["montar"] + (self.p["linha"] if nova else 0)) / (1 - self.p["distraido"])
                self.livre_em = self.t + gasto
                if tipo == "maq":
                    self.maq[(rid, mid)] += 1
                else:
                    self.ger[mid] += 1
                self.obra = None
            elif self.t >= self.livre_em:
                if not falta and not self.obra:
                    _, falta = self.precisa(self.pedido_tier([pede, *resto]))
                if falta:   # mãos livres: coleta o que mais demora a chegar pelas máquinas
                    def espera(i):
                        cap = sum(self.capacidade(r) for r in self.ordem if i in self.R[r]["outputs"])
                        return falta[i] / (cap + 1e-3)
                    i = max(falta, key=espera)
                    r = self.mao[i]
                    n = min(falta[i], dt / r["time"] * (1 + self.bonus("extraction_speed")) * (1 - self.p["distraido"]) * 0.8)
                    self.stock[i] += n
                    self.coletado += n
            lentas = {r: n / max(1e-9, self.capacidade(r)) for r, n in agora.items() if self.liberada("recipes", r)}
            if self.t < self.livre_em:
                segura["construir"] += dt
            elif self.sat < 0.9:
                segura["energia"] += dt
            elif falta and (not lentas or max(lentas.values()) > 1e8):
                segura["coleta à mão"] += dt
            elif lentas:
                segura[max(lentas, key=lentas.get)] += dt
            self.passo(dt, agora, tier)


# não fazem falta para chegar ao fim; ficam de fora da conta
PULAR = {"energia_nuclear", "microondas", "usina_fusao"}


def hm(s):
    return f"{int(s // 3600)}h{int(s % 3600 // 60):02d}"


def main():
    detalhe = "--detalhe" in sys.argv
    dados = carregar()
    so = [a for a in sys.argv[1:] if a in PERFIS]
    for nome, perfil in PERFIS.items():
        if so and nome not in so:
            continue
        j = Jogo(dados, perfil)
        print(f"== {nome}")
        for tier, dur, novas, maq, ger in j.jogar():
            causas = sorted(j.causas[tier].items(), key=lambda x: -x[1])[:4]
            print(f"tier {tier}: {hm(dur)}  (total {hm(j.t)}), {novas} máquinas novas; esperando: "
                  + ", ".join(f"{c} {round(100 * v / dur)}%" for c, v in causas), flush=True)
            if detalhe:
                for _, a, s, p in (x for x in j.log if x[0] == tier):
                    print(f"      {hm(s)}  {a}  [{p}]")
                print("      máquinas:", ", ".join(f"{r} {n}" for r, n in sorted(maq.items(), key=lambda x: -x[1])),
                      "| geradores:", {k: v for k, v in ger.items() if v})
        print(f"coletado à mão: {j.coletado:.0f} itens")


if __name__ == "__main__":
    main()
