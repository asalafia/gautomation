package dev.gautomation.server.ws;

import dev.gautomation.server.auth.AuthService;
import dev.gautomation.server.auth.Player;
import dev.gautomation.server.config.GameProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import dev.gautomation.core.build.BuildResult;
import dev.gautomation.core.build.WorldEvent;
import dev.gautomation.core.factory.BeltItem;
import dev.gautomation.core.factory.Factory;
import dev.gautomation.core.factory.FactoryView;
import dev.gautomation.core.factory.PowerLines;
import dev.gautomation.core.goal.Goals;
import dev.gautomation.core.player.AvatarProblem;
import dev.gautomation.core.player.AvatarView;
import dev.gautomation.core.player.Outcome;
import dev.gautomation.core.player.Person;
import dev.gautomation.core.research.Research;
import dev.gautomation.core.world.Chunk;
import dev.gautomation.core.sim.World;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Canal em tempo real com os navegadores. Protocolo em JSON, sempre com um campo "type".
 * <ul>
 *   <li>servidor → cliente: {@code welcome} (ao conectar), {@code tick} (periódico). Ambos levam a
 *       {@code seed} como texto (long não cabe num número JS); se ela mudar, o cliente descarta os chunks.</li>
 *   <li>servidor → cliente: {@code placed} / {@code removed} (com {@code seq} e {@code building}) e
 *       {@code reset} (save carregado: buscar tudo de novo), vindos de {@link #broadcastEvent}.</li>
 *   <li>cliente → servidor: {@code {type:"place", reqId, machine, x, y, rotation}} e
 *       {@code {type:"remove", reqId, x, y}}. Viram comandos no {@link World}, aplicados no próximo tick.
 *       O sucesso chega a todos como evento; a recusa volta só para quem pediu, como
 *       {@code {type:"rejected", reqId, reason, message}}.</li>
 *   <li>cliente → servidor: {@code {type:"setRecipe", reqId, id, recipe}} (recipe null limpa),
 *       {@code {type:"setFilter", reqId, id, item}} (divisor com filtro; item null tira),
 *       {@code {type:"inspect", id}} → resposta {@code inspect}, e {@code {type:"view", cx0, cy0, cx1, cy1}}:
 *       a região que o cliente está vendo. Para ela o servidor manda {@code state} periodicamente:
 *       {@code m: [[id, status, progresso, receita]]}, {@code b: [[id, velocidade, item, pos, item, pos...]]},
 *       {@code s: [[id, total, capacidade]]}, {@code f: [[id, fluido ou "", fração cheia da rede]]}.</li>
 *   <li>pesquisa: {@code {type:"research", reqId, tech}} (null pausa). O servidor manda {@code research}
 *       (concluídas, atual, progresso, estoque do Núcleo) ao conectar e quando muda, e {@code researched} a todos
 *       ao concluir.</li>
 *   <li>metas: {@code {type:"deliverGoal", reqId}} passa do estoque do Núcleo para a meta em andamento. O servidor
 *       manda {@code goals} (nível, cumpridas, atual, entregue) ao conectar e quando muda, e {@code goalReached}
 *       ({@code goal}, {@code level}) a todos ao cumprir.</li>
 *   <li>alta tensão: {@code powerLines} ({@code nodes: [[x, y, alcance, microondas]]}, {@code lines: [[x0, y0, x1, y1, microondas]]}, centros
 *       em tiles) ao conectar e quando muda, do mundo todo: as torres ficam longe demais para caber numa visão.</li>
 *   <li>personagem: {@code {type:"move", dx, dy}} (direção, -1 a 1; 0, 0 para), {@code {type:"collect", reqId, x, y}}
 *       (começa a coletar à mão; continua até {@code {type:"stopCollect"}}), {@code {type:"deposit", reqId}} (mochila →
 *       Núcleo), {@code {type:"withdraw", reqId, item, qty}} (Núcleo → mochila), {@code {type:"take", reqId, id}}
 *       (construção → mochila) e {@code {type:"refuel", reqId, id, item, qty}} (mochila → combustível da máquina). Dão
 *       certo → {@code {type:"done", reqId, action, count}}. Construir e remover usam o personagem: alcance e mochila.
 *       Junto com cada {@code state}, o servidor manda {@code me} (posição, mochila, coleta) e o {@code state} leva
 *       {@code a: [[nome, x, y, coletaX, coletaY]]}, os personagens online na região. {@code explored} (chunks
 *       [cx, cy, ...]) vai a todos quando a névoa recua.</li>
 *   <li>permissões: {@code {type:"trust", reqId, player, on}} deixa outro jogador (id) remover e configurar as
 *       construções de quem pede, ou deixa de deixar; sem {@code player}, vale para todos. O servidor manda {@code people}
 *       ({@code me}, {@code open}, {@code list: [{id, name, trusted, allowsMe}]}) ao conectar e quando muda.</li>
 *   <li>administração (os comandos são pela API, em {@code /api/admin/players}): {@code ownerChanged} ({@code seq, from, to})
 *       a todos quando as construções de alguém mudam de dono, e {@code role} ({@code admin}) a quem mudou de papel.</li>
 * </ul>
 * Só abre com login ({@link AuthHandshakeInterceptor}); o {@code welcome} leva o jogador
 * ({@code {name, admin}}), e {@code players} (nomes de quem está online) vai a todos quando alguém entra ou sai.
 * Ao sair da conta, as conexões daquela sessão são fechadas.
 */
@Component
public class GameSocketHandler extends TextWebSocketHandler {

    private static final Logger log = LoggerFactory.getLogger(GameSocketHandler.class);
    private static final int SEND_TIME_LIMIT_MS = 5_000;
    private static final int BUFFER_LIMIT_BYTES = 512 * 1024;
    /** Comandos por segundo aceitos de cada conexão; o excesso é recusado. */
    static final int MAX_COMMANDS_PER_SECOND = 30;

    private final Map<String, WebSocketSession> sessions = new ConcurrentHashMap<>();
    /** Jogador de cada conexão (um jogador pode ter várias abas abertas). */
    private final Map<String, Player> players = new ConcurrentHashMap<>();
    private final Map<String, RateWindow> rates = new ConcurrentHashMap<>();
    private final Map<String, int[]> views = new ConcurrentHashMap<>();
    /** Última coleta à mão de cada conexão (nanoTime), para limitar o ritmo. */
    private final Map<String, Long> lastCollect = new ConcurrentHashMap<>();
    /** Intervalo mínimo entre coletas à mão de uma conexão. */
    static final long COLLECT_INTERVAL_NS = 250_000_000L;
    /** Pesquisa enviada por último a todos: o objeto e a versão. Só a thread do tick usa. */
    private Research sentResearch;
    private long sentResearchVersion = -1;
    /** Metas enviadas por último a todos, como a pesquisa. */
    private Goals sentGoals;
    private long sentGoalsVersion = -1;
    private long sentPeopleVersion = -1;
    private PowerLines sentLines = PowerLines.NONE;
    /** Lado máximo da região de uma visão, em chunks (16x16, igual à API de chunks). */
    static final int MAX_VIEW = 16;
    /** Junta a leitura do papel no banco e a gravação em {@link #players}. */
    private final Object roleLock = new Object();
    private final AuthService auth;
    private final World world;
    private final GameProperties props;
    private final JsonMapper json;

    public GameSocketHandler(World world, GameProperties props, JsonMapper json, AuthService auth) {
        this.auth = auth;
        this.world = world;
        this.props = props;
        this.json = json;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        // o decorator serializa envios concorrentes (thread do tick + threads do servidor)
        WebSocketSession safe = new ConcurrentWebSocketSessionDecorator(session, SEND_TIME_LIMIT_MS, BUFFER_LIMIT_BYTES);
        players.put(session.getId(), (Player) session.getAttributes().get(AuthHandshakeInterceptor.PLAYER));
        sessions.put(session.getId(), safe);
        // já registrada, confere de novo: a conta pode ter sido expulsa ou mudado de papel durante o handshake
        Player player;
        synchronized (roleLock) {
            player = auth.resolveHash((String) session.getAttributes().get(AuthHandshakeInterceptor.TOKEN_HASH)).orElse(null);
            if (player != null) players.put(session.getId(), player);
        }
        if (player == null) {
            players.remove(session.getId());   // nunca entrou no mundo: não há de onde sair ao fechar
            sessions.remove(session.getId());
            close(safe, "logout");
            return;
        }
        log.info("{} conectou ({}) ({} online)", player.name(), session.getId(), online());
        send(safe, Map.of(
                "type", "welcome",
                "sessionId", session.getId(),
                "player", Map.of("name", player.name(), "admin", player.admin()),
                "tick", world.currentTick(),
                "seed", String.valueOf(world.map().seed()),
                "ticksPerSecond", props.ticksPerSecond()));
        world.enqueue(w -> {
            send(safe, researchMessage(w.research()));
            send(safe, goalsMessage(w.goals()));
            send(safe, linesMessage(w.factory().powerLines()));
            send(safe, meMessage(w.join(player.id(), player.name()), w));
            send(safe, peopleMessage(player.id(), w.avatars().people()));
        });
        broadcastPlayers();
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        WebSocketSession safe = sessions.get(session.getId());
        if (safe == null) return;
        JsonNode msg;
        try {
            msg = json.readTree(message.getPayload());
        } catch (JacksonException e) {
            send(safe, Map.of("type", "error", "message", "JSON inválido"));
            return;
        }
        String type = msg.path("type").asString("");
        long reqId = msg.path("reqId").asLong(0);
        if (!List.of("place", "remove", "setRecipe", "setFilter", "inspect", "view", "research", "deliverGoal", "collect", "stopCollect", "take",
                "move", "deposit", "withdraw", "refuel", "trust").contains(type)) {
            send(safe, Map.of("type", "error", "message", "Tipo de mensagem desconhecido: " + type));
            return;
        }
        if (!rates.computeIfAbsent(session.getId(), k -> new RateWindow()).allow()) {
            send(safe, rejected(reqId, "RATE_LIMIT", "Comandos demais por segundo"));
            return;
        }
        Player player = players.get(session.getId());
        long pid = player.id();
        boolean admin = player.admin();
        switch (type) {
            case "move" -> {
                double dx = msg.path("dx").asDouble(0), dy = msg.path("dy").asDouble(0);
                world.enqueue(w -> w.move(pid, dx, dy));
                return;
            }
            case "stopCollect" -> {
                world.enqueue(w -> w.stopCollect(pid));
                return;
            }
            case "deposit" -> {
                world.enqueue(w -> done(safe, reqId, "deposit", w.deposit(pid)));
                return;
            }
            case "withdraw" -> {
                String item = msg.path("item").asString("");
                int qty = msg.path("qty").asInt(0);
                world.enqueue(w -> done(safe, reqId, "withdraw", w.withdraw(pid, item, qty)));
                return;
            }
            case "refuel" -> {
                long id = msg.path("id").asLong(0);
                String item = msg.path("item").asString("");
                int qty = msg.path("qty").asInt(0);
                world.enqueue(w -> done(safe, reqId, "refuel", w.refuel(pid, id, item, qty)));
                return;
            }
            case "view" -> {
                int[] v = {msg.path("cx0").asInt(), msg.path("cy0").asInt(), msg.path("cx1").asInt(), msg.path("cy1").asInt()};
                if (v[2] < v[0] || v[3] < v[1]) return;
                v[2] = (int) Math.min(v[2], (long) v[0] + MAX_VIEW - 1);
                v[3] = (int) Math.min(v[3], (long) v[1] + MAX_VIEW - 1);
                views.put(session.getId(), v);
                return;
            }
            case "inspect" -> {
                long id = msg.path("id").asLong(0);
                world.enqueue(w -> {
                    FactoryView.Inspect i = w.inspect(id);
                    if (i == null) send(safe, Map.of("type", "inspect", "id", id, "missing", true));
                    else send(safe, inspectMessage(i));
                });
                return;
            }
            case "setRecipe" -> {
                long id = msg.path("id").asLong(0);
                String recipe = msg.path("recipe").isString() ? msg.path("recipe").asString() : null;
                world.enqueue(w -> {
                    Factory.RecipeProblem p = w.setRecipe(pid, admin, id, recipe);
                    if (p != null) send(safe, rejected(reqId, p.name(), p.message()));
                });
                return;
            }
            case "setFilter" -> {
                long id = msg.path("id").asLong(0);
                String item = msg.path("item").isString() ? msg.path("item").asString() : null;
                world.enqueue(w -> {
                    Factory.RecipeProblem p = w.setFilter(pid, admin, id, item);
                    if (p != null) send(safe, rejected(reqId, p.name(), p.message()));
                });
                return;
            }
            case "trust" -> {
                if (!msg.path("on").isBoolean() || (msg.has("player") && !msg.path("player").isIntegralNumber())) {
                    send(safe, rejected(reqId, "BAD_REQUEST", "Permissão inválida"));
                    return;
                }
                boolean on = msg.path("on").asBoolean(), all = !msg.has("player");
                long other = msg.path("player").asLong(0);
                world.enqueue(w -> {
                    boolean ok = all ? w.avatars().trustAll(pid, on) : w.avatars().trust(pid, other, on);
                    if (!ok) send(safe, rejected(reqId, "UNKNOWN_PLAYER", "Esse jogador não está neste mundo"));
                });
                return;
            }
            case "research" -> {
                String tech = msg.path("tech").isString() ? msg.path("tech").asString() : null;
                world.enqueue(w -> {
                    Research.Problem p = w.startResearch(tech);
                    if (p != null) send(safe, rejected(reqId, p.name(), p.message()));
                });
                return;
            }
            case "deliverGoal" -> {
                world.enqueue(w -> {
                    Goals.Delivery d = w.deliverGoal();
                    if (d.isOk()) {
                        send(safe, Map.of("type", "done", "reqId", reqId, "action", "deliverGoal", "count", d.count(),
                                "completed", d.completed() != null));
                    } else send(safe, rejected(reqId, d.problem().name(), d.problem().message()));
                });
                return;
            }
            case "take" -> {
                long id = msg.path("id").asLong(0);
                world.enqueue(w -> done(safe, reqId, "take", w.takeToBackpack(pid, id)));
                return;
            }
            default -> { }
        }
        if (!msg.path("x").isIntegralNumber() || !msg.path("y").isIntegralNumber()) {
            send(safe, rejected(reqId, "BAD_REQUEST", "x e y devem ser inteiros"));
            return;
        }
        int x = msg.path("x").asInt(), y = msg.path("y").asInt();
        if (type.equals("collect")) {
            long now = System.nanoTime();
            Long last = lastCollect.get(session.getId());
            if (last != null && now - last < COLLECT_INTERVAL_NS) return;   // clique rápido demais: ignora
            lastCollect.put(session.getId(), now);
            world.enqueue(w -> {
                AvatarProblem p = w.startCollect(pid, x, y);
                if (p != null) send(safe, rejected(reqId, p.name(), p.message()));
            });
            return;
        }
        if (type.equals("place")) {
            String machine = msg.path("machine").asString("");
            int rotation = msg.path("rotation").asInt(0);
            world.enqueue(w -> reply(safe, reqId, w.place(pid, machine, x, y, rotation)));
        } else {
            world.enqueue(w -> reply(safe, reqId, w.remove(pid, admin, x, y)));
        }
    }

    /** Na thread do tick: resultado de uma ação do personagem, só para quem pediu. */
    private void done(WebSocketSession session, long reqId, String action, Outcome o) {
        if (o.isOk()) send(session, Map.of("type", "done", "reqId", reqId, "action", action, "count", o.count()));
        else send(session, rejected(reqId, o.problem().name(), o.problem().message()));
    }

    /** O próprio personagem: posição, mochila e coleta. */
    private static Map<String, Object> meMessage(AvatarView a, World w) {
        Map<String, Object> m = new HashMap<>();
        m.put("type", "me");
        if (a == null) return m;
        m.put("x", Math.round(a.x() * 100) / 100.0);
        m.put("y", Math.round(a.y() * 100) / 100.0);
        m.put("backpack", a.backpack());
        m.put("carried", a.carried());
        m.put("capacity", a.capacity());
        m.put("collecting", a.collecting());
        m.put("progress", Math.round(a.progress() * 100) / 100.0);
        m.put("nearCore", a.nearCore());
        m.put("fog", w.fog());
        return m;
    }

    /** Na thread do tick: o sucesso já foi transmitido como evento; só a recusa volta para quem pediu. */
    private void reply(WebSocketSession session, long reqId, BuildResult r) {
        if (!r.isOk()) send(session, rejected(reqId, r.rejection().name(), r.rejection().message()));
    }

    private static Map<String, Object> rejected(long reqId, String reason, String text) {
        return Map.of("type", "rejected", "reqId", reqId, "reason", reason, "message", text);
    }

    private static Map<String, Object> inspectMessage(FactoryView.Inspect i) {
        Map<String, Object> m = new HashMap<>();
        m.put("type", "inspect");
        m.put("id", i.id());
        m.put("machine", i.machine());
        m.put("kind", i.kind());
        m.put("status", i.status() == null ? null : i.status().name());
        m.put("statusLabel", i.status() == null ? null : i.status().label());
        m.put("recipe", i.recipe());
        m.put("recipeOptions", i.recipeOptions());
        m.put("inputs", i.inputs());
        m.put("outputs", i.outputs());
        m.put("progress", i.progress());
        m.put("cycleSeconds", i.cycleSeconds());
        m.put("items", i.items());
        m.put("capacity", i.capacity());
        m.put("fluid", i.fluid());
        m.put("amount", Math.round(i.amount() * 10) / 10.0);
        m.put("networkSize", i.networkSize());
        m.put("flow", Math.round(i.flow() * 10) / 10.0);
        m.put("fuelTypes", i.fuelTypes());
        m.put("fuel", i.fuel());
        m.put("fuelSeconds", i.fuelSeconds());
        m.put("power", i.power());
        return m;
    }

    /**
     * Manda a cada cliente o funcionamento da região que ele está vendo, e o estado do próprio personagem. Chamado na thread do tick:
     * a leitura do mundo é consistente; o envio não bloqueia (o decorator descarta clientes lentos demais).
     */
    public void sendViews(World world) {
        List<AvatarView> avatars = world.avatars().views();
        for (var e : sessions.entrySet()) {
            WebSocketSession s = e.getValue();
            Player p = players.get(e.getKey());
            if (p == null) continue;
            int[] v = views.get(e.getKey());
            if (v != null) {
                Map<String, Object> state = new HashMap<>(stateMessage(world.view(v[0], v[1], v[2], v[3])));
                state.put("a", avatarsIn(avatars, v));
                send(s, state);
            }
            send(s, meMessage(world.avatar(p.id()), world));   // o próprio personagem, mesmo sem região
        }
    }

    /** Personagens online dentro da região de chunks [cx0, cy0, cx1, cy1]. */
    private static List<Object> avatarsIn(List<AvatarView> all, int[] v) {
        double x0 = (double) v[0] * Chunk.SIZE, y0 = (double) v[1] * Chunk.SIZE;
        double x1 = ((double) v[2] + 1) * Chunk.SIZE, y1 = ((double) v[3] + 1) * Chunk.SIZE;
        List<Object> out = new ArrayList<>();
        for (AvatarView a : all) {
            if (!a.online() || a.x() < x0 || a.x() >= x1 || a.y() < y0 || a.y() >= y1) continue;
            List<Object> row = new ArrayList<>(5);
            row.add(a.name());
            row.add(Math.round(a.x() * 100) / 100.0);
            row.add(Math.round(a.y() * 100) / 100.0);
            row.add(a.collecting() == null ? null : a.collecting()[0]);
            row.add(a.collecting() == null ? null : a.collecting()[1]);
            out.add(row);
        }
        return out;
    }

    private static Map<String, Object> stateMessage(FactoryView view) {
        List<Object> m = new ArrayList<>(view.machines().size());
        for (var x : view.machines()) {
            m.add(List.of(x.id(), x.status().ordinal(), Math.round(x.progress() * 100) / 100.0,
                    x.recipe() == null ? "" : x.recipe()));
        }
        List<Object> b = new ArrayList<>(view.belts().size());
        for (var x : view.belts()) {
            List<Object> row = new ArrayList<>(2 + x.items().size() * 2);
            row.add(x.id());
            row.add(x.speed());
            for (BeltItem it : x.items()) {
                row.add(it.item());
                row.add(Math.round(it.pos() * 1000) / 1000.0);
            }
            b.add(row);
        }
        List<Object> st = new ArrayList<>(view.storages().size());
        for (var x : view.storages()) st.add(List.of(x.id(), x.total(), x.capacity()));
        List<Object> f = new ArrayList<>(view.pipes().size());
        for (var x : view.pipes()) {
            f.add(List.of(x.id(), x.fluid() == null ? "" : x.fluid(), Math.round(x.fill() * 1000) / 1000.0));
        }
        return Map.of("type", "state", "tick", view.tick(), "m", m, "b", b, "s", st, "f", f);
    }

    /** Transforma um evento do mundo em mensagem para todos. Chamado na thread do tick. */
    public void broadcastEvent(WorldEvent e) {
        Map<String, Object> m = new HashMap<>();
        m.put("seq", e.seq());
        switch (e) {
            case WorldEvent.Placed p -> { m.put("type", "placed"); m.put("building", p.building()); }
            case WorldEvent.Removed r -> { m.put("type", "removed"); m.put("building", r.building()); }
            case WorldEvent.OwnerChanged o -> {
                m.put("type", "ownerChanged");
                m.put("from", o.from());
                m.put("to", o.to());
            }
            case WorldEvent.Reset r -> m.put("type", "reset");
            case WorldEvent.Researched r -> { m.put("type", "researched"); m.put("tech", r.tech()); }
            case WorldEvent.GoalReached g -> {
                m.put("type", "goalReached");
                m.put("goal", g.goal());
                m.put("level", g.level());
            }
            case WorldEvent.Explored x -> { m.put("type", "explored"); m.put("chunks", x.chunks()); }
        }
        broadcast(m);
    }

    private static Map<String, Object> researchMessage(Research r) {
        Map<String, Object> m = new HashMap<>();
        m.put("type", "research");
        m.put("completed", List.copyOf(r.completed()));
        m.put("current", r.current());
        m.put("progress", r.progress());
        m.put("stock", r.stock());
        m.put("unlockAll", r.unlockAll());
        return m;
    }

    /** Na thread do tick: manda a pesquisa a todos se ela mudou desde o último envio. */
    public void broadcastResearchIfChanged(World world) {
        Research r = world.research();
        if (r == sentResearch && r.version() == sentResearchVersion) return;
        sentResearch = r;
        sentResearchVersion = r.version();
        broadcast(researchMessage(r));
    }

    private static Map<String, Object> goalsMessage(Goals g) {
        Map<String, Object> m = new HashMap<>();
        m.put("type", "goals");
        m.put("level", g.level());
        m.put("completed", List.copyOf(g.completed()));
        m.put("current", g.current() == null ? null : g.current().id());
        m.put("delivered", g.delivered());
        return m;
    }

    /** Na thread do tick: manda as metas a todos se mudaram desde o último envio. */
    public void broadcastGoalsIfChanged(World world) {
        Goals g = world.goals();
        if (g == sentGoals && g.version() == sentGoalsVersion) return;
        sentGoals = g;
        sentGoalsVersion = g.version();
        broadcast(goalsMessage(g));
    }

    /** Os outros jogadores do mundo, do ponto de vista de {@code playerId}. */
    private static Map<String, Object> peopleMessage(long playerId, List<Person> people) {
        Set<Long> trusted = Set.of();
        boolean open = false;
        for (Person p : people) {
            if (p.id() != playerId) continue;
            trusted = p.trusted();
            open = p.open();
        }
        List<Object> list = new ArrayList<>();
        for (Person p : people) {
            if (p.id() == playerId) continue;
            list.add(Map.of("id", p.id(), "name", p.name(), "trusted", trusted.contains(p.id()), "allowsMe", p.allows(playerId)));
        }
        return Map.of("type", "people", "me", playerId, "open", open, "list", list);
    }

    /** Na thread do tick: manda a cada um os jogadores e as permissões, se mudaram desde o último envio. */
    public void sendPeopleIfChanged(World world) {
        long v = world.avatars().peopleVersion();
        if (v == sentPeopleVersion) return;
        sentPeopleVersion = v;
        List<Person> people = world.avatars().people();
        for (var e : sessions.entrySet()) {
            Player p = players.get(e.getKey());
            if (p != null) send(e.getValue(), peopleMessage(p.id(), people));
        }
    }

    private static Map<String, Object> linesMessage(PowerLines p) {
        return Map.of("type", "powerLines",
                "nodes", p.nodes().stream().map(n -> List.of(n.x(), n.y(), n.wire(), n.microwave())).toList(),
                "lines", p.lines().stream().map(l -> List.of(l.x0(), l.y0(), l.x1(), l.y1(), l.microwave())).toList());
    }

    /** Na thread do tick: manda as linhas de alta tensão a todos se mudaram desde o último envio. */
    public void broadcastPowerLinesIfChanged(World world) {
        PowerLines p = world.factory().powerLines();
        if (p.equals(sentLines)) return;
        sentLines = p;
        broadcast(linesMessage(p));
    }

    /** Janela de um segundo para limitar comandos por conexão. */
    private static final class RateWindow {
        private long windowStart;
        private int count;

        synchronized boolean allow() {
            long now = System.nanoTime();
            if (now - windowStart > 1_000_000_000L) {
                windowStart = now;
                count = 0;
            }
            return ++count <= MAX_COMMANDS_PER_SECOND;
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        sessions.remove(session.getId());
        Player p = players.remove(session.getId());
        if (p != null) world.enqueue(w -> w.leave(p.id()));
        rates.remove(session.getId());
        views.remove(session.getId());
        lastCollect.remove(session.getId());
        log.info("{} desconectou ({}, {}) ({} online)", p == null ? "?" : p.name(), session.getId(), status, online());
        broadcastPlayers();
    }

    /** Ao sair da conta, fecha as conexões abertas com aquela sessão. */
    @EventListener
    public void onLogout(AuthService.LoggedOut e) {
        for (WebSocketSession s : sessions.values()) {
            if (e.tokenHash().equals(s.getAttributes().get(AuthHandshakeInterceptor.TOKEN_HASH))) close(s, "logout");
        }
    }

    /** Expulso ou bloqueado: fecha todas as conexões do jogador. */
    @EventListener
    public void onExpelled(AuthService.Expelled e) {
        for (var s : sessions.entrySet()) {
            Player p = players.get(s.getKey());
            if (p != null && p.id() == e.playerId()) close(s.getValue(), e.reason());
        }
    }

    /** As conexões abertas passam a valer com o papel novo na hora, sem entrar de novo. */
    @EventListener
    public void onRoleChanged(AuthService.RoleChanged e) {
        synchronized (roleLock) {
            players.replaceAll((k, p) -> p.id() == e.playerId() ? new Player(p.id(), p.name(), e.admin()) : p);
        }
        for (var s : sessions.entrySet()) {
            Player p = players.get(s.getKey());
            if (p != null && p.id() == e.playerId()) send(s.getValue(), Map.of("type", "role", "admin", e.admin()));
        }
    }

    private void close(WebSocketSession s, String reason) {
        try {
            s.close(CloseStatus.POLICY_VIOLATION.withReason(reason));
        } catch (IOException ex) {
            log.debug("Falha ao fechar {}", s.getId(), ex);
        }
    }

    /** Ids dos jogadores com alguma conexão aberta. */
    public Set<Long> onlineIds() {
        Set<Long> ids = new HashSet<>();
        for (String id : sessions.keySet()) {
            Player p = players.get(id);
            if (p != null) ids.add(p.id());
        }
        return ids;
    }

    /** Nomes dos jogadores online, em ordem alfabética, sem repetir quem tem várias abas. */
    public List<String> onlineNames() {
        TreeSet<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (String id : sessions.keySet()) {
            Player p = players.get(id);
            if (p != null) names.add(p.name());
        }
        return List.copyOf(names);
    }

    /** Jogadores online (não conexões). */
    public int online() {
        return onlineNames().size();
    }

    private void broadcastPlayers() {
        broadcast(Map.of("type", "players", "names", onlineNames()));
    }

    public void broadcast(Object message) {
        if (sessions.isEmpty()) return;
        TextMessage text = new TextMessage(json.writeValueAsString(message));
        sessions.values().forEach(s -> send(s, text));
    }

    private void send(WebSocketSession session, Object message) {
        send(session, new TextMessage(json.writeValueAsString(message)));
    }

    private void send(WebSocketSession session, TextMessage text) {
        try {
            session.sendMessage(text);
        } catch (IOException | RuntimeException e) {
            log.debug("Falha ao enviar para {}, removendo sessão", session.getId(), e);
            sessions.remove(session.getId());
        }
    }
}
