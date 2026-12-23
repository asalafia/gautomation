"use strict";

// ---------- estado ----------
const TILE = 32;            // pixels por tile em zoom 1
const MIN_ZOOM = 0.12, MAX_ZOOM = 4;
const canvas = document.getElementById("view");
const ctx = canvas.getContext("2d");
const camera = { x: 0, y: 0, zoom: 1 };   // x,y = posição do mundo (em tiles) no centro da tela
{
  // posição inicial opcional pela URL: ?x=100&y=-40&zoom=0.3
  const q = new URLSearchParams(location.search);
  for (const k of ["x", "y", "zoom"]) if (q.has(k) && !isNaN(+q.get(k))) camera[k] = +q.get(k);
  camera.zoom = Math.min(4, Math.max(0.12, camera.zoom));
}

const map = {
  seed: null,            // texto: um long não cabe exato num número JS
  chunkSize: 32,
  terrains: [],          // [{id, name, color}] na ordem dos índices do servidor
  terrainRgb: [],
  resources: {},         // id → {name, color, rgb}
  chunks: new Map(),     // "cx,cy" → {img, terrain, depositIndex, deposits}
  loading: false,
};

// Construções. A verdade está no servidor: o cliente só mostra o que recebe e envia pedidos.
const KIND_COLOR = { producao: "#c98a3a", fluidos: "#3a8fc9", quimica: "#9a5cc9", logistica: "#c9b83a",
  armazenamento: "#8a6a4a", pesquisa: "#4ac98a", energia: "#4ad0e0" };
const game = {
  machines: {},          // id → máquina (dos dados)
  extractable: {},       // máquina → Set de recursos que ela extrai (vazio = não é extratora)
  buildings: new Map(),  // id → {id, machine, x, y, rotation, owner}
  occupied: new Map(),   // "x,y" → id
  seqById: new Map(),    // id → seq da última mudança vista; dados mais velhos que isso são ignorados
  loadedChunks: new Set(),  // chunks cujas construções já vieram do servidor
  loading: false,
  tool: null,            // null, "remove" ou id de máquina
  rotation: 0,
  reqId: 0,
  materials: {},         // id → material (dos dados)
  recipes: {},           // id → receita (dos dados)
  itemColor: {},         // id de item → cor
  tps: 20,               // ticks por segundo do servidor (vem no welcome)
  // funcionamento da região vista, como chegou na última mensagem "state"
  factory: { machines: new Map(), belts: new Map(), storages: new Map(), pipes: new Map(), at: 0 },
  viewKey: null,         // última região pedida ao servidor
  viewSentAt: 0,
  selected: null,        // id da construção no painel de inspeção
  inspectOptionsKey: null,
  techs: {},             // id → pesquisa (dos dados)
  techOfMachine: {},     // máquina → pesquisa que a libera
  techOfRecipe: {},      // receita → pesquisa que a libera
  // pesquisa do mundo, como veio na última mensagem "research"
  research: { completed: new Set(), current: null, progress: {}, stock: {}, unlockAll: false },
  goalList: [],          // metas de entrega (dos dados), em ordem de tier
  // metas do mundo, como veio na última mensagem "goals"
  goals: { level: 1, completed: [], current: null, delivered: {} },
  // alta tensão do mundo todo, da mensagem "powerLines": nodes [[x, y, alcance, microondas]], lines [[x0, y0, x1, y1, microondas]]
  powerLines: { nodes: [], lines: [] },
  // jogadores do mundo e permissões, da mensagem "people": me = id do jogador, list [{id, name, trusted, allowsMe}]
  people: { me: null, open: false, list: [] },
  transfers: [],         // trocas de dono vistas: {seq, from, to}; corrigem respostas HTTP mais velhas que elas
  // o próprio personagem, como veio na última mensagem "me": {x, y, backpack, carried, capacity, collecting, progress, nearCore}
  me: null,
  avatars: [],           // personagens online na região vista: {name, x, y, collecting}
  follow: true,          // a câmera segue o personagem (arrastar solta; F volta)
  moveSent: "0,0",       // última direção enviada
};
// Mesmos valores do servidor (core/.../player/Avatar.java), para a prévia. O servidor decide de verdade.
const BUILD_REACH = 10, COLLECT_REACH = 2.5;

// Mesma ordem do enum Status do servidor (o "state" manda o índice).
const STATUS = [
  { id: "WORKING", label: "Trabalhando", color: "#7cc35a" },
  { id: "NO_RECIPE", label: "Sem receita", color: "#8b94a3" },
  { id: "NO_INPUT", label: "Esperando insumos", color: "#e0b43a" },
  { id: "OUTPUT_FULL", label: "Saída cheia", color: "#e86a5a" },
  { id: "NO_FUEL", label: "Sem combustível", color: "#c95ae0" },
  { id: "NO_POWER", label: "Sem energia", color: "#e0457a" },
  { id: "IDLE", label: "Sem consumo", color: "#8b94a3" },
  { id: "CHARGING", label: "Carregando", color: "#4ad0e0" },
  { id: "DISCHARGING", label: "Descarregando", color: "#e0b43a" },
  { id: "NO_COOLANT", label: "Sem resfriamento", color: "#3d8be0" },
];
const STATUS_BY_ID = Object.fromEntries(STATUS.map(s => [s.id, s]));
let ws = null;
let mouse = { x: 0, y: 0 };   // última posição do cursor na tela

// ---------- utilidades ----------
const key = (cx, cy) => `${cx},${cy}`;
const hexToRgb = h => [1, 3, 5].map(i => parseInt(h.slice(i, i + 2), 16));
const b64ToBytes = s => Uint8Array.from(atob(s), c => c.charCodeAt(0));
const scale = () => TILE * camera.zoom;
const escapeHtml = s => String(s).replace(/[&<>"']/g, c => `&#${c.charCodeAt(0)};`);
const itemName = id => (game.materials[id] || { name: id }).name;
const recipeName = id => (game.recipes[id] || { name: id }).name;
/** Cor de um item: a da jazida de onde ele sai, ou uma derivada do id. */
function itemColor(id) {
  if (!game.itemColor[id]) {
    let h = 0;
    for (const c of id) h = (h * 31 + c.charCodeAt(0)) | 0;
    game.itemColor[id] = `hsl(${(h >>> 0) % 360} 55% 62%)`;
  }
  return game.itemColor[id];
}
function screenToWorld(sx, sy) {
  return { x: camera.x + (sx - innerWidth / 2) / scale(), y: camera.y + (sy - innerHeight / 2) / scale() };
}
function worldToScreen(x, y) {
  return { x: (x - camera.x) * scale() + innerWidth / 2, y: (y - camera.y) * scale() + innerHeight / 2 };
}

/** Largura e altura ocupadas, já com a rotação (1 e 3 trocam os lados). */
function footprint(machineId, rotation) {
  const m = game.machines[machineId] || { width: 1, height: 1 };
  return rotation % 2 === 0 ? { w: m.width, h: m.height } : { w: m.height, h: m.width };
}

function resize() {
  const dpr = window.devicePixelRatio || 1;
  canvas.width = innerWidth * dpr;
  canvas.height = innerHeight * dpr;
  ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
}
addEventListener("resize", resize);
resize();

// ---------- chunks ----------
/** Cada chunk vira uma imagem de SIZE x SIZE pixels (1 pixel por tile), ampliada sem suavização ao desenhar. */
function buildChunkImage(terrain, depositIndex, deposits) {
  const n = map.chunkSize;
  const img = document.createElement("canvas");
  img.width = n; img.height = n;
  const g = img.getContext("2d");
  const data = g.createImageData(n, n);
  for (let i = 0; i < n * n; i++) {
    let rgb = map.terrainRgb[terrain[i]] || [255, 0, 255];
    const d = depositIndex[i];
    if (d !== 255) rgb = (map.resources[deposits[d].resource] || { rgb: [255, 0, 255] }).rgb;
    data.data.set([rgb[0], rgb[1], rgb[2], 255], i * 4);
  }
  g.putImageData(data, 0, 0);
  return img;
}

function visibleChunkRange() {
  const n = map.chunkSize;
  const tl = screenToWorld(0, 0), br = screenToWorld(innerWidth, innerHeight);
  return {
    cx0: Math.floor(tl.x / n), cy0: Math.floor(tl.y / n),
    cx1: Math.floor(br.x / n), cy1: Math.floor(br.y / n),
  };
}

/** Retângulo (máx. 16x16) que cobre os chunks visíveis que ainda faltam; null se nenhum. */
function missingRange(isLoaded) {
  const r = visibleChunkRange();
  let cx0 = Infinity, cy0 = Infinity, cx1 = -Infinity, cy1 = -Infinity;
  for (let cy = r.cy0; cy <= r.cy1; cy++) {
    for (let cx = r.cx0; cx <= r.cx1; cx++) {
      if (isLoaded(key(cx, cy))) continue;
      cx0 = Math.min(cx0, cx); cy0 = Math.min(cy0, cy);
      cx1 = Math.max(cx1, cx); cy1 = Math.max(cy1, cy);
    }
  }
  if (cx0 === Infinity) return null;
  return { cx0, cy0, cx1: Math.min(cx1, cx0 + 15), cy1: Math.min(cy1, cy0 + 15) };
}

/** Busca, um lote por vez, os chunks visíveis ainda não carregados. */
async function loadMissingChunks() {
  if (map.loading || map.seed === null) return;
  const m = missingRange(k => map.chunks.has(k));
  if (!m) return;
  const { cx0, cy0, cx1, cy1 } = m;

  map.loading = true;
  try {
    const res = await fetch(`/api/map/chunks?cx0=${cx0}&cy0=${cy0}&cx1=${cx1}&cy1=${cy1}`);
    const body = await res.json();
    if (body.seed !== map.seed) return;   // a seed mudou durante a requisição: descarta
    for (const c of body.chunks) {
      if (c.hidden) { map.chunks.set(key(c.cx, c.cy), { hidden: true, deposits: [] }); continue; }
      const terrain = b64ToBytes(c.terrain), depositIndex = b64ToBytes(c.depositIndex);
      map.chunks.set(key(c.cx, c.cy), {
        img: buildChunkImage(terrain, depositIndex, c.deposits),
        terrain, depositIndex, deposits: c.deposits,
      });
    }
    document.getElementById("chunkCount").textContent = map.chunks.size;
  } catch (e) {
    console.warn("falha ao carregar chunks", e);
  } finally {
    map.loading = false;
  }
}

function setSeed(seed) {
  if (seed === map.seed) return;
  map.seed = seed;
  map.chunks.clear();
  resetBuildings();
  document.getElementById("seed").textContent = seed;
}

// ---------- construções ----------
function addBuilding(b) {
  removeBuilding(b.id);
  game.buildings.set(b.id, b);
  const { w, h } = footprint(b.machine, b.rotation);
  for (let y = b.y; y < b.y + h; y++) for (let x = b.x; x < b.x + w; x++) game.occupied.set(key(x, y), b.id);
}

function removeBuilding(id) {
  const b = game.buildings.get(id);
  if (!b) return;
  game.buildings.delete(id);
  const { w, h } = footprint(b.machine, b.rotation);
  for (let y = b.y; y < b.y + h; y++) for (let x = b.x; x < b.x + w; x++) {
    if (game.occupied.get(key(x, y)) === id) game.occupied.delete(key(x, y));
  }
}

/** Esquece tudo e busca de novo (conexão nova ou save carregado). */
function resetBuildings() {
  game.buildings.clear();
  game.occupied.clear();
  game.seqById.clear();
  game.loadedChunks.clear();
  game.factory.machines.clear();
  game.factory.belts.clear();
  game.factory.storages.clear();
  game.factory.pipes.clear();
  select(null);
  updateBuildingCount();
}

function updateBuildingCount() {
  document.getElementById("buildingCount").textContent = game.buildings.size;
}

/** Evento do servidor: sempre mais novo que qualquer resposta HTTP com seq menor. */
function applyEvent(msg) {
  game.seqById.set(msg.building.id, msg.seq);
  if (msg.type === "placed") addBuilding(msg.building);
  else removeBuilding(msg.building.id);
  if (msg.type === "removed" && msg.building.id === game.selected) select(null);
  updateBuildingCount();
}

// ---------- funcionamento ----------
/** Mensagem "state": substitui tudo o que se sabia da região vista. */
function applyState(msg) {
  const f = game.factory;
  f.machines.clear(); f.belts.clear(); f.storages.clear(); f.pipes.clear();
  for (const [id, fluid, fill] of msg.f || []) f.pipes.set(id, { fluid: fluid || null, fill });
  for (const [id, status, progress, recipe] of msg.m) f.machines.set(id, { status: STATUS[status], progress, recipe });
  for (const row of msg.b) {
    const items = [];
    for (let i = 2; i < row.length; i += 2) items.push({ item: row[i], pos: row[i + 1] });
    f.belts.set(row[0], { speed: row[1], items });
  }
  for (const [id, total, capacity] of msg.s) f.storages.set(id, { total, capacity });
  f.at = performance.now();
}

/** Informa ao servidor a região vista (até 16x16 chunks, centrada na tela), quando ela muda. */
function updateView() {
  if (!ws || ws.readyState !== WebSocket.OPEN || map.seed === null) return;
  const MAX = 16;
  const clamp = (a, b) => {
    if (b - a + 1 <= MAX) return [a, b];
    const lo = Math.floor((a + b) / 2) - MAX / 2;
    return [lo, lo + MAX - 1];
  };
  const r = visibleChunkRange();
  const [cx0, cx1] = clamp(r.cx0, r.cx1), [cy0, cy1] = clamp(r.cy0, r.cy1);
  const k = `${cx0},${cy0},${cx1},${cy1}`;
  const now = performance.now();
  if (k === game.viewKey || now - game.viewSentAt < 200) return;
  game.viewKey = k;
  game.viewSentAt = now;
  ws.send(JSON.stringify({ type: "view", cx0, cy0, cx1, cy1 }));
}

// ---------- painel de inspeção ----------
function select(id) {
  game.selected = id ?? null;
  game.inspectOptionsKey = null;
  const panel = document.getElementById("inspect");
  if (!panel) return;
  panel.classList.toggle("hidden", game.selected === null);
  if (game.selected === null) return;
  const b = game.buildings.get(game.selected);
  document.getElementById("inspectTitle").textContent =
      `${b ? (game.machines[b.machine] || { name: b.machine }).name : "Construção"} #${game.selected}`;
  document.getElementById("inspectRecipe").innerHTML = "";
  document.getElementById("inspectBody").innerHTML = "<div class='muted'>carregando…</div>";
  requestInspect();
}

function requestInspect() {
  if (game.selected === null || !ws || ws.readyState !== WebSocket.OPEN) return;
  ws.send(JSON.stringify({ type: "inspect", id: game.selected }));
}
setInterval(requestInspect, 500);
document.getElementById("inspectClose").onclick = () => select(null);
document.getElementById("inspectBody").addEventListener("click", e => {
  if (e.target.closest("button[data-action=take]") && game.selected !== null) {
    sendCommand({ type: "take", id: game.selected });
  }
  const fuel = e.target.closest("button[data-fuel]");
  if (fuel && game.selected !== null) {
    sendCommand({ type: "refuel", id: game.selected, item: fuel.dataset.fuel, qty: +fuel.dataset.qty });
  }
});

const amounts = (obj, empty) => {
  const e = Object.entries(obj || {});
  if (!e.length) return `<span class="muted">${empty}</span>`;
  return e.map(([k, v]) =>
      `<span class="chip"><i style="background:${itemColor(k)}"></i>${v}× ${escapeHtml(itemName(k))}</span>`).join(" ");
};

function renderInspect(msg) {
  if (msg.id !== game.selected) return;
  if (msg.missing) { select(null); return; }
  const recipeBox = document.getElementById("inspectRecipe");
  const body = document.getElementById("inspectBody");
  let html = "";
  if (msg.kind === "producer") {
    const st = STATUS_BY_ID[msg.status] || STATUS[1];
    html += `<div class="row"><span class="dot" style="background:${st.color}"></span>${escapeHtml(msg.statusLabel || st.label)}</div>`;
    renderRecipeChoice(recipeBox, msg);
    const r = msg.recipe && game.recipes[msg.recipe];
    if (r) {
      html += `<div class="row muted">Ciclo: ${msg.cycleSeconds.toFixed(2)} s</div>`;
      if (Object.keys(r.inputs || {}).length) html += `<div class="row">Consome: ${amounts(r.inputs, "")}</div>`;
      html += `<div class="row">Produz: ${amounts(r.outputs, "")}</div>`;
      html += `<div class="bar"><div style="width:${Math.round(msg.progress * 100)}%"></div></div>`;
    }
    if (msg.recipeOptions.length) html += `<div class="row">Insumos guardados: ${amounts(msg.inputs, "nenhum")}</div>`;
    html += `<div class="row">Produtos esperando saída: ${amounts(msg.outputs, "nenhum")}</div>`;
    if (st.id === "OUTPUT_FULL") html += `<div class="row muted">Ligue uma esteira ou um tubo na frente da máquina (seta).</div>`;
    const solids = Object.entries(msg.outputs).filter(([k]) => !isFluid(k)).reduce((a, [, v]) => a + v, 0);
    if (solids) html += `<div class="row"><button data-action="take">Pegar para a mochila (${solids})</button></div>`;
    if (msg.fuelTypes && msg.fuelTypes.length) html += fuelHtml(msg);
    const usesFluid = r && [...Object.keys(r.inputs || {}), ...Object.keys(r.outputs)].some(isFluid);
    if (usesFluid) html += `<div class="row muted">Fluidos saem pela frente (seta) e entram pelos outros lados.</div>`;
    if (msg.power) html += powerHtml(msg);
  } else if (msg.kind === "generator") {
    recipeBox.innerHTML = "";
    const st = STATUS_BY_ID[msg.status] || STATUS[1];
    html += `<div class="row"><span class="dot" style="background:${st.color}"></span>${escapeHtml(msg.statusLabel || st.label)}</div>`;
    html += `<div class="row">Fornecendo ${kwText(msg.progress * (msg.power ? msg.power.machineKw : 0))}` +
        ` <span class="muted">de ${kwText(msg.power ? msg.power.machineKw : 0)}</span></div>`;
    html += `<div class="bar"><div style="width:${Math.round(msg.progress * 100)}%"></div></div>`;
    html += reactorHtml(msg);
    const fluids = msg.fuelTypes.filter(isFluid);
    if (fluids.length) {
      html += `<div class="row">Guardado: ${msg.fluid ? amountsF(msg.fluid, msg.amount) : "<span class='muted'>nada</span>"}` +
          ` <span class="muted">/ ${msg.capacity} · ${Math.round(msg.fuelSeconds)} s a plena carga</span></div>`;
      html += `<div class="row muted">Puxa ${fluids.map(itemName).join(" ou ")} dos tubos encostados em qualquer lado.</div>`;
    }
    if (msg.fuelTypes.some(f => !isFluid(f))) html += fuelHtml({ ...msg, fuelTypes: msg.fuelTypes.filter(f => !isFluid(f)) });
    html += powerHtml(msg);
  } else if (msg.kind === "pole" || msg.kind === "tower" || msg.kind === "substation" || msg.kind === "microwave") {
    recipeBox.innerHTML = "";
    html += powerHtml(msg);
  } else if (msg.kind === "accumulator") {
    recipeBox.innerHTML = "";
    const st = msg.status === "IDLE" ? { color: "#8b94a3", label: msg.progress >= 0.999 ? "Cheio" : "Parado" }
        : (STATUS_BY_ID[msg.status] || STATUS[1]);
    const flow = msg.power ? Math.abs(Math.round(msg.power.flow)) : 0;
    html += `<div class="row"><span class="dot" style="background:${st.color}"></span>${escapeHtml(st.label)}` +
        (flow ? ` <span class="muted">· ${flow} kW</span>` : "") + `</div>`;
    html += `<div class="row">Guardado: ${energyText(msg.amount)} <span class="muted">de ${energyText(msg.capacity)}</span></div>`;
    html += `<div class="bar"><div style="width:${Math.round(msg.progress * 100)}%;background:#4ad0e0"></div></div>`;
    html += `<div class="row muted">Carrega com a energia que sobra nos geradores e descarrega quando eles não dão conta.</div>`;
    html += powerHtml(msg);
  } else {
    recipeBox.innerHTML = "";
    if (msg.kind === "pipe" || msg.kind === "tank") {
      const fill = msg.capacity ? msg.amount / msg.capacity : 0;
      html += `<div class="row">${msg.fluid ? amountsF(msg.fluid, msg.amount) : "<span class='muted'>vazia</span>"}` +
          ` <span class="muted">/ ${msg.capacity}</span></div>`;
      html += `<div class="bar"><div style="width:${Math.min(100, fill * 100)}%;background:${msg.fluid ? itemColor(msg.fluid) : "#7cc35a"}"></div></div>`;
      html += `<div class="row muted">Rede de ${msg.networkSize} peça${msg.networkSize === 1 ? "" : "s"} (tubos e tanques encostados).</div>`;
      html += tunnelHtml(msg.id);
    } else if (msg.kind === "pump" || msg.kind === "valve") {
      html += `<div class="row">${msg.flow > 0 && msg.fluid ? `Passando: ${amountsF(msg.fluid, msg.flow)}/s` : "<span class='muted'>Parada</span>"}</div>`;
      html += `<div class="row muted">${msg.kind === "pump"
          ? "Empurra fluido do tubo de trás para o da frente (seta), mesmo se a frente estiver mais cheia."
          : "Deixa passar só para a frente (seta), enquanto a frente estiver menos cheia."}</div>`;
    } else if (msg.kind === "storage") {
      const total = Object.values(msg.inputs).reduce((a, b) => a + b, 0);
      html += `<div class="row">${total} / ${msg.capacity} itens</div>`;
      html += `<div class="bar"><div style="width:${Math.min(100, total / msg.capacity * 100)}%"></div></div>`;
      html += `<div class="row">${amounts(msg.inputs, "vazio")}</div>`;
      if (total) html += `<div class="row"><button data-action="take">Pegar para a mochila</button></div>`;
    } else if (msg.kind === "lab") {
      const t = msg.recipe && game.techs[msg.recipe];
      if (t) {
        const p = game.research.progress[t.id] || {};
        const missing = {};
        for (const [k, v] of Object.entries(t.cost)) if ((p[k] || 0) < v) missing[k] = v - (p[k] || 0);
        html += `<div class="row">Pesquisando: <b>${escapeHtml(t.name)}</b> (${Math.round(techFraction(t) * 100)}%)</div>`;
        html += `<div class="row">Ainda faltam: ${amounts(missing, "nada")}</div>`;
      } else {
        html += `<div class="row muted">Nenhuma pesquisa em andamento: escolha uma no painel de pesquisa (P).</div>`;
      }
      html += `<div class="row muted">Recebe por esteira (ou tubo, para fluidos) só o que a pesquisa atual ainda precisa. ` +
          `Entregues até agora: ${msg.capacity}.</div>`;
    } else if (msg.kind === "belt" || msg.kind === "splitter" || msg.kind === "filter") {
      const count = {};
      for (const it of msg.items) count[it.item] = (count[it.item] || 0) + 1;
      html += `<div class="row">Levando: ${amounts(count, "nada")}</div>`;
      if (msg.kind === "belt") html += beltPowerHtml(msg);
      if (msg.kind === "splitter") html += `<div class="row muted">Distribui os itens entre as saídas da frente.</div>`;
      if (msg.kind === "filter") {
        renderFilterChoice(recipeBox, msg);
        html += `<div class="row muted">${msg.recipe
            ? `${escapeHtml(itemName(msg.recipe))} sai só pela saída da esquerda (olhando na direção da seta); o resto, só pela da direita.`
            : "Sem filtro: divide como o divisor comum. Escolha um item para separá-lo à esquerda."}</div>`;
      }
      html += tunnelHtml(msg.id);
    } else {
      html += `<div class="row muted">Esta construção ainda não funciona (tubos, tanques e pesquisa vêm depois).</div>`;
    }
  }
  const b = game.buildings.get(msg.id);
  const allowed = canEdit(b);
  if (b) {
    html += `<div class="row muted">Dono: ${escapeHtml(ownerName(b))}` +
        `${allowed ? "" : " · você não tem permissão para configurar nem remover"}</div>`;
  }
  body.innerHTML = html;
  for (const sel of recipeBox.querySelectorAll("select")) sel.disabled = !allowed;
}

// ---------- dono e permissões ----------
function ownerName(b) {
  if (b.owner == null) return "de todos";
  if (b.owner === game.people.me) return "você";
  const p = game.people.list.find(p => p.id === b.owner);
  return p ? p.name : "jogador fora deste mundo";
}

/** Se o jogador pode remover e configurar a construção (o servidor confere de novo). */
function canEdit(b) {
  if (!b || b.owner == null || b.owner === game.people.me || (game.player && game.player.admin)) return true;
  const p = game.people.list.find(p => p.id === b.owner);
  return !!p && p.allowsMe;
}

function renderPeople() {
  const { open, list } = game.people;
  const box = (id, on, label, disabled) => `<label><input type="checkbox" data-person="${id}" ${on ? "checked" : ""} ` +
      `${disabled ? "disabled" : ""}> <span>${label}</span></label>`;
  document.getElementById("people").innerHTML =
      `<div class="muted">Quem pode remover e configurar as suas construções:</div>` +
      box("all", open, "Todos os jogadores", false) +
      list.map(p => box(p.id, open || p.trusted, escapeHtml(p.name) +
          (p.allowsMe ? ' <span class="muted">· você pode mexer nas construções de lá</span>' : ""), open)).join("") +
      (list.length ? "" : `<div class="muted">Ninguém mais entrou neste mundo ainda.</div>`);
}

// ---------- administração ----------
async function refreshAdmin() {
  const box = document.getElementById("admin");
  if (box.classList.contains("hidden") || !game.player || !game.player.admin) return;
  if (box.contains(document.activeElement) && document.activeElement.tagName === "SELECT") return;   // escolhendo: não refaz
  let rows;
  try {
    const r = await fetch("/api/admin/players");
    if (!r.ok) return;
    rows = await r.json();
  } catch { return; }
  box.innerHTML = rows.map(p => {
    const self = p.id === game.people.me;
    const tags = [p.online ? "online" : "offline", p.admin && "admin", p.blocked && "bloqueada", self && "você"].filter(Boolean);
    const button = (action, text) => `<button data-admin="${action}" data-id="${p.id}" data-name="${escapeHtml(p.name)}">${text}</button>`;
    let html = `<div class="person"><b>${escapeHtml(p.name)}</b> <span class="muted">${tags.join(" · ")} · ` +
        `${p.buildings} ${p.buildings === 1 ? "construção" : "construções"}</span><div>`;
    if (p.admin) html += button("demote", "Tirar da administração");
    else if (!p.blocked) html += button("promote", "Tornar administrador");
    if (!self && p.online) html += button("kick", "Expulsar");
    if (!self && !p.admin) html += p.blocked ? button("unblock", "Desbloquear") : button("block", "Bloquear");
    if (p.buildings) {
      html += `<select data-transfer="${p.id}" data-name="${escapeHtml(p.name)}"><option value="">Passar construções para…</option>` +
          `<option value="all">Todos os jogadores</option>` +
          rows.filter(o => o.id !== p.id && o.inWorld).map(o => `<option value="${o.id}">${escapeHtml(o.name)}</option>`).join("") +
          `</select>`;
    }
    return html + "</div></div>";
  }).join("");
}

async function adminPost(id, path, body, done) {
  try {
    const r = await fetch(`/api/admin/players/${id}/${path}`,
        { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body || {}) });
    const data = await r.json().catch(() => ({}));
    if (r.ok) toast(typeof done === "function" ? done(data) : done, "info");
    else toast(data.message || `Falha (${r.status})`);
  } catch {
    toast("Sem conexão com o servidor");
  }
  refreshAdmin();
}

document.getElementById("btnAdmin").onclick = () => {
  document.getElementById("admin").classList.toggle("hidden");
  refreshAdmin();
};
document.getElementById("admin").addEventListener("click", e => {
  const b = e.target.closest("button[data-admin]");
  if (!b) return;
  const { id, name } = b.dataset;
  const self = +id === game.people.me;
  switch (b.dataset.admin) {
    case "promote":
      if (confirm(`Tornar ${name} administrador? Vai poder carregar saves, bloquear contas e mexer em todas as construções.`)) {
        adminPost(id, "admin", { on: true }, `${name} agora é administrador`);
      }
      break;
    case "demote":
      if (confirm(self ? "Sair da administração? Só outro administrador poderá colocar você de volta."
          : `Tirar ${name} da administração?`)) adminPost(id, "admin", { on: false }, `${name} não é mais administrador`);
      break;
    case "kick":
      if (confirm(`Expulsar ${name}? A conta é desconectada, mas pode entrar de novo.`)) adminPost(id, "kick", null, `${name} foi desconectado`);
      break;
    case "block":
      if (confirm(`Bloquear ${name}? A conta é desconectada e não entra mais até ser desbloqueada.`)) {
        adminPost(id, "blocked", { on: true }, `${name} foi bloqueado`);
      }
      break;
    case "unblock":
      adminPost(id, "blocked", { on: false }, `${name} foi desbloqueado`);
      break;
  }
});
document.getElementById("admin").addEventListener("change", e => {
  const sel = e.target.closest("select[data-transfer]");
  if (!sel || !sel.value) return;
  const { transfer, name } = sel.dataset, to = sel.value, target = sel.selectedOptions[0].textContent;
  sel.value = "";
  sel.blur();
  if (!confirm(`Passar todas as construções de ${name} para ${target}? Não dá para separá-las de novo depois.`)) return;
  adminPost(transfer, "transfer", { to: to === "all" ? null : +to },
      d => `${d.count} ${d.count === 1 ? "construção passou" : "construções passaram"} para ${target}`);
});

document.getElementById("btnPeople").onclick = () => document.getElementById("people").classList.toggle("hidden");
document.getElementById("people").addEventListener("change", e => {
  const id = e.target.dataset.person;
  if (id) sendCommand({ type: "trust", on: e.target.checked, ...(id === "all" ? {} : { player: +id }) });
});

/** kJ em texto: 850 kJ, 4,2 MJ. */
function energyText(kj) {
  return kj >= 1000 ? `${(kj / 1000).toFixed(1).replace(".", ",")} MJ` : `${Math.round(kj)} kJ`;
}

const kwText = kw => Math.abs(kw) >= 10000 ? `${(kw / 1000).toFixed(1).replace(".", ",").replace(",0", "")} MW` : `${Math.round(kw)} kW`;

/** Resfriamento e restos de combustível de um gerador que os usa (usina nuclear). */
function reactorHtml(msg) {
  const m = game.machines[msg.machine] || {};
  let html = "";
  for (const [f, rate] of Object.entries(m.coolant || {})) {
    html += `<div class="row">Resfriamento: ${amountsF(f, msg.inputs[f] || 0)} <span class="muted">· ${rate}/s a plena carga</span></div>`;
  }
  if (Object.keys(m.coolant || {}).length) {
    html += `<div class="row muted">Puxa dos tubos encostados em qualquer lado. Sem ele, só para: não há acidente.</div>`;
  }
  if (Object.keys(m.waste || {}).length) {
    const count = Object.values(msg.outputs).reduce((a, b) => a + b, 0);
    html += `<div class="row">Restos: ${amounts(msg.outputs, "nenhum")}</div>`;
    if (count) html += `<div class="row"><button data-action="take">Pegar para a mochila (${count})</button></div>`;
    html += `<div class="row muted">Saem pela frente (seta), por esteira. Cheia de restos, a usina para.</div>`;
  }
  return html;
}

/** Velocidade da esteira e o bônus da energia. */
function beltPowerHtml(msg) {
  const boost = (game.machines[msg.machine] || {}).boost || 0, p = msg.power;
  let html = `<div class="row">Velocidade: ${msg.flow.toFixed(1).replace(".", ",")} tiles/s</div>`;
  if (!boost || !p) return html;
  const max = Math.round(boost * 100), now = Math.round(boost * msg.progress * 100);
  if (!p.connected) return html + `<div class="row muted">Na área de um poste com energia sobrando, anda ${max}% mais rápido.</div>`;
  html += `<div class="row"><span class="dot" style="background:${now ? "#4ad0e0" : "#8b94a3"}"></span>` +
      (now ? `Energizada: +${now}%${now < max ? ` <span class="muted">de +${max}%</span>` : ""}` : "Sem energia sobrando: velocidade normal") + `</div>`;
  return html + `<div class="row muted">Usa até ${p.machineKw} kW, só da sobra dos geradores.</div>`;
}

/** Limite dos fios e ligação com a alta tensão. */
function wiresHtml(p) {
  let html = "";
  const count = (n, one, many) => `${n} ${n === 1 ? one : many}`;
  if (p.microwave) {
    html += `<div class="row">Micro-ondas: entregando ${kwText(p.transfer)} <span class="muted">de até ${kwText(p.limit)}</span></div>`;
    html += `<div class="row muted">${count(p.poles, "estação", "estações")} · ${count(p.locals, "linha ligada", "linhas ligadas")}` +
        ` · ${Math.round(p.loss * 100)}% se perde no caminho</div>`;
    if (p.locals < 2) html += `<div class="row muted">Para levar energia, ligue estações de duas linhas diferentes, cada uma na área de uma subestação.</div>`;
    return html;
  }
  if (p.highVoltage) {
    html += `<div class="row">Linha de alta tensão: levando ${kwText(p.transfer)} <span class="muted">de até ${kwText(p.limit)}</span></div>`;
    html += `<div class="row muted">${count(p.poles, "torre ou subestação", "torres e subestações")} · ` +
        `${count(p.locals, "rede de postes ligada", "redes de postes ligadas")}</div>`;
    if (Math.abs(p.wireless) > 0.5) {
      html += `<div class="row">Micro-ondas: ${p.wireless > 0 ? "recebendo" : "enviando"} ${kwText(Math.abs(p.wireless))}</div>`;
    }
    if (!p.locals && !p.consumers) {
      html += `<div class="row muted">Para usar esta energia, ponha um poste na área de uma subestação da linha.</div>`;
    }
    return html;
  }
  if (p.linked) {
    html += `<div class="row">Alta tensão: ${p.transfer < -0.5 ? `enviando ${kwText(-p.transfer)}`
        : p.transfer > 0.5 ? `recebendo ${kwText(p.transfer)}` : "ligada, sem troca agora"}</div>`;
  }
  if (p.limit) {
    const over = p.demand > p.limit + 0.5;
    html += `<div class="row muted">Fios: até ${kwText(p.limit)}${over
        ? ". O pedido passa disso: divida a rede ou ligue as máquinas maiores direto numa subestação" : ""}</div>`;
  }
  return html;
}

/** Energia da construção e da rede dela. */
function powerHtml(msg) {
  const p = msg.power;
  if (!p) return "";
  if (!p.connected) {
    return `<div class="row"><span class="dot" style="background:#e0457a"></span>Fora da rede elétrica</div>` +
        `<div class="row muted">Coloque um poste perto: a área que ele abastece aparece ao escolher um poste.</div>`;
  }
  if (p.microwave) return wiresHtml(p);
  let html = "";
  if (msg.kind === "producer") {
    html += `<div class="row">Energia: ${p.machineKw} kW · rede dando ${Math.round(p.satisfaction * 100)}%</div>`;
    if (p.satisfaction < 1 && p.capacity > 0) html += `<div class="row muted">Falta energia: todas as máquinas da rede ficam mais lentas.</div>`;
  }
  const pct = p.demand > 0 ? Math.min(100, p.supplied / Math.max(p.capacity, p.demand) * 100) : 0;
  html += `<div class="row">Rede: ${kwText(p.supplied)} usados de ${kwText(p.capacity)} disponíveis` +
      (p.demand > p.capacity + 0.5 ? ` <span class="muted">(pedidos ${kwText(p.demand)})</span>` : "") + `</div>`;
  html += `<div class="bar"><div style="width:${pct}%;background:${p.demand > p.capacity + 0.5 ? "#e0457a" : "#4ad0e0"}"></div></div>`;
  html += `<div class="row muted">${p.highVoltage ? "" : `${p.poles} poste${p.poles === 1 ? "" : "s"} · `}${p.generators} gerador${p.generators === 1 ? "" : "es"}` +
      (p.accumulators ? ` · ${p.accumulators} acumulador${p.accumulators === 1 ? "" : "es"}` : "") +
      ` · ${p.consumers} máquina${p.consumers === 1 ? "" : "s"}</div>`;
  if (p.accumulators) {
    const dir = p.charging > 0.5 ? ` · carregando ${Math.round(p.charging)} kW`
        : p.charging < -0.5 ? ` · descarregando ${Math.round(-p.charging)} kW` : "";
    html += `<div class="row">Acumuladores: ${energyText(p.stored)} de ${energyText(p.storage)}` +
        `<span class="muted">${dir}</span></div>`;
  }
  if (p.belts) html += `<div class="row">Esteiras: ${p.belts} na área <span class="muted">· usando ${kwText(p.beltKw)} da sobra</span></div>`;
  html += wiresHtml(p);
  if (!p.generators && !p.linked && !p.highVoltage) html += `<div class="row muted">Nenhum gerador na rede: ponha um motor a vapor na área de um poste.</div>`;
  return html;
}

/** Combustível de uma máquina a combustível, com botões para abastecer com o que há na mochila. */
function fuelHtml(msg) {
  let html = `<div class="row">Combustível: ${amounts(msg.fuel, "vazio")} <span class="muted">· ${Math.round(msg.fuelSeconds)} s de trabalho</span></div>`;
  const have = backpack();
  const buttons = msg.fuelTypes.filter(f => have[f]).map(f =>
      `<button data-fuel="${escapeHtml(f)}" data-qty="${have[f]}">Abastecer com ${escapeHtml(itemName(f))} (${have[f]})</button>`);
  html += buttons.length ? `<div class="row">${buttons.join(" ")}</div>`
      : `<div class="row muted">Queima ${msg.fuelTypes.map(itemName).join(" ou ")}: traga na mochila ou ligue uma esteira.</div>`;
  return html;
}

const isFluid = id => game.materials[id] && game.materials[id].state !== "solido";
const amountsF = (fluid, qty) =>
    `<span class="chip"><i style="background:${itemColor(fluid)}"></i>${Math.round(qty)} ${escapeHtml(itemName(fluid))}</span>`;

/** Seletor do item do divisor com filtro: os materiais sólidos, refeito só ao trocar de divisor. */
function renderFilterChoice(box, msg) {
  let sel = box.querySelector("select");
  if (!sel || game.inspectOptionsKey !== "filter:" + msg.id) {
    box.innerHTML = "<label class='row'>Filtro: <select></select></label>";
    sel = box.querySelector("select");
    const solids = Object.values(game.materials).filter(m => m.state === "solido")
        .sort((a, b) => a.tier - b.tier || a.name.localeCompare(b.name));
    sel.innerHTML = "<option value=''>— nenhum —</option>" + solids
        .map(m => `<option value="${escapeHtml(m.id)}">${escapeHtml(m.name)}</option>`).join("");
    sel.onchange = () => {
      sendCommand({ type: "setFilter", id: game.selected, item: sel.value || null });
      setTimeout(requestInspect, 150);
    };
    game.inspectOptionsKey = "filter:" + msg.id;
  }
  if (document.activeElement !== sel) sel.value = msg.recipe || "";
}

// ---------- túneis (mesma regra do servidor, em Tunnels.java) ----------
const DIR_STEP = [[0, -1], [1, 0], [0, 1], [-1, 0]];
const tunnelLength = b => (game.machines[b.machine] || {}).tunnel || 0;

/** A próxima peça igual, virada para o mesmo lado, na direção step (1 frente, -1 trás), até tunnel+1 tiles. */
function tunnelNeighbour(b, step) {
  const [dx, dy] = DIR_STEP[b.rotation];
  for (let k = 1; k <= tunnelLength(b) + 1; k++) {
    const id = game.occupied.get(key(b.x + dx * step * k, b.y + dy * step * k));
    const o = id !== undefined && game.buildings.get(id);
    if (o && o.id !== b.id && o.machine === b.machine && o.rotation === b.rotation) return o;
  }
  return null;
}

function tunnelIsEntrance(b) {
  if (!tunnelLength(b)) return false;
  let behind = 0;
  for (let o = tunnelNeighbour(b, -1); o && behind < 1000; o = tunnelNeighbour(o, -1)) behind++;
  return behind % 2 === 0 && !!tunnelNeighbour(b, 1);
}

function tunnelPeer(b) {
  if (!tunnelLength(b)) return null;
  if (tunnelIsEntrance(b)) return tunnelNeighbour(b, 1);
  const back = tunnelNeighbour(b, -1);
  return back && tunnelIsEntrance(back) ? back : null;
}

function tunnelHtml(id) {
  const b = game.buildings.get(id);
  if (!b || !tunnelLength(b)) return "";
  const peer = tunnelPeer(b);
  const dist = peer ? Math.abs(peer.x - b.x) + Math.abs(peer.y - b.y) - 1 : 0;
  if (!peer) return `<div class="row muted">Sem par: ponha outra igual, virada para o mesmo lado, até ` +
      `${tunnelLength(b)} tiles à frente (a de trás é a entrada). Sozinha, funciona como peça comum.</div>`;
  return `<div class="row">${tunnelIsEntrance(b) ? "Entrada" : "Saída"} de túnel · passa por baixo de ${dist} tile${dist === 1 ? "" : "s"}</div>`;
}

/** Linha tracejada entre as pontas de cada túnel visível. */
function drawTunnels(s, visible) {
  ctx.save();
  ctx.setLineDash([Math.max(3, s * 0.2), Math.max(3, s * 0.2)]);
  ctx.lineWidth = Math.max(1, s * 0.08);
  ctx.strokeStyle = "rgba(232,227,211,.55)";
  ctx.beginPath();
  for (const b of visible) {
    if (!tunnelLength(b) || !tunnelIsEntrance(b)) continue;
    const peer = tunnelNeighbour(b, 1);
    const a = worldToScreen(b.x + 0.5, b.y + 0.5), c = worldToScreen(peer.x + 0.5, peer.y + 0.5);
    ctx.moveTo(a.x, a.y);
    ctx.lineTo(c.x, c.y);
  }
  ctx.stroke();
  ctx.restore();
}

/** Aviso da prévia para peças subterrâneas. */
function tunnelHint(machineId, x, y) {
  const m = game.machines[machineId];
  if (!m || !m.tunnel) return "";
  const probe = { id: -1, machine: machineId, x, y, rotation: game.rotation };
  const back = tunnelNeighbour(probe, -1);
  let behind = 0;
  for (let o = back; o && behind < 1000; o = tunnelNeighbour(o, -1)) behind++;
  if (back && behind % 2 === 1) {   // a fila atrás tem uma entrada esperando a saída
    const dist = Math.abs(back.x - x) + Math.abs(back.y - y) - 1;
    return ` · fecha o túnel (${dist} tile${dist === 1 ? "" : "s"} por baixo)`;
  }
  return ` · entrada de túnel: a saída vai até ${m.tunnel} tiles à frente, virada para o mesmo lado`;
}

/** O seletor de receita só é refeito quando as opções mudam, para não fechar enquanto o jogador escolhe. */
function renderRecipeChoice(box, msg) {
  const optionsKey = msg.recipeOptions.join(",");
  if (!msg.recipeOptions.length) {
    box.innerHTML = msg.recipe
        ? `<div class="row">Receita: <b>${escapeHtml(recipeName(msg.recipe))}</b> <span class="muted">(pela jazida)</span></div>`
        : `<div class="row muted">Fora de uma jazida que esta máquina extrai.</div>`;
    game.inspectOptionsKey = null;
    return;
  }
  let sel = box.querySelector("select");
  if (!sel || game.inspectOptionsKey !== optionsKey) {
    box.innerHTML = "<label class='row'>Receita: <select></select></label>";
    sel = box.querySelector("select");
    sel.innerHTML = "<option value=''>— nenhuma —</option>" + msg.recipeOptions
        .map(id => `<option value="${escapeHtml(id)}">${escapeHtml(recipeName(id))}</option>`).join("");
    sel.onchange = () => {
      sendCommand({ type: "setRecipe", id: game.selected, recipe: sel.value || null });
      setTimeout(requestInspect, 150);
    };
    game.inspectOptionsKey = optionsKey;
  }
  if (document.activeElement !== sel) sel.value = msg.recipe || "";
}

async function loadMissingBuildings() {
  if (game.loading || map.seed === null) return;
  // só onde o terreno já chegou, para não disputar com o carregamento dos chunks
  const m = missingRange(k => game.loadedChunks.has(k) || !map.chunks.has(k));
  if (!m) return;
  const { cx0, cy0, cx1, cy1 } = m;
  game.loading = true;
  try {
    const res = await fetch(`/api/buildings?cx0=${cx0}&cy0=${cy0}&cx1=${cx1}&cy1=${cy1}`);
    if (!res.ok) return;
    const body = await res.json();
    if (body.seed !== map.seed) return;
    const fresh = id => (game.seqById.get(id) ?? -1) <= body.seq;   // nada mais novo visto por evento
    const got = new Set();
    for (const b of body.buildings) {
      for (const t of game.transfers) if (t.seq > body.seq && b.owner === t.from) b.owner = t.to;
      got.add(b.id);
      if (fresh(b.id)) addBuilding(b);
    }
    // o que o cliente tinha nesses chunks e não veio foi removido (a menos que um evento diga o contrário)
    const n = map.chunkSize;
    for (const b of [...game.buildings.values()]) {
      const cx = Math.floor(b.x / n), cy = Math.floor(b.y / n);
      if (cx >= cx0 && cx <= cx1 && cy >= cy0 && cy <= cy1 && !got.has(b.id) && fresh(b.id)) removeBuilding(b.id);
    }
    for (let cy = cy0; cy <= cy1; cy++) for (let cx = cx0; cx <= cx1; cx++) game.loadedChunks.add(key(cx, cy));
    updateBuildingCount();
  } catch (e) {
    console.warn("falha ao carregar construções", e);
  } finally {
    game.loading = false;
  }
}

/** Canto superior esquerdo da máquina com o cursor no meio dela. */
function placementAt(tx, ty) {
  const { w, h } = footprint(game.tool, game.rotation);
  return { x: tx - Math.floor((w - 1) / 2), y: ty - Math.floor((h - 1) / 2), w, h };
}

// ---------- custo de construção ----------
// Pago com a mochila do personagem; remover devolve. No sandbox é de graça e sem limite de alcance.
const buildCost = id => game.research.unlockAll ? {} : ((game.machines[id] || {}).cost || {});
const costText = cost => Object.entries(cost).map(([k, v]) => `${v} ${itemName(k)}`).join(", ") || "grátis";
const backpack = () => (game.me && game.me.backpack) || {};

/** Distância do centro do personagem até o retângulo de tiles (Infinity sem personagem). */
function meDistance(x, y, w, h) {
  if (!game.me) return Infinity;
  const dx = Math.max(x - game.me.x, 0, game.me.x - (x + w)), dy = Math.max(y - game.me.y, 0, game.me.y - (y + h));
  return Math.hypot(dx, dy);
}
const inBuildReach = (x, y, w, h) => game.research.unlockAll || meDistance(x, y, w, h) <= BUILD_REACH;

/** O que falta na mochila para construir a máquina (vazio se dá para pagar). */
function missingFor(id) {
  const out = {};
  const have = backpack();
  for (const [k, v] of Object.entries(buildCost(id))) {
    const lack = v - (have[k] || 0);
    if (lack > 0) out[k] = lack;
  }
  return out;
}

/** Atualiza os botões das máquinas: cadeado se falta pesquisa, apagado se falta material. */
function refreshToolButtons() {
  for (const b of document.querySelectorAll("#toolRow button[data-tool]")) {
    const id = b.dataset.tool;
    const locked = !machineUnlocked(id);
    const poor = !locked && Object.keys(missingFor(id)).length > 0;
    const t = game.techs[game.techOfMachine[id]];
    b.classList.toggle("locked", locked);
    b.classList.toggle("poor", poor);
    b.title = b.dataset.baseTitle + ` · custo: ${costText(buildCost(id))}` +
        (locked && t ? ` · requer a pesquisa ${t.name}` : "") +
        (poor ? ` · faltam na mochila: ${costText(missingFor(id))}` : "");
  }
}

/** Mesmas regras do servidor, para a prévia. O servidor decide de verdade. */
/** Mesma regra do servidor: máquinas (menos esteiras e divisores) não vão sobre um personagem. */
function avatarInTheWay(machineId, x, y, w, h) {
  const role = (game.machines[machineId] || {}).role;
  if (role === "belt" || role === "splitter") return false;
  const r = 0.3;
  const bodies = (game.avatars || []).map(a => [a.x, a.y]);
  if (game.me && game.me.x !== undefined) bodies.push([game.me.x, game.me.y]);
  return bodies.some(([ax, ay]) => ax + r > x && ax - r < x + w && ay + r > y && ay - r < y + h);
}

function placementProblem(machineId, x, y, w, h) {
  if (!machineUnlocked(machineId)) return "requer pesquisa";
  if (x <= 1 && x + w - 1 >= -1 && y <= 1 && y + h - 1 >= -1) return "Núcleo Central";
  const canExtract = game.extractable[machineId] || new Set();
  let onDeposit = canExtract.size === 0;
  for (let ty = y; ty < y + h; ty++) {
    for (let tx = x; tx < x + w; tx++) {
      if (game.occupied.has(key(tx, ty))) return "ocupado";
      const info = tileInfo(tx, ty);
      if (!info) return "carregando";
      if (info.terrain && info.terrain.id === "rocha") return "rocha";
      if (info.deposit && canExtract.has(info.deposit.resource)) onDeposit = true;
    }
  }
  if (!onDeposit) return "precisa de jazida";
  if (avatarInTheWay(machineId, x, y, w, h)) return "há um personagem no caminho";
  if (!inBuildReach(x, y, w, h)) return "longe demais do personagem";
  const missing = missingFor(machineId);
  return Object.keys(missing).length ? `faltam na mochila: ${costText(missing)}` : null;
}

function sendCommand(cmd) {
  if (!ws || ws.readyState !== WebSocket.OPEN) { toast("Sem conexão com o servidor"); return; }
  ws.send(JSON.stringify({ ...cmd, reqId: ++game.reqId }));
}

function placeAt(tx, ty) {
  const p = placementAt(tx, ty);
  sendCommand({ type: "place", machine: game.tool, x: p.x, y: p.y, rotation: game.rotation });
}

function removeAt(tx, ty) {
  if (game.occupied.has(key(tx, ty))) sendCommand({ type: "remove", x: tx, y: ty });
}

function setTool(tool) {
  if (tool && tool !== "remove" && !machineUnlocked(tool)) {
    const t = game.techs[game.techOfMachine[tool]];
    toast(`${game.machines[tool].name} requer a pesquisa ${t ? t.name : "?"}`);
    return;
  }
  game.tool = game.tool === tool ? null : tool;
  for (const b of document.querySelectorAll("#toolbar button[data-tool]")) {
    b.classList.toggle("active", b.dataset.tool === game.tool);
  }
  canvas.classList.toggle("building", game.tool !== null);
}

let toastTimer = null;
/** Aviso no topo da tela: kind "info" para boas notícias, sem kind para recusas. */
function toast(text, kind) {
  const el = document.getElementById("toast");
  el.textContent = text;
  el.classList.toggle("info", kind === "info");
  el.classList.add("show");
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => el.classList.remove("show"), 2500);
}

/** Tile global → terreno e jazida, se o chunk já estiver carregado. */
function tileInfo(x, y) {
  const n = map.chunkSize;
  const cx = Math.floor(x / n), cy = Math.floor(y / n);
  const c = map.chunks.get(key(cx, cy));
  if (!c || c.hidden) return null;
  const i = (y - cy * n) * n + (x - cx * n);
  const d = c.depositIndex[i];
  return { terrain: map.terrains[c.terrain[i]], deposit: d === 255 ? null : c.deposits[d] };
}

// ---------- pesquisa ----------
// Mesmas regras do servidor, para a interface: o servidor decide de verdade.
function machineUnlocked(id) {
  const r = game.research, m = game.machines[id];
  if (r.unlockAll || !m || m.startUnlocked || !(id in game.techOfMachine)) return true;
  return [...r.completed].some(t => game.techs[t] && game.techs[t].unlocks.machines.includes(id));
}

const techAvailable = t => !game.research.completed.has(t.id) && t.requires.every(x => game.research.completed.has(x));

/** Fração paga de uma pesquisa (0..1). */
function techFraction(t) {
  const p = game.research.progress[t.id] || {};
  let need = 0, have = 0;
  for (const [k, v] of Object.entries(t.cost)) { need += v; have += Math.min(v, p[k] || 0); }
  return need ? have / need : 1;
}

const EFFECT_LABEL = { extraction_speed: "extração", belt_speed: "velocidade das esteiras",
  processing_speed: "velocidade de processamento", pipe_throughput: "vazão das bombas",
  fuel_efficiency: "rendimento do combustível", backpack_capacity: "capacidade da mochila" };

function unlocksText(t) {
  const parts = [];
  for (const m of t.unlocks.machines) parts.push(`<b>${escapeHtml((game.machines[m] || { name: m }).name)}</b>`);
  for (const r of t.unlocks.recipes) parts.push(escapeHtml(recipeName(r)));
  for (const e of t.unlocks.effects) parts.push(`+${Math.round(e.value * 100)}% ${EFFECT_LABEL[e.type] || e.type}`);
  return parts.join(", ") || "—";
}

const goalOf = id => game.goalList.find(g => g.id === id);

/** Fração entregue da meta em andamento (0..1). */
function goalFraction(g) {
  let need = 0, have = 0;
  for (const [k, v] of Object.entries(g.deliver)) { need += v; have += Math.min(v, game.goals.delivered[k] || 0); }
  return need ? have / need : 1;
}

const effectsText = effects => effects.map(e => `+${Math.round(e.value * 100)}% ${EFFECT_LABEL[e.type] || e.type}`).join(", ");

function applyGoals(msg) {
  game.goals = { level: msg.level, completed: msg.completed, current: msg.current || null, delivered: msg.delivered || {} };
  renderResearch();
}

/** Cartão da meta em andamento, no topo do painel de pesquisa. */
function goalHtml() {
  const g = goalOf(game.goals.current);
  let html = `<div class="sec">Nível ${game.goals.level} · meta de entrega</div>`;
  if (g) {
    let ready = false;
    html += `<div class="tech goal"><div class="tech-head"><b>${escapeHtml(g.name)}</b>%BUTTON%</div>`;
    for (const [k, v] of Object.entries(g.deliver)) {
      const have = Math.min(v, game.goals.delivered[k] || 0), stock = game.research.stock[k] || 0;
      if (have < v && stock > 0) ready = true;
      html += `<div class="cost"><span class="chip"><i style="background:${itemColor(k)}"></i>${escapeHtml(itemName(k))}</span>` +
          `<span class="muted">${have} / ${v}${have < v ? ` · ${stock} no Núcleo` : ""}</span></div>` +
          `<div class="bar"><div style="width:${have / v * 100}%"></div></div>`;
    }
    html = html.replace("%BUTTON%", `<button data-goal ${ready ? "" : "disabled"} title="Usa o estoque do Núcleo">Entregar</button>`);
    if (g.effects.length) html += `<div class="row muted">Recompensa: ${effectsText(g.effects)}</div>`;
    if (g.description) html += `<div class="row muted desc">${escapeHtml(g.description)}</div>`;
    html += `</div>`;
  } else html += `<div class="row">Todas as metas foram cumpridas.</div>`;
  const done = game.goals.completed.map(goalOf).filter(Boolean);
  if (done.length) html += `<div class="row muted">Cumpridas: ${done.map(x => escapeHtml(x.name)).join(" · ")}</div>`;
  return html;
}

function applyResearch(msg) {
  const r = game.research;
  r.completed = new Set(msg.completed);
  r.current = msg.current || null;
  r.progress = msg.progress || {};
  r.stock = msg.stock || {};
  r.unlockAll = !!msg.unlockAll;
  refreshToolButtons();
  renderBackpack();
  if (game.tool && game.tool !== "remove" && !machineUnlocked(game.tool)) setTool(null);
  renderResearch();
}

function toggleResearch(open) {
  const panel = document.getElementById("research");
  const show = open ?? panel.classList.contains("hidden");
  panel.classList.toggle("hidden", !show);
  if (show) { select(null); renderResearch(); }
}

function renderResearch() {
  const r = game.research;
  const cur = r.current && game.techs[r.current];
  document.getElementById("researchStatus").textContent = cur
      ? `${cur.name} · ${Math.round(techFraction(cur) * 100)}%`
      : r.unlockAll ? "sandbox: tudo liberado" : "nenhuma em andamento";
  const goal = goalOf(game.goals.current);
  document.getElementById("worldLevel").textContent = game.goals.level;
  document.getElementById("goalStatus").textContent = goal
      ? `${goal.name} · ${Math.floor(goalFraction(goal) * 100)}%` : "todas cumpridas";
  const panel = document.getElementById("research");
  if (panel.classList.contains("hidden")) return;
  const body = document.getElementById("researchBody");
  const scroll = body.scrollTop;
  let html = goalHtml() + `<div class="sec">Núcleo Central</div><div class="row">${amounts(r.stock, "vazio")}</div>`;
  html += `<div class="row muted">Clique numa jazida para coletar à mão. Esteiras, máquinas e tubos encostados no Núcleo entregam nele.</div>`;
  if (cur) {
    const p = r.progress[cur.id] || {};
    html += `<div class="sec">Em andamento</div><div class="tech current"><div class="tech-head"><b>${escapeHtml(cur.name)}</b>` +
        `<button data-tech="">Pausar</button></div>`;
    for (const [k, v] of Object.entries(cur.cost)) {
      const have = Math.min(v, p[k] || 0);
      html += `<div class="cost"><span class="chip"><i style="background:${itemColor(k)}"></i>${escapeHtml(itemName(k))}</span>` +
          `<span class="muted">${have} / ${v}</span></div><div class="bar"><div style="width:${have / v * 100}%"></div></div>`;
    }
    html += `<div class="row muted">Libera: ${unlocksText(cur)}</div></div>`;
  }
  const available = Object.values(game.techs).filter(t => techAvailable(t) && t.id !== r.current)
      .sort((a, b) => a.tier - b.tier);
  html += `<div class="sec">Disponíveis (${available.length})</div>`;
  if (!available.length) html += `<div class="row muted">Nenhuma: conclua a atual para liberar mais.</div>`;
  for (const t of available) {
    const frac = techFraction(t);
    html += `<div class="tech"><div class="tech-head"><b>${escapeHtml(t.name)}</b> <span class="muted">nível ${t.tier}` +
        `${frac > 0 ? ` · ${Math.round(frac * 100)}% pago` : ""}</span><button data-tech="${escapeHtml(t.id)}">Pesquisar</button></div>`;
    html += `<div class="row">Custo: ${amounts(t.cost, "nada")}</div>`;
    html += `<div class="row muted">Libera: ${unlocksText(t)}</div>`;
    if (t.description) html += `<div class="row muted desc">${escapeHtml(t.description)}</div>`;
    html += `</div>`;
  }
  const done = [...r.completed].map(id => game.techs[id]).filter(Boolean);
  html += `<div class="sec">Concluídas (${done.length})</div>` +
      `<div class="row muted">${done.map(t => escapeHtml(t.name)).join(" · ") || "nenhuma"}</div>`;
  body.innerHTML = html;
  body.scrollTop = scroll;
}

document.getElementById("researchBody").addEventListener("click", e => {
  if (e.target.closest("button[data-goal]")) { sendCommand({ type: "deliverGoal" }); return; }
  const b = e.target.closest("button[data-tech]");
  if (b) sendCommand({ type: "research", tech: b.dataset.tech || null });
});
document.getElementById("btnResearch").onclick = () => toggleResearch();
document.getElementById("researchClose").onclick = () => toggleResearch(false);

// ---------- desenho ----------
function drawChunks() {
  const n = map.chunkSize, s = scale();
  const r = visibleChunkRange();
  ctx.imageSmoothingEnabled = false;
  for (let cy = r.cy0; cy <= r.cy1; cy++) {
    for (let cx = r.cx0; cx <= r.cx1; cx++) {
      const c = map.chunks.get(key(cx, cy));
      const p = worldToScreen(cx * n, cy * n);
      // +1 px evita frestas entre chunks por arredondamento
      if (c && !c.hidden) ctx.drawImage(c.img, Math.floor(p.x), Math.floor(p.y), Math.ceil(n * s) + 1, Math.ceil(n * s) + 1);
      else { ctx.fillStyle = c ? "#0b0d11" : "#161a20"; ctx.fillRect(p.x, p.y, n * s + 1, n * s + 1); }   // névoa ou carregando
    }
  }
}

function drawGrid() {
  const s = scale();
  const tl = screenToWorld(0, 0), br = screenToWorld(innerWidth, innerHeight);
  const line = (step, color, width) => {
    ctx.strokeStyle = color; ctx.lineWidth = width; ctx.beginPath();
    for (let x = Math.floor(tl.x / step) * step; x <= br.x; x += step) {
      const sx = worldToScreen(x, 0).x;
      ctx.moveTo(sx, 0); ctx.lineTo(sx, innerHeight);
    }
    for (let y = Math.floor(tl.y / step) * step; y <= br.y; y += step) {
      const sy = worldToScreen(0, y).y;
      ctx.moveTo(0, sy); ctx.lineTo(innerWidth, sy);
    }
    ctx.stroke();
  };
  if (s >= 12) line(1, "rgba(0,0,0,.18)", 1);   // grade de tiles só de perto
  line(map.chunkSize, "rgba(0,0,0,.35)", 1);
}

function drawDepositLabels() {
  const s = scale();
  if (s < 10) return;
  ctx.font = "12px system-ui, sans-serif";
  ctx.textAlign = "center";
  ctx.textBaseline = "middle";
  const r = visibleChunkRange();
  for (let cy = r.cy0; cy <= r.cy1; cy++) {
    for (let cx = r.cx0; cx <= r.cx1; cx++) {
      const c = map.chunks.get(key(cx, cy));
      if (!c) continue;
      for (const d of c.deposits) {
        const p = worldToScreen(d.x + 0.5, d.y + 0.5);
        const name = (map.resources[d.resource] || { name: d.resource }).name;
        const text = `${name} ×${d.richness}`;
        const w = ctx.measureText(text).width + 8;
        ctx.fillStyle = "rgba(16,19,24,.75)";
        ctx.fillRect(p.x - w / 2, p.y - 9, w, 18);
        ctx.fillStyle = "#e4e7ec";
        ctx.fillText(text, p.x, p.y);
      }
    }
  }
}

function drawCore() {
  // Núcleo Central: 3x3 tiles centrados na origem
  const s = scale();
  const p = worldToScreen(-1, -1);
  ctx.fillStyle = "#e8e3d3"; ctx.fillRect(p.x, p.y, 3 * s, 3 * s);
  ctx.strokeStyle = "#14171c"; ctx.lineWidth = 2; ctx.strokeRect(p.x, p.y, 3 * s, 3 * s);
  ctx.strokeStyle = "#e0a43a"; ctx.lineWidth = Math.max(1, s * 0.12);
  ctx.strokeRect(p.x + s * 0.4, p.y + s * 0.4, 2.2 * s, 2.2 * s);
  if (s >= 14) {
    ctx.font = "600 12px system-ui, sans-serif"; ctx.textAlign = "center"; ctx.textBaseline = "middle";
    ctx.fillStyle = "#14171c"; ctx.fillText("Núcleo", p.x + 1.5 * s, p.y + 1.5 * s);
  }
}

function drawBuilding(b, s, alpha, outline) {
  const { w, h } = footprint(b.machine, b.rotation);
  const p = worldToScreen(b.x, b.y);
  const m = game.machines[b.machine] || { kind: "", name: b.machine };
  const inset = Math.min(2, s * 0.06);
  ctx.globalAlpha = alpha;
  ctx.fillStyle = outline || KIND_COLOR[m.kind] || "#999";
  ctx.fillRect(p.x + inset, p.y + inset, w * s - 2 * inset, h * s - 2 * inset);
  ctx.globalAlpha = 1;
  ctx.strokeStyle = outline || "#14171c";
  ctx.lineWidth = Math.max(1, s * 0.06);
  ctx.strokeRect(p.x + inset, p.y + inset, w * s - 2 * inset, h * s - 2 * inset);
  if (s < 8) return;
  const hasFront = !["storage", "tank", "generator", "accumulator"].includes(m.role);
  if (!hasFront) {
    if (s * Math.min(w, 3) >= 60 && m.role !== "tank") {   // o tanque escreve o nome sobre o nível
      ctx.font = "11px system-ui, sans-serif"; ctx.textAlign = "center"; ctx.textBaseline = "top";
      ctx.fillStyle = "#e4e7ec";
      ctx.fillText(m.name, p.x + w * s / 2, p.y + inset + 3, w * s - 6);
    }
    return;
  }
  // seta da frente: 0 = norte, 1 = leste, 2 = sul, 3 = oeste
  const cx = p.x + w * s / 2, cy = p.y + h * s / 2;
  const r = Math.min(w, h) * s * 0.18;
  const dx = [0, 1, 0, -1][b.rotation], dy = [-1, 0, 1, 0][b.rotation];
  const reach = (b.rotation % 2 === 0 ? h : w) * s / 2 - r * 0.6;   // do centro até perto da borda da frente
  const tipX = cx + dx * reach, tipY = cy + dy * reach;
  ctx.fillStyle = "rgba(20,23,28,.55)";
  ctx.beginPath();
  ctx.moveTo(tipX, tipY);
  ctx.lineTo(tipX - dx * r * 1.4 + dy * r, tipY - dy * r * 1.4 - dx * r);
  ctx.lineTo(tipX - dx * r * 1.4 - dy * r, tipY - dy * r * 1.4 + dx * r);
  ctx.fill();
  if (s * Math.min(w, 3) < 60) return;
  ctx.font = "11px system-ui, sans-serif";
  ctx.textAlign = "center";
  ctx.textBaseline = "middle";
  ctx.fillStyle = "#14171c";
  ctx.fillText(m.name, cx, cy, w * s - 6);
}

const isBelt = machineId => (game.machines[machineId] || {}).role === "belt";
const isPipe = machineId => (game.machines[machineId] || {}).role === "pipe";
const FLUID_ROLES = new Set(["pipe", "tank", "pump", "valve"]);
/** Se a construção liga com tubos: peças de fluido e máquinas produtoras. */
function connectsFluid(id) {
  const b = game.buildings.get(id);
  const m = b && game.machines[b.machine];
  if (!m) return false;
  return FLUID_ROLES.has(m.role) || (!m.role && (m.categories || []).length > 0);
}

/** Tubo: um cano com braços para os vizinhos que ligam, e o fluido da rede por dentro. */
function drawPipe(b, s) {
  const p = worldToScreen(b.x, b.y);
  const cx = p.x + s / 2, cy = p.y + s / 2;
  const st = game.factory.pipes.get(b.id);
  const fluidColor = st && st.fluid ? itemColor(st.fluid) : null;
  if (s < 6) {
    ctx.fillStyle = fluidColor || "#6f7885";
    ctx.fillRect(p.x, p.y, s, s);
    return;
  }
  const arms = [[0, -1], [1, 0], [0, 1], [-1, 0]].filter(([dx, dy]) => {
    const id = game.occupied.get(key(b.x + dx, b.y + dy));
    return id !== undefined && connectsFluid(id);
  });
  const layer = (color, width) => {
    ctx.strokeStyle = color;
    ctx.fillStyle = color;
    ctx.lineWidth = width;
    ctx.beginPath();
    for (const [dx, dy] of arms) { ctx.moveTo(cx, cy); ctx.lineTo(cx + dx * s / 2, cy + dy * s / 2); }
    ctx.stroke();
    ctx.beginPath();
    ctx.arc(cx, cy, width / 2, 0, Math.PI * 2);
    ctx.fill();
  };
  ctx.lineCap = "butt";
  layer("#14171c", s * 0.5);
  layer("#6f7885", s * 0.38);
  if (fluidColor) {
    ctx.globalAlpha = 0.35 + 0.65 * st.fill;
    layer(fluidColor, s * 0.22);
    ctx.globalAlpha = 1;
  }
}

/** Nível de fluido de um tanque, de baixo para cima. */
function drawTankLevel(b, s) {
  const st = game.factory.pipes.get(b.id);
  const { w, h } = footprint(b.machine, b.rotation);
  const p = worldToScreen(b.x, b.y);
  const pad = Math.max(2, s * 0.18);
  const inner = h * s - 2 * pad;
  ctx.fillStyle = "#1b2029";
  ctx.fillRect(p.x + pad, p.y + pad, w * s - 2 * pad, inner);
  if (st && st.fluid) {
    ctx.globalAlpha = 0.9;
    ctx.fillStyle = itemColor(st.fluid);
    ctx.fillRect(p.x + pad, p.y + pad + inner * (1 - st.fill), w * s - 2 * pad, inner * st.fill);
    ctx.globalAlpha = 1;
  }
  if (s * Math.min(w, 3) >= 60) {
    const m = game.machines[b.machine] || { name: b.machine };
    ctx.font = "11px system-ui, sans-serif"; ctx.textAlign = "center"; ctx.textBaseline = "middle";
    ctx.fillStyle = "#e4e7ec";
    ctx.fillText(m.name, p.x + w * s / 2, p.y + h * s / 2, w * s - 6);
  }
}

/** Esteira: faixa escura com setas que andam na velocidade dela. */
function drawBelt(b, s, now) {
  const p = worldToScreen(b.x, b.y);
  ctx.save();
  ctx.translate(p.x + s / 2, p.y + s / 2);
  ctx.rotate(b.rotation * Math.PI / 2);   // no sistema local a frente é para cima (-y)
  ctx.fillStyle = "#2b2f36";
  ctx.fillRect(-s / 2, -s / 2, s, s);
  ctx.fillStyle = KIND_COLOR.logistica;
  const rail = Math.max(1, s * 0.1);
  ctx.fillRect(-s / 2, -s / 2, rail, s);
  ctx.fillRect(s / 2 - rail, -s / 2, rail, s);
  if (s >= 10) {
    ctx.beginPath();
    ctx.rect(-s / 2, -s / 2, s, s);
    ctx.clip();
    const m = game.machines[b.machine] || {};
    const st = game.factory.belts.get(b.id);
    const tilesPerSecond = st ? st.speed * game.tps : 2 * (m.speed || 1);
    const phase = (now / 1000 * tilesPerSecond) % 0.5;
    ctx.strokeStyle = "rgba(201,184,58,.45)";
    ctx.lineWidth = Math.max(1, s * 0.06);
    ctx.beginPath();
    for (const off of [0, 0.5]) {
      const y = (0.25 - ((off + phase) % 1)) * s;   // de baixo (entrada) para cima (saída)
      ctx.moveTo(-s * 0.22, y + s * 0.12);
      ctx.lineTo(0, y);
      ctx.lineTo(s * 0.22, y + s * 0.12);
    }
    ctx.stroke();
  }
  ctx.restore();
}

/**
 * Itens de uma esteira, andando entre as atualizações do servidor com as mesmas regras dele
 * (velocidade e distância mínima), para não parecer que pulam.
 */
function drawBeltItems(b, s, now) {
  const st = game.factory.belts.get(b.id);
  if (!st || !st.items.length || s < 5) return;
  const elapsed = Math.min(10, (now - game.factory.at) / 1000 * game.tps);
  const dx = [0, 1, 0, -1][b.rotation], dy = [-1, 0, 1, 0][b.rotation];
  const r = Math.max(2, s * 0.17);
  let limit = 1;
  for (const it of st.items) {   // da frente para trás
    const pos = Math.max(it.pos, Math.min(it.pos + st.speed * elapsed, limit));
    limit = pos - 0.25;
    const c = worldToScreen(b.x + 0.5 + dx * (pos - 0.5), b.y + 0.5 + dy * (pos - 0.5));
    ctx.fillStyle = itemColor(it.item);
    ctx.beginPath();
    ctx.arc(c.x, c.y, r, 0, Math.PI * 2);
    ctx.fill();
    if (s >= 14) { ctx.strokeStyle = "#14171c"; ctx.lineWidth = 1; ctx.stroke(); }
  }
}

/** Situação, progresso e receita de uma produtora; nível de um armazém. */
function drawOverlay(b, s) {
  const { w, h } = footprint(b.machine, b.rotation);
  const p = worldToScreen(b.x, b.y);
  const pad = Math.max(2, s * 0.12);
  const m = game.factory.machines.get(b.id);
  const st = game.factory.storages.get(b.id);
  const fill = m ? m.progress : st ? st.total / st.capacity : null;
  if (fill !== null && s * w >= 16) {
    const bh = Math.max(2, s * 0.1);
    const bx = p.x + pad, by = p.y + h * s - pad - bh, bw = w * s - 2 * pad;
    ctx.fillStyle = "rgba(20,23,28,.6)";
    ctx.fillRect(bx, by, bw, bh);
    ctx.fillStyle = m ? "#7cc35a" : "#e8e3d3";
    ctx.fillRect(bx, by, bw * Math.min(1, fill), bh);
  }
  if (m) {
    const r = Math.max(2.5, Math.min(7, s * 0.14));
    ctx.fillStyle = m.status.color;
    ctx.beginPath();
    ctx.arc(p.x + w * s - pad - r, p.y + pad + r, r, 0, Math.PI * 2);
    ctx.fill();
    ctx.strokeStyle = "#14171c"; ctx.lineWidth = 1; ctx.stroke();
    if (m.recipe && s * Math.min(w, 3) >= 60) {
      ctx.font = "10px system-ui, sans-serif";
      ctx.textAlign = "center"; ctx.textBaseline = "middle";
      ctx.fillStyle = "rgba(20,23,28,.8)";
      ctx.fillText(recipeName(m.recipe), p.x + w * s / 2, p.y + h * s / 2 + 13, w * s - 6);
    }
  }
}

function drawSelection(s) {
  const b = game.selected !== null && game.buildings.get(game.selected);
  if (!b) return;
  const { w, h } = footprint(b.machine, b.rotation);
  const p = worldToScreen(b.x, b.y);
  ctx.save();
  ctx.strokeStyle = "#ffffff";
  ctx.lineWidth = 2;
  ctx.setLineDash([5, 4]);
  ctx.strokeRect(p.x - 2, p.y - 2, w * s + 4, h * s + 4);
  ctx.restore();
}

function drawBuildings() {
  const s = scale();
  const now = performance.now();
  const tl = screenToWorld(0, 0), br = screenToWorld(innerWidth, innerHeight);
  const visible = [], visiblePoles = [], stations = [];
  for (const b of game.buildings.values()) {
    if (b.x > br.x || b.y > br.y || b.x + 16 < tl.x || b.y + 16 < tl.y) continue;
    visible.push(b);
    if (isBelt(b.machine)) drawBelt(b, s, now);
    else if (isPipe(b.machine)) drawPipe(b, s);
    else if (isPole(b.machine)) visiblePoles.push(b);
    else if (isTower(b.machine)) stations.push(b);
    else {
      drawBuilding(b, s, 1, null);
      if (isSubstation(b.machine)) stations.push(b);
      if ((game.machines[b.machine] || {}).role === "tank") drawTankLevel(b, s);
      drawOverlay(b, s);
    }
  }
  // itens por cima de tudo, para não sumirem sob a esteira seguinte
  for (const b of visible) if (isBelt(b.machine)) drawBeltItems(b, s, now);
  drawTunnels(s, visible);
  drawPower(s, visiblePoles, stations.filter(b => isSubstation(b.machine)));
  drawHighVoltage(s, stations);
  drawSelection(s);
}

const isPole = machineId => (game.machines[machineId] || {}).role === "pole";
const isTower = machineId => (game.machines[machineId] || {}).role === "tower";
const isSubstation = machineId => (game.machines[machineId] || {}).role === "substation";
const poleCenter = b => ({ x: b.x + 0.5, y: b.y + 0.5 });

/** Se dois postes se ligam (mesma regra do servidor: distância entre centros até o menor alcance). */
function polesLink(a, b) {
  const ra = game.machines[a.machine].wire, rb = game.machines[b.machine].wire;
  const ca = poleCenter(a), cb = poleCenter(b);
  return Math.hypot(ca.x - cb.x, ca.y - cb.y) <= Math.min(ra, rb) + 1e-9;
}

/** Se algum tile do retângulo fica na área que `b` (poste ou subestação) abastece. */
function inSupplyOf(b, x, y, w, h) {
  const r = game.machines[b.machine].supply, f = footprint(b.machine, b.rotation || 0);
  return x < b.x + f.w + r && x + w > b.x - r && y < b.y + f.h + r && y + h > b.y - r;
}

/** Se algum tile do retângulo fica na área de algum poste ou subestação. */
function inPoleSupply(x, y, w, h) {
  for (const b of game.buildings.values()) {
    if ((isPole(b.machine) || isSubstation(b.machine)) && inSupplyOf(b, x, y, w, h)) return true;
  }
  return false;
}

/** Ferramenta ou seleção que pede para ver as áreas dos postes. */
function showsPowerAreas() {
  const tool = game.tool && game.machines[game.tool];
  if (tool && tool.boost) return false;   // energia opcional: não polui a tela ao construir esteiras
  if (tool && (tool.role === "pole" || tool.role === "substation" || tool.role === "microwave" || tool.power > 0)) return true;
  const sel = game.selected !== null && game.buildings.get(game.selected);
  return !!(sel && (isPole(sel.machine) || isSubstation(sel.machine) || (game.machines[sel.machine] || {}).power > 0));
}

/** Postes, os fios entre eles e até as subestações e, quando interessa, a área que cada um abastece. */
function drawPower(s, poles, substations) {
  if (!poles.length && !substations.length) return;
  if (showsPowerAreas()) {
    ctx.fillStyle = "rgba(74,208,224,.10)";
    ctx.strokeStyle = "rgba(74,208,224,.45)";
    ctx.lineWidth = 1;
    for (const b of [...poles, ...substations]) {
      const r = game.machines[b.machine].supply, f = footprint(b.machine, b.rotation);
      const p = worldToScreen(b.x - r, b.y - r);
      ctx.fillRect(p.x, p.y, (2 * r + f.w) * s, (2 * r + f.h) * s);
      ctx.strokeRect(p.x, p.y, (2 * r + f.w) * s, (2 * r + f.h) * s);
    }
  }
  // fios: também para postes fora da tela, se ligados a um visível
  const near = [...game.buildings.values()].filter(b => isPole(b.machine)
      && poles.some(v => Math.abs(v.x - b.x) <= 16 && Math.abs(v.y - b.y) <= 16));
  ctx.strokeStyle = "rgba(40,30,20,.85)";
  ctx.lineWidth = Math.max(1, s * 0.05);
  ctx.beginPath();
  for (const a of poles) {
    for (const b of near) {
      if (b === a || (poles.includes(b) && b.id < a.id) || !polesLink(a, b)) continue;
      const pa = worldToScreen(a.x + 0.5, a.y + 0.5), pb = worldToScreen(b.x + 0.5, b.y + 0.5);
      ctx.moveTo(pa.x, pa.y);
      ctx.lineTo(pb.x, pb.y);
    }
  }
  for (const b of substations) {   // postes na área da subestação estão ligados a ela
    const f = footprint(b.machine, b.rotation);
    for (const a of poles) {
      if (!inSupplyOf(b, a.x, a.y, 1, 1)) continue;
      const pa = worldToScreen(a.x + 0.5, a.y + 0.5), pb = worldToScreen(b.x + f.w / 2, b.y + f.h / 2);
      ctx.moveTo(pa.x, pa.y);
      ctx.lineTo(pb.x, pb.y);
    }
  }
  ctx.stroke();
  for (const b of poles) {
    const c = worldToScreen(b.x + 0.5, b.y + 0.5);
    ctx.fillStyle = "#6b4a2a";
    ctx.fillRect(c.x - s * 0.12, c.y - s * 0.4, s * 0.24, s * 0.8);
    ctx.fillStyle = KIND_COLOR.energia;
    ctx.beginPath();
    ctx.arc(c.x, c.y - s * 0.3, Math.max(2, s * 0.16), 0, Math.PI * 2);
    ctx.fill();
    ctx.strokeStyle = "#14171c"; ctx.lineWidth = 1; ctx.stroke();
  }
}

/** Torres e cabos de alta tensão. Os cabos vêm do servidor: as pontas podem estar longe da tela. */
function drawHighVoltage(s, stations) {
  for (const b of stations) {
    if (!isTower(b.machine)) continue;
    const f = footprint(b.machine, b.rotation);
    const p = worldToScreen(b.x, b.y), w = f.w * s, h = f.h * s;
    ctx.strokeStyle = "#14171c"; ctx.lineWidth = Math.max(3, s * 0.2);
    for (let pass = 0; pass < 2; pass++) {
      ctx.beginPath();
      ctx.moveTo(p.x + w * 0.1, p.y + h * 0.95); ctx.lineTo(p.x + w / 2, p.y + h * 0.05); ctx.lineTo(p.x + w * 0.9, p.y + h * 0.95);
      ctx.moveTo(p.x + w * 0.1, p.y + h * 0.35); ctx.lineTo(p.x + w * 0.9, p.y + h * 0.35);
      ctx.moveTo(p.x + w * 0.24, p.y + h * 0.65); ctx.lineTo(p.x + w * 0.76, p.y + h * 0.65);
      ctx.stroke();
      ctx.strokeStyle = "#b9c2cf"; ctx.lineWidth = Math.max(1.5, s * 0.09);
    }
  }
  const cables = game.powerLines.lines.filter(l => !l[4]), beams = game.powerLines.lines.filter(l => l[4]);
  if (beams.length) {
    ctx.save();
    ctx.strokeStyle = "rgba(212,122,232,.75)";
    ctx.lineWidth = Math.max(1.5, s * 0.08);
    ctx.setLineDash([10, 8]);
    ctx.beginPath();
    for (const [x0, y0, x1, y1] of beams) {
      const a = worldToScreen(x0, y0), b = worldToScreen(x1, y1);
      ctx.moveTo(a.x, a.y);
      ctx.lineTo(b.x, b.y);
    }
    ctx.stroke();
    ctx.restore();
  }
  if (!cables.length) return;
  for (const [color, width] of [["rgba(20,23,28,.8)", Math.max(3, s * 0.12)], ["#e8c95a", Math.max(1.2, s * 0.05)]]) {
    ctx.strokeStyle = color;
    ctx.lineWidth = width;
    ctx.beginPath();
    for (const [x0, y0, x1, y1] of cables) {
      const a = worldToScreen(x0, y0), b = worldToScreen(x1, y1);
      ctx.moveTo(a.x, a.y);
      ctx.lineTo(b.x, b.y);
    }
    ctx.stroke();
  }
}

/** Aviso sobre energia para a prévia (não impede construir). */
function powerHint(machineId, x, y, w, h) {
  const m = game.machines[machineId];
  if (!m) return "";
  if (m.role === "tower" || m.role === "substation" || m.role === "microwave") {
    const mw = m.role === "microwave";
    const alone = mw && ![...game.buildings.values()].some(b => isSubstation(b.machine) && inSupplyOf(b, x, y, w, h));
    const where = alone ? " · fora da área de uma subestação" : "";
    const dist = game.powerLines.nodes.filter(n => !!n[3] === mw).map(([nx, ny, wire]) => ({ d: Math.hypot(x + w / 2 - nx, y + h / 2 - ny), wire }))
        .sort((a, b) => a.d - b.d)[0];
    if (!dist) return where + (mw ? " · primeira estação" : " · primeira peça de uma linha");
    return where + (dist.d <= Math.min(m.wire, dist.wire) ? ` · liga ${mw ? "à estação" : "à linha"} (a ${Math.round(dist.d)} tiles)`
        : ` · fora do alcance da ${mw ? "estação" : "linha"} mais próxima (${Math.round(dist.d)} de ${m.wire} tiles)`);
  }
  if (game.research.unlockAll) return "";
  if (m.role === "pole") {
    const fake = { machine: machineId, x, y };
    const n = [...game.buildings.values()].filter(b => isPole(b.machine) && polesLink(fake, b)).length;
    return n ? ` · liga a ${n} poste${n === 1 ? "" : "s"}` : " · nenhum poste ao alcance";
  }
  if (m.boost) return inPoleSupply(x, y, w, h) ? ` · na área de um poste: até +${Math.round(m.boost * 100)}% de velocidade` : "";
  if (m.power > 0 && !inPoleSupply(x, y, w, h)) {
    return m.role === "generator" || m.role === "accumulator" ? " · fora da área de postes"
        : " · sem energia aqui: ponha um poste perto";
  }
  return "";
}

/** Prévia sob o cursor: verde se as regras locais deixam, vermelho se não. */
function drawCursor() {
  const s = scale();
  const w = screenToWorld(mouse.x, mouse.y);
  const tx = Math.floor(w.x), ty = Math.floor(w.y);
  const hint = document.getElementById("toolHint");
  if (game.tool === "remove") {
    hint.textContent = "Remover: clique numa construção perto do personagem (o custo volta para a mochila)";
    const id = game.occupied.get(key(tx, ty));
    const b = id === undefined ? null : game.buildings.get(id);
    if (b && !canEdit(b)) hint.textContent = `Remover: é de ${ownerName(b)}, que não deu permissão a você`;
    if (id !== undefined) drawBuilding(game.buildings.get(id), s, 0.5, "#e86a5a");
    return;
  }
  if (!game.tool) { hint.textContent = ""; return; }
  const p = placementAt(tx, ty);
  const problem = placementProblem(game.tool, p.x, p.y, p.w, p.h);
  drawBuilding({ machine: game.tool, x: p.x, y: p.y, rotation: game.rotation }, s, 0.45,
      problem ? "#e86a5a" : "#7cc35a");
  hint.textContent = `${game.machines[game.tool].name} ${p.w}x${p.h} · custo: ${costText(buildCost(game.tool))}` +
      (problem ? ` · ${problem}` : powerHint(game.tool, p.x, p.y, p.w, p.h) + tunnelHint(game.tool, p.x, p.y));
}

// ---------- personagem ----------
function applyMe(msg) {
  if (msg.x === undefined) return;
  const first = !game.me;
  const prev = game.me && JSON.stringify([game.me.backpack, game.me.nearCore, game.me.capacity]);
  game.me = msg;
  if (first) { camera.x = msg.x; camera.y = msg.y; }
  if (prev !== JSON.stringify([msg.backpack, msg.nearCore, msg.capacity])) {
    renderBackpack();
    refreshToolButtons();
  }
}

/** Chunks que saíram da névoa: esquece os escondidos, para o carregamento buscar o terreno. */
function applyExplored(chunks) {
  for (let i = 0; i + 1 < chunks.length; i += 2) {
    const k = key(chunks[i], chunks[i + 1]);
    if (map.chunks.has(k) && map.chunks.get(k).hidden) map.chunks.delete(k);
    game.loadedChunks.delete(k);
  }
}

const DONE_TEXT = {
  deposit: n => n ? `${n} ${n === 1 ? "item entregue" : "itens entregues"} ao Núcleo` : "A mochila está vazia",
  withdraw: n => `+${n} na mochila`,
  deliverGoal: n => `${n} ${n === 1 ? "item entregue" : "itens entregues"} à meta`,
  take: n => n ? `${n} ${n === 1 ? "item" : "itens"} na mochila` : "Nada para pegar",
  refuel: n => `${n} de combustível colocado${n === 1 ? "" : "s"}`,
};
const doneText = msg => (DONE_TEXT[msg.action] || (n => `${n}`))(msg.count);

/** Mochila: conteúdo e, perto do Núcleo, entregar e pegar. Refeita só quando muda. */
function renderBackpack() {
  const box = document.getElementById("backpack");
  const me = game.me;
  if (!me) { box.classList.add("hidden"); return; }
  box.classList.remove("hidden");
  const fill = me.capacity ? me.carried / me.capacity : 0;
  let html = `<div class="inspect-head"><b>Mochila</b> <span class="muted">${me.carried} / ${me.capacity}</span></div>`;
  html += `<div class="bar"><div style="width:${Math.min(100, fill * 100)}%"></div></div>`;
  html += `<div class="row">${amounts(me.backpack, "vazia")}</div>`;
  if (me.nearCore) {
    html += `<div class="row"><button data-bp="deposit" ${me.carried ? "" : "disabled"}>Entregar tudo ao Núcleo (E)</button></div>`;
    const stock = Object.entries(game.research.stock).filter(([k]) => !isFluid(k));
    if (stock.length) {
      html += `<div class="sec">Pegar do Núcleo</div>`;
      for (const [k, v] of stock) {
        html += `<div class="take-row"><span class="chip"><i style="background:${itemColor(k)}"></i>${v}× ${escapeHtml(itemName(k))}</span>` +
            `<button data-bp="withdraw" data-item="${escapeHtml(k)}" data-qty="10">+10</button>` +
            `<button data-bp="withdraw" data-item="${escapeHtml(k)}" data-qty="${v}">tudo</button></div>`;
      }
    }
  } else {
    html += `<div class="row muted">Perto do Núcleo dá para entregar e pegar itens.</div>`;
  }
  box.innerHTML = html;
}
document.getElementById("backpack").addEventListener("click", e => {
  const b = e.target.closest("button[data-bp]");
  if (!b) return;
  if (b.dataset.bp === "deposit") sendCommand({ type: "deposit" });
  else sendCommand({ type: "withdraw", item: b.dataset.item, qty: +b.dataset.qty });
});

function drawAvatars() {
  const s = scale();
  // alcance de construção, com uma ferramenta na mão
  if (game.me && game.tool && !game.research.unlockAll) {
    const c = worldToScreen(game.me.x, game.me.y);
    ctx.save();
    ctx.strokeStyle = "rgba(255,255,255,.35)"; ctx.lineWidth = 1.5; ctx.setLineDash([6, 6]);
    ctx.beginPath(); ctx.arc(c.x, c.y, BUILD_REACH * s, 0, Math.PI * 2); ctx.stroke();
    ctx.restore();
  }
  const mine = game.player && game.player.name;
  const list = game.avatars.filter(a => a.name !== mine);
  if (game.me) list.push({ name: mine || "você", x: game.me.x, y: game.me.y, collecting: game.me.collecting,
    progress: game.me.progress, self: true });
  const r = Math.max(4, s * 0.38);
  ctx.font = "600 11px system-ui, sans-serif"; ctx.textAlign = "center"; ctx.textBaseline = "bottom";
  for (const a of list) {
    const p = worldToScreen(a.x, a.y);
    if (a.collecting) {   // linha até o tile sendo coletado
      const t = worldToScreen(a.collecting[0] + 0.5, a.collecting[1] + 0.5);
      ctx.strokeStyle = "rgba(255,255,255,.6)"; ctx.lineWidth = 2;
      ctx.beginPath(); ctx.moveTo(p.x, p.y); ctx.lineTo(t.x, t.y); ctx.stroke();
    }
    ctx.fillStyle = a.self ? "#4fa3e0" : "#e0a43a";
    ctx.beginPath(); ctx.arc(p.x, p.y, r, 0, Math.PI * 2); ctx.fill();
    ctx.strokeStyle = "#14171c"; ctx.lineWidth = 2; ctx.stroke();
    if (a.self && a.collecting && a.progress > 0) {   // progresso da coleta, em volta
      ctx.strokeStyle = "#7cc35a"; ctx.lineWidth = 3;
      ctx.beginPath(); ctx.arc(p.x, p.y, r + 4, -Math.PI / 2, -Math.PI / 2 + a.progress * Math.PI * 2); ctx.stroke();
    }
    const label = a.name;
    const w = ctx.measureText(label).width + 8;
    ctx.fillStyle = "rgba(16,19,24,.75)"; ctx.fillRect(p.x - w / 2, p.y - r - 18, w, 15);
    ctx.fillStyle = "#e4e7ec"; ctx.fillText(label, p.x, p.y - r - 4);
  }
}

// ---------- movimento (WASD ou setas) ----------
const held = new Set();
const MOVE_KEYS = { w: [0, -1], a: [-1, 0], s: [0, 1], d: [1, 0],
  arrowup: [0, -1], arrowleft: [-1, 0], arrowdown: [0, 1], arrowright: [1, 0] };
function sendMove() {
  let dx = 0, dy = 0;
  for (const k of held) { dx += MOVE_KEYS[k][0]; dy += MOVE_KEYS[k][1]; }
  dx = Math.sign(dx); dy = Math.sign(dy);
  const k = `${dx},${dy}`;
  if (k === game.moveSent || !ws || ws.readyState !== WebSocket.OPEN) return;
  game.moveSent = k;
  ws.send(JSON.stringify({ type: "move", dx, dy }));
  if (dx || dy) game.follow = true;   // andar volta a câmera para o personagem
}
addEventListener("keydown", e => {
  if (e.target.tagName === "INPUT" || e.target.tagName === "SELECT") return;
  const k = e.key.toLowerCase();
  if (MOVE_KEYS[k]) { e.preventDefault(); held.add(k); sendMove(); }
});
addEventListener("keyup", e => {
  const k = e.key.toLowerCase();
  if (MOVE_KEYS[k]) { held.delete(k); sendMove(); }
});
addEventListener("blur", () => { held.clear(); sendMove(); });

function frame() {
  ctx.fillStyle = "#101318";
  ctx.fillRect(0, 0, innerWidth, innerHeight);
  if (game.follow && game.me && !drag) {   // a câmera acompanha o personagem, suavemente
    camera.x += (game.me.x - camera.x) * 0.2;
    camera.y += (game.me.y - camera.y) * 0.2;
  }
  if (map.seed !== null) {
    drawChunks();
    drawGrid();
    drawCore();
    drawBuildings();
    drawDepositLabels();
    drawAvatars();
    drawCursor();
    loadMissingChunks();
    loadMissingBuildings();
    updateView();
  }
  requestAnimationFrame(frame);
}

// ---------- entrada: pan, zoom, tile sob o cursor ----------
// Clique sem arrastar = ação da ferramenta; arrastar = mover a câmera. Botão direito remove.
let drag = null;
let press = null;
canvas.addEventListener("mousedown", e => {
  press = { x: e.clientX, y: e.clientY, button: e.button };
  if (e.button === 0 && !game.tool) {
    // sem ferramenta, segurar o clique numa jazida coleta à mão (soltar para)
    const w = screenToWorld(e.clientX, e.clientY);
    const tx = Math.floor(w.x), ty = Math.floor(w.y);
    const info = tileInfo(tx, ty);
    if (info && info.deposit && !game.occupied.has(key(tx, ty))) {
      press.collecting = true;
      if (meDistance(tx, ty, 1, 1) > COLLECT_REACH) toast("Longe demais: chegue mais perto da jazida (WASD)");
      else sendCommand({ type: "collect", x: tx, y: ty });
      return;
    }
  }
  if (e.button === 0) { drag = { x: e.clientX, y: e.clientY }; canvas.classList.add("dragging"); }
});
canvas.addEventListener("contextmenu", e => e.preventDefault());
addEventListener("mouseup", e => {
  drag = null; canvas.classList.remove("dragging");
  if (press && press.collecting) { sendCommand({ type: "stopCollect" }); press = null; return; }
  if (!press || e.target !== canvas) { press = null; return; }
  const moved = Math.hypot(e.clientX - press.x, e.clientY - press.y) > 5;
  const w = screenToWorld(e.clientX, e.clientY);
  const tx = Math.floor(w.x), ty = Math.floor(w.y);
  if (!moved && press.button === 2) removeAt(tx, ty);
  else if (!moved && press.button === 0 && game.tool === "remove") removeAt(tx, ty);
  else if (!moved && press.button === 0 && game.tool) placeAt(tx, ty);
  else if (!moved && press.button === 0) clickWithoutTool(tx, ty);
  press = null;
});
/** Clique sem ferramenta: inspeciona a construção ou abre a pesquisa no Núcleo (coletar é no mousedown). */
function clickWithoutTool(tx, ty) {
  const id = game.occupied.get(key(tx, ty));
  if (id !== undefined) { toggleResearch(false); select(id); return; }
  if (Math.abs(tx) <= 1 && Math.abs(ty) <= 1) { toggleResearch(true); return; }
  select(null);
}

addEventListener("keydown", e => {
  if (e.target.tagName === "INPUT" || e.target.tagName === "SELECT") return;
  if (e.key === "r" || e.key === "R") game.rotation = (game.rotation + (e.shiftKey ? 3 : 1)) % 4;
  else if (e.key === "Escape") { if (game.tool) setTool(null); else { select(null); toggleResearch(false); } }
  else if (e.key === "p" || e.key === "P") toggleResearch();
  else if (e.key === "x" || e.key === "X" || e.key === "Delete") setTool("remove");
  else if (e.key === "f" || e.key === "F") game.follow = !game.follow;
  else if ((e.key === "e" || e.key === "E") && game.me && game.me.nearCore) sendCommand({ type: "deposit" });
});
addEventListener("mousemove", e => {
  mouse = { x: e.clientX, y: e.clientY };
  const w = screenToWorld(e.clientX, e.clientY);
  const tx = Math.floor(w.x), ty = Math.floor(w.y);
  document.getElementById("cursor").textContent = `${tx}, ${ty}`;
  const info = tileInfo(tx, ty);
  let text = "";
  if (info) {
    text = info.terrain ? info.terrain.name : "";
    if (info.deposit) {
      const res = map.resources[info.deposit.resource] || { name: info.deposit.resource };
      text += ` · ${res.name} (riqueza ×${info.deposit.richness}, ${info.deposit.tiles} tiles)`;
      if (!game.occupied.has(key(tx, ty))) text += " · segure o clique para coletar";
    }
    const id = game.occupied.get(key(tx, ty));
    if (id !== undefined) {
      const b = game.buildings.get(id);
      text += ` · ${(game.machines[b.machine] || { name: b.machine }).name} #${b.id}`;
      const m = game.factory.machines.get(id);
      if (m) text += ` · ${m.status.label}`;
      const pipe = game.factory.pipes.get(id);
      if (pipe) text += ` · ${pipe.fluid ? `${itemName(pipe.fluid)} ${Math.round(pipe.fill * 100)}%` : "vazio"}`;
    }
  }
  document.getElementById("tileInfo").textContent = text;
  if (!drag) return;
  if (Math.hypot(e.clientX - press.x, e.clientY - press.y) > 5) game.follow = false;   // arrastar solta a câmera
  camera.x -= (e.clientX - drag.x) / scale();
  camera.y -= (e.clientY - drag.y) / scale();
  drag = { x: e.clientX, y: e.clientY };
});
canvas.addEventListener("wheel", e => {
  e.preventDefault();
  const before = screenToWorld(e.clientX, e.clientY);
  camera.zoom = Math.min(MAX_ZOOM, Math.max(MIN_ZOOM, camera.zoom * Math.exp(-e.deltaY * 0.001)));
  const after = screenToWorld(e.clientX, e.clientY);
  camera.x += before.x - after.x;   // mantém fixo o ponto sob o cursor
  camera.y += before.y - after.y;
}, { passive: false });

// ---------- dados e servidor ----------
async function init() {
  try {
    const [data, info] = await Promise.all([
      fetch("/api/data").then(r => r.json()),
      fetch("/api/map").then(r => r.json()),
    ]);
    document.getElementById("dataInfo").textContent =
      `${Object.keys(data.materials).length} materiais · ${Object.keys(data.recipes).length} receitas · ` +
      `${Object.keys(data.techs).length} tecnologias`;
    initBuildTools(data);
    renderResearch();
    for (const r of Object.values(data.resources)) {
      map.resources[r.id] = { name: r.name, color: r.color, rgb: hexToRgb(r.color) };
    }
    map.chunkSize = info.chunkSize;
    map.terrains = info.terrains;
    map.terrainRgb = info.terrains.map(t => hexToRgb(t.color));
    setSeed(info.seed);
  } catch (e) {
    document.getElementById("dataInfo").textContent = "falha ao carregar os dados do servidor";
  }
  requestAnimationFrame(frame);
}

const KIND_LABEL = { producao: "Produção", fluidos: "Fluidos", quimica: "Química", logistica: "Logística",
  armazenamento: "Armazenamento", pesquisa: "Pesquisa", energia: "Energia" };

function initBuildTools(data) {
  game.machines = data.machines;
  for (const m of Object.values(data.materials)) game.materials[m.id] = m;
  for (const r of Object.values(data.recipes)) game.recipes[r.id] = r;
  for (const m of Object.values(data.materials)) if (m.color) game.itemColor[m.id] = m.color;
  game.goalList = Object.values(data.goals || {}).sort((a, b) => a.tier - b.tier);
  renderResearch();   // as metas podem ter chegado pelo WebSocket antes dos dados
  for (const t of Object.values(data.techs)) {
    game.techs[t.id] = t;
    for (const m of t.unlocks.machines) game.techOfMachine[m] ??= t.id;
    for (const r of t.unlocks.recipes) game.techOfRecipe[r] ??= t.id;
  }
  // itens extraídos ficam com a cor da jazida
  const resourceColor = {};
  for (const r of Object.values(data.resources)) resourceColor[r.id] = r.color;
  for (const r of Object.values(data.recipes)) {
    if (!r.resource || !resourceColor[r.resource]) continue;
    for (const out of Object.keys(r.outputs || {})) game.itemColor[out] ||= resourceColor[r.resource];
  }
  // mesma regra do servidor: extrai os recursos das receitas das suas categorias
  const byCategory = {};
  for (const r of Object.values(data.recipes)) {
    if (r.resource) (byCategory[r.category] ||= new Set()).add(r.resource);
  }
  for (const m of Object.values(data.machines)) {
    game.extractable[m.id] = new Set(m.categories.flatMap(c => [...(byCategory[c] || [])]));
  }
  // uma aba por tipo; a linha de baixo mostra as máquinas da aba escolhida
  const tabs = document.getElementById("toolTabs"), row = document.getElementById("toolRow");
  const groups = {};
  for (const m of Object.values(data.machines).filter(m => !m.virtual).sort((a, b) => a.tier - b.tier)) {
    (groups[m.kind] ||= []).push(m);
  }
  const showKind = kind => {
    for (const t of tabs.children) t.classList.toggle("active", t.dataset.kind === kind);
    row.innerHTML = "";
    for (const m of groups[kind]) {
      const b = document.createElement("button");
      b.dataset.tool = m.id;
      b.dataset.baseTitle = `${m.name} · tier ${m.tier} · ${m.width}x${m.height}` +
          (game.extractable[m.id].size ? " · fica sobre uma jazida" : "") +
          (m.role === "generator" ? ` · gera até ${m.power} kW`
              : m.role === "accumulator" ? ` · guarda ${m.capacity / 1000} MJ, até ${m.power} kW`
              : m.boost ? ` · +${Math.round(m.boost * 100)}% de velocidade com ${m.power} kW (opcional)`
              : m.power > 0 ? ` · consome ${m.power} kW` : "") +
          (m.role === "pole" ? ` · liga postes a até ${m.wire} tiles, abastece ${2 * m.supply + 1}x${2 * m.supply + 1}`
              : m.role === "tower" || m.role === "substation" ? ` · alta tensão: liga a até ${m.wire} tiles` +
                  (m.supply ? `, abastece ${2 * m.supply + m.width}x${2 * m.supply + m.height}` : "") : "") +
          (m.role === "microwave" ? ` · sem fio: liga a até ${m.wire} tiles, perde ${Math.round(m.loss * 100)}%` : "") +
          (m.limit ? ` · leva até ${m.limit / 1000} MW` : "");
      b.innerHTML = `${m.name} <span class="muted">${m.width}x${m.height}</span>`;
      b.style.borderLeftColor = KIND_COLOR[kind] || "#ccc";
      b.classList.toggle("active", game.tool === m.id);
      b.onclick = () => setTool(m.id);
      row.appendChild(b);
    }
    refreshToolButtons();
  };
  for (const kind of Object.keys(groups)) {
    const t = document.createElement("button");
    t.dataset.kind = kind;
    t.className = "tab";
    t.style.color = KIND_COLOR[kind] || "#ccc";
    t.textContent = KIND_LABEL[kind] || kind;
    t.onclick = () => showKind(kind);
    tabs.appendChild(t);
  }
  showKind(Object.keys(groups)[0]);
  document.getElementById("btnRemove").onclick = () => setTool("remove");
}

// ---------- login ----------
// O cookie da sessão é HttpOnly: a página não o vê; só pergunta ao servidor quem está logado.
let reconnectTimer = null;

/** O jogador logado, null se não há login, ou undefined se o servidor não respondeu. */
async function fetchMe() {
  try {
    const r = await fetch("/api/auth/me");
    if (r.ok) return await r.json();
    if (r.status === 401) {
      const b = await r.json().catch(() => ({}));
      document.getElementById("btnRegister").hidden = b.registration === false;
      return null;
    }
  } catch { /* servidor fora do ar */ }
  return undefined;
}

/** Confere o login: conecta se houver, mostra a tela de login se não, tenta de novo se o servidor sumiu. */
/** Por que o servidor fechou a última conexão, para explicar na tela de login. */
let closeReason = "";
const CLOSE_TEXT = {
  kicked: "Um administrador desconectou você. Entre de novo para voltar",
  blocked: "Um administrador bloqueou esta conta",
};

async function ensureSession() {
  clearTimeout(reconnectTimer);
  const me = await fetchMe();
  if (me === undefined) { reconnectTimer = setTimeout(ensureSession, 2000); return; }
  if (me === null) { setPlayer(null); showLogin(CLOSE_TEXT[closeReason]); return; }
  setPlayer(me);
  connect();
}

function setPlayer(p) {
  const changed = (game.player && game.player.name) !== (p && p.name) || (game.player && game.player.admin) !== (p && p.admin);
  game.player = p;
  document.getElementById("playerName").textContent = p ? p.name : "—";
  document.getElementById("playerRole").textContent = p && p.admin ? "(admin)" : "";
  document.getElementById("btnLogout").hidden = !p;
  document.getElementById("adminLine").hidden = !(p && p.admin);
  if (!p || !p.admin) document.getElementById("admin").classList.add("hidden");
  if (changed) refreshSaves();   // o botão Carregar só aparece para administradores
}

function showLogin(message) {
  document.getElementById("login").classList.remove("hidden");
  document.getElementById("loginError").textContent = message || "";
  document.getElementById("loginName").focus();
}

async function submitLogin(action) {
  const form = document.getElementById("loginForm");
  if (!form.reportValidity()) return;
  const err = document.getElementById("loginError");
  const body = JSON.stringify({ name: document.getElementById("loginName").value.trim(),
    password: document.getElementById("loginPass").value });
  err.textContent = "";
  for (const b of form.querySelectorAll("button")) b.disabled = true;
  try {
    const r = await fetch(`/api/auth/${action}`, { method: "POST", headers: { "Content-Type": "application/json" }, body });
    const data = await r.json().catch(() => ({}));
    if (!r.ok) { err.textContent = data.message || `Falha (${r.status})`; return; }
    document.getElementById("loginPass").value = "";
    document.getElementById("login").classList.add("hidden");
    setPlayer(data);
    if (action === "register") toast(data.admin ? "Conta criada. Você é o administrador deste servidor" : "Conta criada", "info");
    connect();
  } catch {
    err.textContent = "Sem conexão com o servidor";
  } finally {
    for (const b of form.querySelectorAll("button")) b.disabled = false;
  }
}

document.getElementById("loginForm").addEventListener("submit", e => { e.preventDefault(); submitLogin("login"); });
document.getElementById("btnRegister").onclick = () => submitLogin("register");
document.getElementById("btnLogout").onclick = async () => {
  setPlayer(null);
  await fetch("/api/auth/logout", { method: "POST" }).catch(() => {});
  // o servidor fecha o WebSocket; o onclose volta para a tela de login
  if (!ws) ensureSession();
};

function connect() {
  if (ws && ws.readyState <= WebSocket.OPEN) return;   // já conectando ou conectado
  const status = document.getElementById("status");
  ws = new WebSocket(`${location.protocol === "https:" ? "wss" : "ws"}://${location.host}/ws`);
  ws.onopen = () => { status.textContent = "conectado"; status.className = "status on"; game.viewKey = null; };
  ws.onmessage = ev => {
    const msg = JSON.parse(ev.data);
    if (msg.type === "state") { applyState(msg); game.avatars = (msg.a || []).map(([name, x, y, cx, cy]) =>
        ({ name, x, y, collecting: cx === null || cx === undefined ? null : [cx, cy] })); return; }
    if (msg.type === "inspect") { renderInspect(msg); return; }
    if (msg.type === "research") { applyResearch(msg); return; }
    if (msg.type === "powerLines") { game.powerLines = { nodes: msg.nodes, lines: msg.lines }; return; }
    if (msg.type === "goals") { applyGoals(msg); return; }
    if (msg.type === "goalReached") {
      const g = goalOf(msg.goal);
      if (g) toast(`Nível ${msg.level}! Meta cumprida: ${g.name}${g.effects.length ? ` (${effectsText(g.effects)})` : ""}`, "info");
      return;
    }
    if (msg.type === "researched") {
      const t = game.techs[msg.tech];
      if (t && t.cost && Object.keys(t.cost).length) toast(`Pesquisa concluída: ${t.name}`, "info");
      return;
    }
    if (msg.type === "me") { applyMe(msg); return; }
    if (msg.type === "explored") { applyExplored(msg.chunks); return; }
    if (msg.type === "done" && msg.completed) return;   // a meta cumprida já foi avisada por goalReached
    if (msg.type === "done") { toast(doneText(msg), "info"); setTimeout(requestInspect, 100); return; }
    if (msg.type === "players") {
      document.getElementById("online").textContent = msg.names.length;
      document.getElementById("onlineNames").textContent = `(${msg.names.join(", ")})`;
      refreshAdmin();
      return;
    }
    if (msg.type === "ownerChanged") {
      game.transfers.push({ seq: msg.seq, from: msg.from, to: msg.to });
      for (const b of game.buildings.values()) if (b.owner === msg.from) b.owner = msg.to;
      requestInspect();
      return;
    }
    if (msg.type === "role") {
      setPlayer({ ...game.player, admin: msg.admin });
      toast(msg.admin ? "Você agora é administrador deste servidor" : "Você não é mais administrador", "info");
      return;
    }
    if (msg.type === "people") { game.people = msg; renderPeople(); return; }
    if (msg.type === "welcome" && msg.player) setPlayer(msg.player);
    if (msg.type === "welcome" && msg.ticksPerSecond) game.tps = msg.ticksPerSecond;
    if (msg.type === "welcome" || msg.type === "tick") {
      document.getElementById("tick").textContent = msg.tick;
      if (map.terrains.length) setSeed(msg.seed);   // outra seed (save carregado): recarrega o mapa
    }
    if (msg.type === "tick") document.getElementById("online").textContent = msg.online;
    if (msg.type === "welcome") resetBuildings();   // pode ser outro servidor (ou o mesmo reiniciado)
    if (msg.type === "placed" || msg.type === "removed") applyEvent(msg);
    if (msg.type === "reset") { map.chunks.clear(); resetBuildings(); }   // outro save pode ter outras jazidas e névoa
    if (msg.type === "rejected") {
      const missing = msg.reason === "TOO_EXPENSIVE" && game.tool && game.tool !== "remove" ? missingFor(game.tool) : {};
      toast(Object.keys(missing).length ? `Faltam na mochila: ${costText(missing)}` : msg.message);
    }
    if (msg.type === "error") toast(msg.message);
  };
  ws.onclose = e => {
    ws = null;
    game.transfers = [];
    closeReason = e.reason;
    game.me = null;
    game.moveSent = "0,0";
    renderBackpack();
    status.textContent = "desconectado — tentando novamente"; status.className = "status off";
    document.getElementById("onlineNames").textContent = "";
    // sem login (saiu, ou a sessão venceu) a próxima conferência mostra a tela de login
    clearTimeout(reconnectTimer);
    reconnectTimer = setTimeout(ensureSession, game.player ? 2000 : 0);
  };
}

init();
ensureSession();

// ---------- saves ----------
const REASON = { auto: "auto", manual: "manual", shutdown: "ao desligar" };
async function refreshSaves() {
  const list = document.getElementById("saveList");
  try {
    const saves = await (await fetch("/api/saves?limit=10")).json();
    list.innerHTML = "";
    if (!saves.length) { list.innerHTML = "<li class='muted'>nenhum save</li>"; return; }
    for (const s of saves) {
      const li = document.createElement("li");
      const when = new Date(s.createdAt).toLocaleString("pt-BR");
      li.innerHTML = `<span>#${s.id} · ${when} · tick ${s.tick} · ${REASON[s.reason] || s.reason}</span>`;
      if (game.player && game.player.admin) {   // carregar troca o mundo de todos: só administradores
        const b = document.createElement("button");
        b.textContent = "Carregar";
        b.onclick = async () => {
          if (!confirm(`Carregar o save #${s.id}? O mundo de todos os jogadores volta ao tick ${s.tick}.`)) return;
          const r = await fetch(`/api/saves/${s.id}/load`, { method: "POST" });
          if (!r.ok) toast((await r.json().catch(() => ({}))).message || "Falha ao carregar");
        };
        li.appendChild(b);
      }
      list.appendChild(li);
    }
  } catch {
    list.innerHTML = "<li class='muted'>falha ao listar saves</li>";
  }
}
document.getElementById("btnSave").onclick = async () => {
  const r = await fetch("/api/saves", { method: "POST" });
  if (!r.ok) toast((await r.json().catch(() => ({}))).message || "Falha ao salvar");
  refreshSaves();
};
refreshSaves();
setInterval(refreshSaves, 30000);
